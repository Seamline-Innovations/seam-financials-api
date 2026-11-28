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

import java.time.Clock;
import java.util.List;
import org.apache.fineract.commands.service.PortfolioCommandSourceWritePlatformService;
import org.apache.fineract.infrastructure.businessdate.service.BusinessDateReadPlatformService;
import org.apache.fineract.infrastructure.core.domain.FineractRequestContextHolder;
import org.apache.fineract.infrastructure.core.service.tenant.TenantDetailsService;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.useradministration.domain.AppUserRepositoryWrapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Seam Financials M-Pesa (Paybill C2B and STK push) inside Fineract. Starts in SIMULATOR mode by default; refuses to
 * start in a mode that cannot work (PRODUCTION, or SANDBOX without its credentials).
 */
@AutoConfiguration
@EnableConfigurationProperties(MpesaProperties.class)
@Import(MpesaCallbackSecurityConfiguration.class)
public class MpesaAutoConfiguration {

    private static final Clock CLOCK = Clock.systemUTC();

    @Bean
    public MpesaStore seamMpesaStore(JdbcTemplate jdbcTemplate, MpesaProperties properties) {
        List<String> problems = properties.problems();
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Seam M-Pesa cannot start: " + String.join(" ", problems));
        }
        return new MpesaStore(jdbcTemplate);
    }

    @Bean
    public MemberDirectory seamMpesaMemberDirectory(JdbcTemplate jdbcTemplate, MpesaProperties properties) {
        return new MemberDirectory(jdbcTemplate, properties);
    }

    @Bean
    public DarajaClient seamMpesaDarajaClient(MpesaProperties properties) {
        return new DarajaClient(properties, CLOCK);
    }

    @Bean
    public SystemContext seamMpesaSystemContext(TenantDetailsService tenants, AppUserRepositoryWrapper users,
            BusinessDateReadPlatformService businessDates, @Qualifier("requiresNewTransactionTemplate") TransactionTemplate transactions) {
        return new SystemContext(tenants, users, businessDates, transactions);
    }

    @Bean
    public PaymentPoster seamMpesaPaymentPoster(MpesaStore store, MemberDirectory directory,
            PortfolioCommandSourceWritePlatformService commands, PlatformSecurityContext security,
            FineractRequestContextHolder requestContext, @Qualifier("requiresNewTransactionTemplate") TransactionTemplate transactions,
            MpesaProperties properties) {
        return new PaymentPoster(store, directory, commands, security, requestContext, transactions, properties, CLOCK);
    }

    @Bean
    public PaymentPrompts seamMpesaPaymentPrompts(MpesaStore store, MemberDirectory directory, PaymentPoster poster, DarajaClient daraja,
            @Qualifier("requiresNewTransactionTemplate") TransactionTemplate transactions, MpesaProperties properties) {
        return new PaymentPrompts(store, directory, poster, daraja, transactions, properties, CLOCK);
    }

    @Bean
    public MpesaWorker seamMpesaWorker(SystemContext system, PaymentPrompts prompts, PaymentPoster poster, MpesaStore store,
            MpesaProperties properties) {
        return new MpesaWorker(system, prompts, poster, store, properties, CLOCK);
    }

    @Bean
    public MpesaApiResource seamMpesaApiResource(PlatformSecurityContext security, MpesaStore store, MemberDirectory directory,
            PaymentPoster poster, PaymentPrompts prompts, DarajaClient daraja, MpesaProperties properties, SystemContext system) {
        return new MpesaApiResource(security, store, directory, poster, prompts, daraja, properties, CLOCK, system);
    }

    @Bean
    public MpesaCallbackApiResource seamMpesaCallbackApiResource(MpesaProperties properties, PaymentPrompts prompts, PaymentPoster poster,
            SystemContext system) {
        return new MpesaCallbackApiResource(properties, prompts, poster, system);
    }
}
