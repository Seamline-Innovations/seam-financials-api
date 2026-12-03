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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class LoanFiguresTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 3);

    private static LoanFigures.Instalment row(int n, LocalDate due, String outstanding, boolean completed) {
        BigDecimal o = new BigDecimal(outstanding);
        BigDecimal total = new BigDecimal("1100");
        return new LoanFigures.Instalment(n, due, new BigDecimal("1000"), new BigDecimal("100"), BigDecimal.ZERO, total.subtract(o), o,
                completed);
    }

    @Test
    void arrears_next_due_and_statuses_come_from_the_schedule() {
        List<LoanFigures.Instalment> schedule = List.of(row(1, LocalDate.of(2026, 9, 5), "0", true),
                row(2, LocalDate.of(2026, 10, 5), "600", false), row(3, LocalDate.of(2026, 11, 5), "1100", false),
                row(4, LocalDate.of(2026, 12, 5), "1100", false), row(5, LocalDate.of(2027, 1, 5), "1100", false));
        LoanFigures.Figures f = LoanFigures.of(schedule, TODAY);
        assertEquals(0, new BigDecimal("1700").compareTo(f.arrears()));
        assertEquals(59, f.daysInArrears()); // since 5 October
        assertEquals(LocalDate.of(2026, 12, 5), f.nextDueDate());
        assertEquals(0, new BigDecimal("1100").compareTo(f.nextDueAmount()));
        assertEquals(List.of("paid", "overdue", "overdue", "due", "future"), f.lines().stream().map(LoanFigures.Line::status).toList());
    }

    @Test
    void an_instalment_due_today_is_due_not_overdue() {
        LoanFigures.Figures f = LoanFigures.of(List.of(row(1, TODAY, "1100", false)), TODAY);
        assertEquals(0, f.arrears().signum());
        assertEquals(0, f.daysInArrears());
        assertEquals(TODAY, f.nextDueDate());
    }

    @Test
    void a_paid_up_loan_has_nothing_due() {
        LoanFigures.Figures f = LoanFigures.of(List.of(row(1, LocalDate.of(2026, 1, 5), "0", true)), TODAY);
        assertNull(f.nextDueDate());
        assertNull(f.nextDueAmount());
        assertEquals(0, f.arrears().signum());
    }
}
