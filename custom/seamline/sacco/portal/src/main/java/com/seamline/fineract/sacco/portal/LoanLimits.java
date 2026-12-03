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
import java.util.Locale;

/**
 * What a member may request per loan product (conventions.md): a Development Loan (DEVL) up to 3 times the member's
 * BOSA deposits less what they already owe on DEVL, with at least 2 guarantors; other products up to the product's
 * maximum.
 */
public final class LoanLimits {

    public static final String DEVELOPMENT = "DEVL";
    public static final BigDecimal DEPOSIT_MULTIPLE = BigDecimal.valueOf(3);
    public static final int DEVELOPMENT_MIN_GUARANTORS = 2;

    private LoanLimits() {}

    /**
     * The most this member may request: for DEVL, 3 x {@code deposits} less {@code developmentOwed} (outstanding DEVL
     * principal, including DEVL applications not yet disbursed), never above the product's maximum and never below
     * zero.
     */
    public static BigDecimal maximum(String shortName, BigDecimal productMaximum, BigDecimal deposits, BigDecimal developmentOwed) {
        BigDecimal cap = productMaximum == null ? null : productMaximum.setScale(2, RoundingMode.DOWN);
        if (!isDevelopment(shortName)) {
            return cap == null ? BigDecimal.ZERO.setScale(2) : cap;
        }
        BigDecimal limit = orZero(deposits).multiply(DEPOSIT_MULTIPLE).subtract(orZero(developmentOwed));
        if (cap != null) {
            limit = limit.min(cap);
        }
        return limit.max(BigDecimal.ZERO).setScale(2, RoundingMode.DOWN);
    }

    public static int minimumGuarantors(String shortName) {
        return isDevelopment(shortName) ? DEVELOPMENT_MIN_GUARANTORS : 0;
    }

    static boolean isDevelopment(String shortName) {
        return shortName != null && DEVELOPMENT.equals(shortName.trim().toUpperCase(Locale.ROOT));
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
