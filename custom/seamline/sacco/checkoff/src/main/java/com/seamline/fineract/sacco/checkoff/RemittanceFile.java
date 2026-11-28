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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

/**
 * Reads an employer's remittance file (Excel .xlsx/.xls or CSV): a header row with a payroll-number column and an
 * amount column, then one row per member. The SACCO's own demand schedule, with its "Amount deducted" column filled in,
 * is accepted as it is. Blank amounts and total rows are skipped.
 */
public final class RemittanceFile {

    private RemittanceFile() {}

    /** One row of the file; error is set when the row could not be read. */
    public record Row(int lineNo, String payrollNumber, BigDecimal amount, String error) {
    }

    /** One raw row: its number in the file and its cells as text. */
    public record RawRow(int rowNo, List<String> cells) {

        public RawRow {
            cells = List.copyOf(cells);
        }
    }

    public static List<Row> read(byte[] content, String fileName) {
        String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        List<RawRow> table = name.endsWith(".csv") || name.endsWith(".txt") ? readCsv(content) : readExcel(content);
        return parse(table);
    }

    public static List<Row> parse(List<RawRow> table) {
        int header = -1;
        int payrollCol = -1;
        int amountCol = -1;
        for (int i = 0; i < Math.min(table.size(), 30) && header < 0; i++) {
            List<String> cells = table.get(i).cells().stream().map(c -> c.trim().toLowerCase(Locale.ROOT)).toList();
            int p = indexOf(cells, c -> c.contains("payroll") || c.equals("staff no") || c.equals("staff number") || c.equals("employee no")
                    || c.equals("employee number") || c.equals("pf no") || c.equals("pf number"));
            if (p < 0) {
                continue;
            }
            int a = indexOf(cells, c -> c.contains("deducted") || c.contains("remitted") || c.contains("remittance"));
            if (a < 0) {
                a = indexOf(cells, c -> c.startsWith("amount"));
            }
            if (a < 0) {
                a = indexOf(cells, c -> c.startsWith("total"));
            }
            if (a >= 0) {
                header = i;
                payrollCol = p;
                amountCol = a;
            }
        }
        if (header < 0) {
            throw new CheckoffException(400,
                    "The file needs a header row with a payroll number column and an amount column (for example \"Payroll No\" and \"Amount\").");
        }

        List<Row> rows = new ArrayList<>();
        for (RawRow raw : table.subList(header + 1, table.size())) {
            String payroll = cell(raw, payrollCol);
            String amountText = cell(raw, amountCol);
            if (payroll.isEmpty() || payroll.toLowerCase(Locale.ROOT).startsWith("total") || amountText.isEmpty()) {
                continue; // blank, totals or notes row, or not deducted this month
            }
            BigDecimal amount = amount(amountText);
            if (amount == null) {
                rows.add(new Row(raw.rowNo(), payroll, BigDecimal.ZERO.setScale(2), "\"" + amountText + "\" is not an amount."));
            } else if (amount.signum() < 0) {
                rows.add(new Row(raw.rowNo(), payroll, BigDecimal.ZERO.setScale(2), "A negative amount cannot be posted."));
            } else {
                rows.add(new Row(raw.rowNo(), payroll, CheckoffAllocator.round(amount), null));
            }
        }
        if (rows.isEmpty()) {
            throw new CheckoffException(400, "The file has no member lines with an amount.");
        }
        return rows;
    }

    public static String normalisePayroll(String payroll) {
        return payroll == null ? "" : payroll.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    private static String cell(RawRow row, int index) {
        return index < row.cells().size() && row.cells().get(index) != null ? row.cells().get(index).trim() : "";
    }

    private static int indexOf(List<String> cells, java.util.function.Predicate<String> test) {
        for (int i = 0; i < cells.size(); i++) {
            if (test.test(cells.get(i))) {
                return i;
            }
        }
        return -1;
    }

    static BigDecimal amount(String text) {
        String cleaned = text.toUpperCase(Locale.ROOT).replace("KES", "").replace("KSH", "").replace(",", "").replace(" ", "").trim();
        if (cleaned.startsWith("(") && cleaned.endsWith(")")) {
            cleaned = "-" + cleaned.substring(1, cleaned.length() - 1);
        }
        try {
            return new BigDecimal(cleaned);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static List<RawRow> readExcel(byte[] content) {
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(content))) {
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter formatter = new DataFormatter(Locale.ROOT);
            FormulaEvaluator evaluator = wb.getCreationHelper().createFormulaEvaluator();
            List<RawRow> rows = new ArrayList<>();
            for (org.apache.poi.ss.usermodel.Row row : sheet) {
                List<String> cells = new ArrayList<>();
                for (int c = 0; c < Math.max(0, row.getLastCellNum()); c++) {
                    Cell cell = row.getCell(c);
                    cells.add(cellText(cell, formatter, evaluator));
                }
                rows.add(new RawRow(row.getRowNum() + 1, cells));
            }
            return rows;
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            throw new CheckoffException(400, "The file could not be read as an Excel workbook. Save it as .xlsx or CSV and try again.", e);
        }
    }

    private static String cellText(Cell cell, DataFormatter formatter, FormulaEvaluator evaluator) {
        if (cell == null) {
            return "";
        }
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        if (type == CellType.NUMERIC && !org.apache.poi.ss.usermodel.DateUtil.isCellDateFormatted(cell)) {
            return BigDecimal.valueOf(cell.getNumericCellValue()).toPlainString();
        }
        return formatter.formatCellValue(cell, evaluator);
    }

    private static List<RawRow> readCsv(byte[] content) {
        String text = new String(content, StandardCharsets.UTF_8);
        if (!text.isEmpty() && text.charAt(0) == '﻿') {
            text = text.substring(1);
        }
        String firstLine = text.lines().findFirst().orElse("");
        char delimiter = firstLine.indexOf(',') < 0 && firstLine.indexOf(';') >= 0 ? ';'
                : firstLine.indexOf(',') < 0 && firstLine.indexOf('\t') >= 0 ? '\t' : ',';
        CSVFormat format = CSVFormat.DEFAULT.builder().setDelimiter(delimiter).setIgnoreEmptyLines(true).setTrim(true).get();
        List<RawRow> rows = new ArrayList<>();
        try (Reader reader = new InputStreamReader(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)),
                StandardCharsets.UTF_8)) {
            for (CSVRecord record : format.parse(reader)) {
                rows.add(new RawRow((int) record.getRecordNumber(), record.toList()));
            }
        } catch (IOException | java.io.UncheckedIOException e) {
            throw new CheckoffException(400, "The CSV file could not be read.", e);
        }
        return rows;
    }
}
