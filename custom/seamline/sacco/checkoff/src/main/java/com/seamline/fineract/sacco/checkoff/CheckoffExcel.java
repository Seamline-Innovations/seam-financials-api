/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package com.seamline.fineract.sacco.checkoff;

import com.seamline.fineract.sacco.checkoff.CheckoffViews.BatchView;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.DemandLineView;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.DemandView;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.Reconciliation;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.ReconciliationRow;
import com.seamline.fineract.sacco.checkoff.CheckoffViews.UnallocatedLine;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.PrintSetup;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Employer-ready Excel: the demand schedule sent out (with a blank "Amount deducted" column for the employer to fill in
 * and send back) and a batch reconciliation.
 */
public final class CheckoffExcel {

    public static final String CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final int HEADER_ROW = 5;

    private CheckoffExcel() {}

    public static byte[] demand(DemandView d, String saccoName) {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Styles st = new Styles(wb);
            Sheet ws = wb.createSheet("Demand schedule");
            String[] headers = { "#", "Payroll No", "Member No", "Member name", "BOSA deposit", "Share capital", "Loan instalments",
                    "Loan arrears", "Total demanded", "Amount deducted" };
            title(ws, st, saccoName, "Check-off demand schedule", employer(d.employerName(), d.employerCode()), d.monthName(),
                    headers.length);
            header(ws, st, HEADER_ROW, headers);
            int r = HEADER_ROW;
            int n = 0;
            for (DemandLineView l : d.lines()) {
                Row row = ws.createRow(++r);
                n++;
                row.createCell(0).setCellValue(n);
                text(row, 1, l.payrollNumber(), st.text);
                text(row, 2, l.memberNumber(), st.text);
                text(row, 3, l.memberName(), st.text);
                money(row, 4, l.deposit(), st.money);
                money(row, 5, l.shares(), st.money);
                money(row, 6, l.loanInstalments(), st.money);
                money(row, 7, l.loanArrears(), st.money);
                money(row, 8, l.total(), st.money);
                Cell entry = row.createCell(9);
                entry.setCellStyle(st.entry);
            }
            Row total = ws.createRow(++r);
            text(total, 3, "TOTAL", st.totalText);
            for (int c = 4; c <= 9; c++) {
                Cell cell = total.createCell(c);
                cell.setCellStyle(st.totalMoney);
                if (d.lines().isEmpty()) {
                    cell.setCellValue(0);
                } else {
                    String col = CellReference.convertNumToColString(c);
                    cell.setCellFormula("SUM(" + col + (HEADER_ROW + 2) + ":" + col + r + ")");
                }
            }
            r += 2;
            Row note = ws.createRow(r);
            note.setHeightInPoints(32);
            text(note, 0, "Please deduct the amounts above from " + d.monthName()
                    + " salaries, enter what was actually deducted in \"Amount "
                    + "deducted\", and return this sheet with the remittance. Deductions are applied to loans first, then shares, then deposits.",
                    st.wrap);
            ws.addMergedRegion(new CellRangeAddress(r, r, 0, headers.length - 1));
            Row gen = ws.createRow(++r);
            text(gen, 0, "Generated " + d.generatedAt() + " by " + d.generatedBy() + ".", st.muted);
            finish(ws, headers.length, new int[] { 5, 14, 12, 32, 14, 14, 16, 14, 16, 18 });
            return bytes(wb);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static byte[] reconciliation(Reconciliation rec, String saccoName) {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Styles st = new Styles(wb);
            Sheet ws = wb.createSheet("Reconciliation");
            BatchView b = rec.batch();
            String[] headers = { "Payroll No", "Member No", "Member name", "Demanded", "Remitted", "Posted", "Not yet posted", "Difference",
                    "Remittance", "Posting", "Problem" };
            title(ws, st, saccoName, "Check-off reconciliation " + b.reference(), employer(b.employerName(), b.employerCode()),
                    b.monthName() + ", received " + b.remittanceDate(), headers.length);
            header(ws, st, HEADER_ROW, headers);
            int r = HEADER_ROW;
            for (ReconciliationRow x : rec.rows()) {
                Row row = ws.createRow(++r);
                text(row, 0, x.payrollNumber(), st.text);
                text(row, 1, x.memberNumber(), st.text);
                text(row, 2, x.memberName(), st.text);
                money(row, 3, x.demanded(), st.money);
                money(row, 4, x.remitted(), st.money);
                money(row, 5, x.posted(), st.money);
                money(row, 6, x.notPosted(), st.money);
                money(row, 7, x.difference(), st.money);
                text(row, 8, words(x.status()), st.text);
                text(row, 9, words(x.postingStatus()), st.text);
                text(row, 10, x.problem() == null ? "" : x.problem(), st.text);
            }
            Row total = ws.createRow(++r);
            text(total, 2, "TOTAL", st.totalText);
            for (int c = 3; c <= 7; c++) {
                Cell cell = total.createCell(c);
                cell.setCellStyle(st.totalMoney);
                if (rec.rows().isEmpty()) {
                    cell.setCellValue(0);
                } else {
                    String col = CellReference.convertNumToColString(c);
                    cell.setCellFormula("SUM(" + col + (HEADER_ROW + 2) + ":" + col + r + ")");
                }
            }
            if (!rec.unallocated().isEmpty()) {
                r += 2;
                text(ws.createRow(r), 0, "Lines not allocated to any member (to resolve)", st.bold);
                header(ws, st, ++r, new String[] { "File line", "Payroll No", "Amount", "Unallocated", "Reason", "Note" });
                for (UnallocatedLine u : rec.unallocated()) {
                    Row row = ws.createRow(++r);
                    row.createCell(0).setCellValue(u.lineNo());
                    text(row, 1, u.payrollNumber(), st.text);
                    money(row, 2, u.amount(), st.money);
                    money(row, 3, u.unallocated(), st.money);
                    text(row, 4, words(u.status()), st.text);
                    text(row, 5, u.note() == null ? "" : u.note(), st.text);
                }
            }
            r += 2;
            summary(ws, st, r, "Received in file", rec.totals().receivedInFile());
            summary(ws, st, r + 1, "Posted to member accounts", rec.totals().posted());
            summary(ws, st, r + 2, "Unallocated (to resolve)", rec.totals().unallocated());
            finish(ws, headers.length, new int[] { 14, 12, 30, 14, 14, 14, 14, 14, 18, 16, 40 });
            return bytes(wb);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** MATCHED_IN_FULL becomes "Matched in full". */
    static String words(String code) {
        if (code == null || code.isEmpty()) {
            return "";
        }
        String s = code.replace('_', ' ').toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String employer(String name, String code) {
        return name + (code == null || code.isEmpty() ? "" : " (" + code + ")");
    }

    private static void summary(Sheet ws, Styles st, int r, String label, BigDecimal value) {
        Row row = ws.createRow(r);
        text(row, 0, label, st.bold);
        money(row, 3, value, st.money);
    }

    private static void title(Sheet ws, Styles st, String sacco, String title, String employer, String period, int width) {
        text(ws.createRow(0), 0, sacco, st.title);
        text(ws.createRow(1), 0, title, st.subtitle);
        Row e = ws.createRow(2);
        text(e, 0, "Employer:", st.bold);
        text(e, 1, employer, st.text);
        Row m = ws.createRow(3);
        text(m, 0, "Month:", st.bold);
        text(m, 1, period, st.text);
        ws.addMergedRegion(new CellRangeAddress(0, 0, 0, width - 1));
        ws.addMergedRegion(new CellRangeAddress(1, 1, 0, width - 1));
        ws.addMergedRegion(new CellRangeAddress(2, 2, 1, width - 1));
        ws.addMergedRegion(new CellRangeAddress(3, 3, 1, width - 1));
    }

    private static void header(Sheet ws, Styles st, int r, String[] headers) {
        Row row = ws.createRow(r);
        row.setHeightInPoints(30);
        for (int i = 0; i < headers.length; i++) {
            text(row, i, headers[i], st.header);
        }
    }

    private static void finish(Sheet ws, int width, int[] widths) {
        for (int c = 0; c < width; c++) {
            ws.setColumnWidth(c, widths[c] * 256);
        }
        ws.createFreezePane(0, HEADER_ROW + 1);
        ws.getPrintSetup().setLandscape(true);
        ws.getPrintSetup().setPaperSize(PrintSetup.A4_PAPERSIZE);
        ws.setFitToPage(true);
        ws.getPrintSetup().setFitWidth((short) 1);
        ws.getPrintSetup().setFitHeight((short) 0);
        ws.setRepeatingRows(new CellRangeAddress(HEADER_ROW, HEADER_ROW, -1, -1));
    }

    private static void text(Row row, int c, String value, CellStyle style) {
        Cell cell = row.createCell(c);
        cell.setCellValue(value == null ? "" : value);
        cell.setCellStyle(style);
    }

    private static void money(Row row, int c, BigDecimal value, CellStyle style) {
        Cell cell = row.createCell(c);
        cell.setCellValue(value == null ? 0 : value.doubleValue());
        cell.setCellStyle(style);
    }

    private static byte[] bytes(XSSFWorkbook wb) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        wb.write(out);
        return out.toByteArray();
    }

    /** The workbook's styles. */
    private static final class Styles {

        private final CellStyle title;
        private final CellStyle subtitle;
        private final CellStyle bold;
        private final CellStyle text;
        private final CellStyle muted;
        private final CellStyle wrap;
        private final CellStyle header;
        private final CellStyle money;
        private final CellStyle entry;
        private final CellStyle totalText;
        private final CellStyle totalMoney;

        Styles(XSSFWorkbook wb) {
            short moneyFormat = wb.createDataFormat().getFormat("#,##0.00;[Red]-#,##0.00;\"-\"");
            title = font(wb, wb.createCellStyle(), true, 16, IndexedColors.BLACK);
            subtitle = font(wb, wb.createCellStyle(), true, 12, IndexedColors.BLACK);
            bold = font(wb, wb.createCellStyle(), true, 11, IndexedColors.BLACK);
            text = wb.createCellStyle();
            text.setDataFormat(wb.createDataFormat().getFormat("@"));
            muted = font(wb, wb.createCellStyle(), false, 10, IndexedColors.GREY_50_PERCENT);
            wrap = wb.createCellStyle();
            wrap.setWrapText(true);
            wrap.setVerticalAlignment(VerticalAlignment.TOP);
            XSSFCellStyle h = wb.createCellStyle();
            font(wb, h, true, 11, IndexedColors.WHITE);
            h.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
            h.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            h.setWrapText(true);
            h.setVerticalAlignment(VerticalAlignment.CENTER);
            header = h;
            money = wb.createCellStyle();
            money.setDataFormat(moneyFormat);
            XSSFCellStyle e = wb.createCellStyle();
            e.setDataFormat(moneyFormat);
            e.setFillForegroundColor(IndexedColors.LIGHT_YELLOW.getIndex());
            e.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            e.setBorderBottom(BorderStyle.HAIR);
            entry = e;
            totalText = font(wb, wb.createCellStyle(), true, 11, IndexedColors.BLACK);
            totalText.setBorderTop(BorderStyle.THIN);
            totalText.setBorderBottom(BorderStyle.DOUBLE);
            totalMoney = font(wb, wb.createCellStyle(), true, 11, IndexedColors.BLACK);
            totalMoney.setDataFormat(moneyFormat);
            totalMoney.setBorderTop(BorderStyle.THIN);
            totalMoney.setBorderBottom(BorderStyle.DOUBLE);
        }

        private static CellStyle font(XSSFWorkbook wb, CellStyle style, boolean boldFont, int size, IndexedColors colour) {
            Font f = wb.createFont();
            f.setBold(boldFont);
            f.setFontHeightInPoints((short) size);
            f.setColor(colour.getIndex());
            style.setFont(f);
            return style;
        }
    }
}
