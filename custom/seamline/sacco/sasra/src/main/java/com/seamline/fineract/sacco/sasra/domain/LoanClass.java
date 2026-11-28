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
 * SASRA asset classes for loans and their provision rates: regulation 41(3) (classes, arrears days or instalments
 * outstanding) and regulation 44(1) (rates) of the Sacco Societies (Deposit-Taking Sacco Business) Regulations, 2010.
 * See custom/seamline/docs/sasra-returns.md.
 */
public enum LoanClass {

    PERFORMING("Performing", "Up to date", new BigDecimal("0.01")), //
    WATCH("Watch", "1 to 30 days, or 1 instalment outstanding", new BigDecimal("0.05")), //
    SUBSTANDARD("Substandard", "31 to 180 days, or 2 to 6 instalments outstanding", new BigDecimal("0.25")), //
    DOUBTFUL("Doubtful", "181 to 360 days, or 7 to 12 instalments outstanding", new BigDecimal("0.50")), //
    LOSS("Loss", "Over 360 days, or more than 12 instalments outstanding", new BigDecimal("1.00"));

    private final String label;
    private final String band;
    private final BigDecimal provisionRate;

    LoanClass(String label, String band, BigDecimal provisionRate) {
        this.label = label;
        this.band = band;
        this.provisionRate = provisionRate;
    }

    public String getLabel() {
        return label;
    }

    public String getBand() {
        return band;
    }

    public BigDecimal getProvisionRate() {
        return provisionRate;
    }
}
