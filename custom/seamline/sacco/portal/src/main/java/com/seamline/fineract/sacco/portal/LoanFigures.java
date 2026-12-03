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
package com.seamline.fineract.sacco.portal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * A loan's figures from its repayment schedule (m_loan_repayment_schedule) at the business date: the next instalment
 * due, the arrears (unpaid on instalments already due), days in arrears, and each instalment's status. Pure, so it is
 * tested directly.
 */
public final class LoanFigures {

    public static final String PAID = "paid";
    public static final String DUE = "due";
    public static final String OVERDUE = "overdue";
    public static final String FUTURE = "future";

    private LoanFigures() {}

    /** One schedule row: amounts due, paid, and still owed (after waivers and write-offs). */
    public record Instalment(int number, LocalDate dueDate, BigDecimal principal, BigDecimal interest, BigDecimal fees, BigDecimal paid,
            BigDecimal outstanding, boolean completed) {

        public BigDecimal total() {
            return principal.add(interest).add(fees);
        }
    }

    public record Line(Instalment instalment, String status) {
    }

    public record Figures(LocalDate nextDueDate, BigDecimal nextDueAmount, BigDecimal arrears, int daysInArrears, List<Line> lines) {
    }

    public static Figures of(List<Instalment> schedule, LocalDate today) {
        BigDecimal arrears = BigDecimal.ZERO;
        LocalDate oldestUnpaid = null;
        Instalment next = null;
        List<Line> lines = new ArrayList<>();
        for (Instalment i : schedule) {
            boolean settled = i.completed() || i.outstanding().signum() <= 0;
            String status;
            if (settled) {
                status = PAID;
            } else if (i.dueDate().isBefore(today)) {
                status = OVERDUE;
                arrears = arrears.add(i.outstanding());
                if (oldestUnpaid == null || i.dueDate().isBefore(oldestUnpaid)) {
                    oldestUnpaid = i.dueDate();
                }
            } else if (next == null) {
                status = DUE;
                next = i;
            } else {
                status = FUTURE;
            }
            lines.add(new Line(i, status));
        }
        int days = oldestUnpaid == null ? 0 : (int) ChronoUnit.DAYS.between(oldestUnpaid, today);
        return new Figures(next == null ? null : next.dueDate(), next == null ? null : money(next.outstanding()), money(arrears), days,
                lines);
    }

    static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }
}
