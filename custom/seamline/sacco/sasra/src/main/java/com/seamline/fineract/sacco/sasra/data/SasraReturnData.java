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
package com.seamline.fineract.sacco.sasra.data;

import java.math.BigDecimal;
import java.util.List;

/**
 * The returns as the API and the Excel export present them. Dates are ISO yyyy-MM-dd strings; money is in Kenya
 * shillings.
 */
public final class SasraReturnData {

    private SasraReturnData() {}

    /** All four returns for one date. */
    public record ReturnSet(String asAt, String saccoName, String generatedAt, String preparedBy, List<SasraReturn> returns) {
    }

    /**
     * One statutory return. status is "compliant", "breach" (a prudential minimum is not met), "information" (no
     * minimum applies) or "unreconciled" (a control check failed: the figures must not be relied on until it is
     * resolved).
     */
    public record SasraReturn(String code, String title, String formReference, String layoutStatus, String frequency, String asAt,
            String status, Headline headline, List<Section> sections, List<Test> tests, List<Table> tables, List<Check> checks,
            List<String> notes, List<ClassifiedLoan> loans) {
    }

    /** The figure a dashboard card shows. kind is "percent" or "money"; minimum is null when none applies. */
    public record Headline(String label, BigDecimal value, String kind, BigDecimal minimum, String summary) {
    }

    public record Section(String title, List<Line> lines) {
    }

    /**
     * One line of a return, numbered as on the form (ref). kind: "item" (added), "less" (deducted; amount is shown
     * positive and subtracted), "subtotal", "total", or "memo" (for information, not added). derivation says how the
     * figure comes from the ledger.
     */
    public record Line(String ref, String label, BigDecimal amount, List<String> glCodes, String derivation, String kind) {
    }

    /**
     * A prudential test. kind "ratio" (value = numerator / denominator) or "amount" (value = numerator). An
     * informational test is shown but does not decide the return's status.
     */
    public record Test(String code, String label, String kind, String numeratorLabel, BigDecimal numerator, String denominatorLabel,
            BigDecimal denominator, BigDecimal value, BigDecimal minimum, boolean compliant, boolean informational, String rule) {
    }

    /** A grid. Column kind: "text", "money", "count", "percent". Each row holds one cell per column. */
    public record Table(String title, List<Column> columns, List<Row> rows) {
    }

    public record Column(String key, String label, String kind) {
    }

    public record Row(List<Cell> cells, boolean total) {
    }

    public record Cell(String text, BigDecimal number) {

        public static Cell of(String text) {
            return new Cell(text, null);
        }

        public static Cell of(BigDecimal number) {
            return new Cell(null, number);
        }

        public static Cell of(long number) {
            return new Cell(null, BigDecimal.valueOf(number));
        }
    }

    /** A reconciliation that must hold for the return to be relied on. */
    public record Check(String label, boolean passed, String detail) {
    }

    /** A loan in the risk classification, for drill-down. */
    public record ClassifiedLoan(long loanId, String accountNo, Long clientId, String memberNumber, String memberName, String product,
            BigDecimal outstandingPrincipal, int daysInArrears, int instalmentsInArrears, String oldestUnpaidDueDate, String loanClass,
            boolean rescheduled, BigDecimal provisionRate, BigDecimal requiredProvision) {
    }
}
