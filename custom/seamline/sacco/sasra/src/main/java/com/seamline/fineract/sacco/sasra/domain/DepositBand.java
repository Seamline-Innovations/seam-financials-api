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
package com.seamline.fineract.sacco.sasra.domain;

import java.math.BigDecimal;

/**
 * Form 3 (Statement of Deposit Return, SASRA2/003) size ranges, per account. The printed ranges overlap at 100,000 and
 * 300,000; here each range includes its upper figure ("50,000 to 100,000" includes 100,000), which keeps "Less than
 * 50,000" and "Over 1,000,000" exactly as printed. See custom/seamline/docs/sasra-returns.md.
 */
public enum DepositBand {

    BELOW_50K("Less than 50,000", null), //
    TO_100K("50,000 to 100,000", new BigDecimal("100000")), //
    TO_300K("100,000 to 300,000", new BigDecimal("300000")), //
    TO_1M("300,000 to 1,000,000", new BigDecimal("1000000")), //
    OVER_1M("Over 1,000,000", null);

    private static final BigDecimal FIFTY_THOUSAND = new BigDecimal("50000");

    private final String label;
    private final BigDecimal upperInclusive;

    DepositBand(String label, BigDecimal upperInclusive) {
        this.label = label;
        this.upperInclusive = upperInclusive;
    }

    public String getLabel() {
        return label;
    }

    public static DepositBand of(BigDecimal balance) {
        if (balance.compareTo(FIFTY_THOUSAND) < 0) {
            return BELOW_50K;
        }
        for (DepositBand band : new DepositBand[] { TO_100K, TO_300K, TO_1M }) {
            if (balance.compareTo(band.upperInclusive) <= 0) {
                return band;
            }
        }
        return OVER_1M;
    }
}
