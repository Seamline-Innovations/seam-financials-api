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
package com.seamline.fineract.sacco.mpesa;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.stream.Collectors;

/** Where a payment goes: posting lines, or suspense with the reason in plain words. */
public record AllocationPlan(List<PlannedLine> lines, String suspenseReason) {

    public static AllocationPlan suspense(String reason) {
        return new AllocationPlan(List.of(), reason);
    }

    public boolean isSuspense() {
        return suspenseReason != null;
    }

    public String describe() {
        return isSuspense() ? "In suspense: " + suspenseReason
                : "Posted to " + lines.stream().map(l -> l.label() + " KES " + l.amount().setScale(2, RoundingMode.HALF_UP).toPlainString())
                        .collect(Collectors.joining("; "));
    }

    public BigDecimal total() {
        return lines.stream().map(PlannedLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
