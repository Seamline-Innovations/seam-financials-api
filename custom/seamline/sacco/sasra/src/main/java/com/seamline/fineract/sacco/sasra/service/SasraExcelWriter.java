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
package com.seamline.fineract.sacco.sasra.service;

import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Cell;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Check;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.ClassifiedLoan;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Line;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.ReturnSet;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Row;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.SasraReturn;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Section;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Table;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.Test;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Excel workbooks of the returns: one sheet per return (and, for risk classification, a sheet listing every classified
 * loan). Each sheet is headed with the SACCO's name, the return and form, the as-at date, who prepared it and when, and
 * whether the form layout is confirmed.
 */
public final class SasraExcelWriter {

    private static final DateTimeFormatter LONG_DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private final Workbook workbook = new XSSFWorkbook();
    private final CellStyle title;
    private final CellStyle bold;
    private final CellStyle italic;
    private final CellStyle heading;
    private final CellStyle money;
    private final CellStyle moneyBold;
    private final CellStyle count;
    private final CellStyle percent;
    private final CellStyle percentBold;
    private final CellStyle wrap;

    private SasraExcelWriter() {
        Font titleFont = workbook.createFont();
        titleFont.setBold(true);
        titleFont.setFontHeightInPoints((short) 14);
        title = workbook.createCellStyle();
        title.setFont(titleFont);
        Font boldFont = workbook.createFont();
        boldFont.setBold(true);
        bold = workbook.createCellStyle();
        bold.setFont(boldFont);
        Font italicFont = workbook.createFont();
        italicFont.setItalic(true);
        italic = workbook.createCellStyle();
        italic.setFont(italicFont);
        heading = workbook.createCellStyle();
        heading.setFont(boldFont);
        heading.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        heading.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        heading.setWrapText(true);
        short moneyFormat = workbook.createDataFormat().getFormat("#,##0.00;(#,##0.00);-");
        short percentFormat = workbook.createDataFormat().getFormat("0.00%");
        money = workbook.createCellStyle();
        money.setDataFormat(moneyFormat);
        moneyBold = workbook.createCellStyle();
        moneyBold.setDataFormat(moneyFormat);
        moneyBold.setFont(boldFont);
        moneyBold.setBorderTop(BorderStyle.THIN);
        count = workbook.createCellStyle();
        count.setDataFormat(workbook.createDataFormat().getFormat("#,##0"));
        percent = workbook.createCellStyle();
        percent.setDataFormat(percentFormat);
        percentBold = workbook.createCellStyle();
        percentBold.setDataFormat(percentFormat);
        percentBold.setFont(boldFont);
        wrap = workbook.createCellStyle();
        wrap.setWrapText(true);
    }

    public static byte[] write(ReturnSet set, List<SasraReturn> returns) {
        SasraExcelWriter w = new SasraExcelWriter();
        try (Workbook wb = w.workbook; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (SasraReturn r : returns) {
                w.writeReturn(wb.createSheet(WorkbookUtil.createSafeSheetName(r.title())), set, r);
                if (r.loans() != null && !r.loans().isEmpty()) {
                    w.writeLoans(wb.createSheet("Classified loans"), set, r);
                }
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static String fileName(ReturnSet set, String what) {
        return "SASRA " + what + " " + set.asAt() + ".xlsx";
    }

    private int header(Sheet ws, ReturnSet set, SasraReturn r, String heading) {
        text(ws, 0, 0, set.saccoName(), title);
        text(ws, 1, 0, heading, bold);
        text(ws, 2, 0, r.formReference() + " · " + r.frequency() + " return", null);
        text(ws, 3, 0, "As at: " + LocalDate.parse(set.asAt()).format(LONG_DATE), null);
        text(ws, 4, 0, "Prepared by: " + set.preparedBy(), null);
        text(ws, 5, 0, "Generated: " + set.generatedAt() + " (East Africa Time)", null);
        text(ws, 6, 0, r.layoutStatus(), italic);
        text(ws, 7, 0, "Amounts in Kenya shillings. Source: Seam Financials ledger.", italic);
        return 9;
    }

    private void writeReturn(Sheet ws, ReturnSet set, SasraReturn r) {
        int row = header(ws, set, r, r.title());
        for (Section section : r.sections()) {
            text(ws, row++, 0, section.title(), bold);
            String[] heads = { "Line", "Item", "GL codes", "Amount (KES)", "How it is derived" };
            for (int i = 0; i < heads.length; i++) {
                text(ws, row, i, heads[i], heading);
            }
            row++;
            for (Line line : section.lines()) {
                boolean strong = "subtotal".equals(line.kind()) || "total".equals(line.kind());
                text(ws, row, 0, line.ref(), strong ? bold : null);
                text(ws, row, 1, ("less".equals(line.kind()) ? "Less: " : "") + line.label(),
                        strong ? bold : "memo".equals(line.kind()) ? italic : null);
                text(ws, row, 2, String.join(", ", line.glCodes()), null);
                number(ws, row, 3, line.amount(), strong ? moneyBold : money);
                text(ws, row, 4, line.derivation(), null);
                row++;
            }
            row++;
        }
        for (Table table : r.tables()) {
            row = writeTable(ws, row, table) + 1;
        }
        if (!r.tests().isEmpty()) {
            text(ws, row++, 0, "Prudential tests", bold);
            String[] heads = { "Test", "Numerator (KES)", "Denominator (KES)", "Result", "Minimum", "Status", "Rule" };
            for (int i = 0; i < heads.length; i++) {
                text(ws, row, i, heads[i], heading);
            }
            row++;
            for (Test t : r.tests()) {
                boolean ratio = "ratio".equals(t.kind());
                text(ws, row, 0, t.label(), null);
                number(ws, row, 1, t.numerator(), money);
                number(ws, row, 2, t.denominator(), money);
                if (t.value() == null) {
                    text(ws, row, 3, "Cannot be computed", null);
                } else {
                    number(ws, row, 3, t.value(), ratio ? percentBold : moneyBold);
                }
                number(ws, row, 4, t.minimum(), ratio ? percent : money);
                text(ws, row, 5, (t.compliant() ? "Compliant" : "Not compliant") + (t.informational() ? " (information only)" : ""), bold);
                text(ws, row, 6, t.rule(), null);
                row++;
            }
            row++;
        }
        if (!r.checks().isEmpty()) {
            text(ws, row++, 0, "Control checks", bold);
            for (Check c : r.checks()) {
                text(ws, row, 0, c.label(), null);
                text(ws, row, 1, c.passed() ? "Passed" : "FAILED", bold);
                text(ws, row, 2, c.detail(), null);
                row++;
            }
            row++;
        }
        if (!r.notes().isEmpty()) {
            text(ws, row++, 0, "Notes", bold);
            for (String n : r.notes()) {
                text(ws, row++, 0, n, null);
            }
        }
        int[] widths = { 14, 60, 18, 20, 70, 16, 60 };
        for (int i = 0; i < widths.length; i++) {
            ws.setColumnWidth(i, widths[i] * 256);
        }
        ws.getPrintSetup().setLandscape(true);
        ws.setFitToPage(true);
        ws.getPrintSetup().setFitWidth((short) 1);
        ws.getPrintSetup().setFitHeight((short) 0);
    }

    private int writeTable(Sheet ws, int startRow, Table table) {
        int row = startRow;
        text(ws, row++, 0, table.title(), bold);
        for (int i = 0; i < table.columns().size(); i++) {
            text(ws, row, i, table.columns().get(i).label(), heading);
        }
        row++;
        for (Row tr : table.rows()) {
            for (int i = 0; i < table.columns().size(); i++) {
                Cell cell = tr.cells().get(i);
                String kind = table.columns().get(i).kind();
                if (cell.number() != null) {
                    CellStyle style = switch (kind) {
                        case "count" -> count;
                        case "percent" -> tr.total() ? percentBold : percent;
                        default -> tr.total() ? moneyBold : money;
                    };
                    number(ws, row, i, cell.number(), style);
                } else {
                    text(ws, row, i, cell.text() == null ? "" : cell.text(), tr.total() ? bold : null);
                }
            }
            row++;
        }
        return row;
    }

    private void writeLoans(Sheet ws, ReturnSet set, SasraReturn r) {
        int row = header(ws, set, r, "Classified loans (supporting schedule to " + r.formReference() + ")");
        String[] heads = { "Class", "Rescheduled", "Loan account", "Member number", "Member", "Product", "Outstanding principal (KES)",
                "Days in arrears", "Instalments in arrears", "Oldest unpaid instalment due", "Provision rate", "Required provision (KES)" };
        for (int i = 0; i < heads.length; i++) {
            text(ws, row, i, heads[i], heading);
        }
        row++;
        BigDecimal outstanding = BigDecimal.ZERO;
        BigDecimal provision = BigDecimal.ZERO;
        for (ClassifiedLoan l : r.loans()) {
            text(ws, row, 0, l.loanClass(), null);
            text(ws, row, 1, l.rescheduled() ? "Yes" : "No", null);
            text(ws, row, 2, l.accountNo(), null);
            text(ws, row, 3, l.memberNumber(), null);
            text(ws, row, 4, l.memberName(), null);
            text(ws, row, 5, l.product(), null);
            number(ws, row, 6, l.outstandingPrincipal(), money);
            number(ws, row, 7, BigDecimal.valueOf(l.daysInArrears()), count);
            number(ws, row, 8, BigDecimal.valueOf(l.instalmentsInArrears()), count);
            text(ws, row, 9, l.oldestUnpaidDueDate() == null ? "" : LocalDate.parse(l.oldestUnpaidDueDate()).format(LONG_DATE), null);
            number(ws, row, 10, l.provisionRate(), percent);
            number(ws, row, 11, l.requiredProvision(), money);
            outstanding = outstanding.add(l.outstandingPrincipal());
            provision = provision.add(l.requiredProvision());
            row++;
        }
        text(ws, row, 0, "Total", bold);
        number(ws, row, 6, outstanding, moneyBold);
        number(ws, row, 11, provision, moneyBold);
        int[] widths = { 14, 12, 16, 14, 30, 28, 20, 12, 12, 20, 12, 20 };
        for (int i = 0; i < widths.length; i++) {
            ws.setColumnWidth(i, widths[i] * 256);
        }
    }

    private static void text(Sheet ws, int row, int col, String value, CellStyle style) {
        org.apache.poi.ss.usermodel.Cell c = cell(ws, row, col);
        c.setCellValue(value);
        if (style != null) {
            c.setCellStyle(style);
        }
    }

    private static void number(Sheet ws, int row, int col, BigDecimal value, CellStyle style) {
        if (value == null) {
            return;
        }
        org.apache.poi.ss.usermodel.Cell c = cell(ws, row, col);
        c.setCellValue(value.doubleValue());
        c.setCellStyle(style);
    }

    private static org.apache.poi.ss.usermodel.Cell cell(Sheet ws, int row, int col) {
        org.apache.poi.ss.usermodel.Row r = ws.getRow(row) == null ? ws.createRow(row) : ws.getRow(row);
        return r.getCell(col) == null ? r.createCell(col) : r.getCell(col);
    }
}
