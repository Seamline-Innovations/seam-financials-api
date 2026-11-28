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

import com.seamline.fineract.sacco.sasra.data.SasraReturnData.ReturnSet;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.SasraReturn;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.apache.fineract.infrastructure.core.data.ApiParameterError;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.infrastructure.core.exception.ResourceNotFoundException;
import org.apache.fineract.infrastructure.core.service.DateUtils;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.useradministration.domain.AppUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Prepares the returns for a date, for a signed-in user holding READ_SEAM_SASRA (or ALL_FUNCTIONS /
 * ALL_FUNCTIONS_READ).
 */
@Service
@RequiredArgsConstructor
public class SasraReturnsService {

    public static final String PERMISSION_ENTITY = "SEAM_SASRA";

    private static final DateTimeFormatter GENERATED = DateTimeFormatter.ofPattern("d MMMM yyyy HH:mm", Locale.ENGLISH);

    private final PlatformSecurityContext context;
    private final SasraReadRepository repository;

    @Value("${seamline.sasra.sacco-name:Seam Financials Demo SACCO}")
    private String saccoName;

    /** All four returns. asAt is yyyy-MM-dd; blank means today (the tenant's business date). */
    @Transactional(readOnly = true)
    public ReturnSet returns(String asAt) {
        AppUser user = context.authenticatedUser();
        user.validateHasReadPermission(PERMISSION_ENTITY);
        LocalDate date = parse(asAt);
        List<SasraReturn> returns = SasraCalculator.compute(repository.load(date));
        String preparedBy = user.getDisplayName() == null || user.getDisplayName().isBlank() ? user.getUsername()
                : user.getDisplayName() + " (" + user.getUsername() + ")";
        return new ReturnSet(date.toString(), saccoName, DateUtils.getLocalDateTimeOfTenant().format(GENERATED), preparedBy, returns);
    }

    public SasraReturn one(ReturnSet set, String code) {
        return set.returns().stream().filter(r -> r.code().equals(code)).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("error.msg.seam.sasra.return.not.found",
                        "There is no return called " + code + ".", new Object[] { code }));
    }

    static LocalDate parse(String asAt) {
        LocalDate today = DateUtils.getBusinessLocalDate();
        if (asAt == null || asAt.isBlank()) {
            return today;
        }
        LocalDate date;
        try {
            date = LocalDate.parse(asAt.trim());
        } catch (DateTimeParseException e) {
            throw invalid("validation.msg.seam.sasra.asAt.invalid", "The as-at date must be a date in the form yyyy-MM-dd.", e);
        }
        if (date.isAfter(today)) {
            throw invalid("validation.msg.seam.sasra.asAt.future", "A return cannot be prepared for a date after today (" + today + ").",
                    null);
        }
        return date;
    }

    private static PlatformApiDataValidationException invalid(String code, String message, Throwable cause) {
        return new PlatformApiDataValidationException("validation.msg.validation.errors.exist", message,
                List.of(ApiParameterError.parameterError(code, message, "asAt")), cause);
    }
}
