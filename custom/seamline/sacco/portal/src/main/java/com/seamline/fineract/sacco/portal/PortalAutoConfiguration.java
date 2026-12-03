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

import com.seamline.fineract.sacco.mpesa.MemberDirectory;
import com.seamline.fineract.sacco.mpesa.MpesaAutoConfiguration;
import com.seamline.fineract.sacco.mpesa.MpesaStore;
import com.seamline.fineract.sacco.mpesa.PaymentPrompts;
import com.seamline.fineract.sacco.mpesa.SystemContext;
import java.time.Clock;
import org.apache.fineract.commands.service.PortfolioCommandSourceWritePlatformService;
import org.apache.fineract.infrastructure.core.domain.FineractRequestContextHolder;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Seam Financials member portal inside Fineract: the members' API under /api/v1/seam/portal (its own sign-in) and the
 * staff API under /api/v1/seam/portal-access (Fineract's sign-in). Payments reuse the M-Pesa module's prompts.
 */
@AutoConfiguration(after = MpesaAutoConfiguration.class)
@EnableConfigurationProperties(PortalProperties.class)
@Import(PortalSecurityConfiguration.class)
public class PortalAutoConfiguration {

    private static final Clock CLOCK = Clock.systemUTC();

    @Bean
    public PortalAccessStore seamPortalAccessStore(JdbcTemplate jdbcTemplate) {
        return new PortalAccessStore(jdbcTemplate);
    }

    @Bean
    public PortalReader seamPortalReader(JdbcTemplate jdbcTemplate) {
        return new PortalReader(jdbcTemplate);
    }

    @Bean
    public PortalAuthService seamPortalAuthService(PortalAccessStore store,
            @Qualifier("requiresNewTransactionTemplate") TransactionTemplate transactions) {
        return new PortalAuthService(store, transactions, CLOCK);
    }

    @Bean
    public PortalPayments seamPortalPayments(MemberDirectory directory, PaymentPrompts prompts, MpesaStore mpesa, PortalReader reader,
            PortalAccessStore store) {
        return new PortalPayments(directory, prompts, mpesa, reader, store, CLOCK);
    }

    @Bean
    public LoanRequestService seamPortalLoanRequests(PortalReader reader, PortalAccessStore store, SystemContext system,
            PortfolioCommandSourceWritePlatformService commands, FineractRequestContextHolder requestContext,
            @Qualifier("requiresNewTransactionTemplate") TransactionTemplate transactions) {
        return new LoanRequestService(reader, store, system, commands, requestContext, transactions, CLOCK);
    }

    @Bean
    public PortalApiResource seamPortalApiResource(PortalAuthService auth, PortalReader reader, PortalPayments payments,
            LoanRequestService loanRequests) {
        return new PortalApiResource(auth, reader, payments, loanRequests);
    }

    @Bean
    public PortalAccessApiResource seamPortalAccessApiResource(PlatformSecurityContext security, PortalAuthService auth,
            PortalAccessStore store, PortalProperties properties) {
        return new PortalAccessApiResource(security, auth, store, properties);
    }

    @Bean
    public PortalExceptionMapper seamPortalExceptionMapper() {
        return new PortalExceptionMapper();
    }
}
