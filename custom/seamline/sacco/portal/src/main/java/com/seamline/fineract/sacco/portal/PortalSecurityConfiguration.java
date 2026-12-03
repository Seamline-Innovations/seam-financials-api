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

import org.apache.fineract.infrastructure.businessdate.service.BusinessDateReadPlatformService;
import org.apache.fineract.infrastructure.core.service.tenant.TenantDetailsService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/**
 * The member portal's own filter chain for /api/v1/seam/portal/**, ahead of Fineract's (which covers /api/**): no
 * Fineract sign-in, no basic auth, no server session. Members sign in with their member number and PIN; the portal's
 * filters resolve the tenant and the member's session. Staff endpoints (/api/v1/seam/portal-access/**) are not matched
 * here (the pattern needs the whole segment "portal") and stay under Fineract's sign-in and permissions.
 */
@Configuration(proxyBeanMethods = false)
public class PortalSecurityConfiguration {

    /** Just after the M-Pesa callbacks' chain (HIGHEST_PRECEDENCE), before Fineract's. */
    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 1;
    public static final String PATTERN = "/api/*/seam/portal/**";

    @Bean
    @Order(ORDER)
    public SecurityFilterChain seamPortalFilterChain(HttpSecurity http, TenantDetailsService tenants,
            BusinessDateReadPlatformService businessDates, PortalProperties properties, PortalAuthService auth) throws Exception {
        http.securityMatcher(PathPatternRequestMatcher.withDefaults().matcher(PATTERN))
                .authorizeHttpRequests(a -> a.anyRequest().permitAll()).csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable).formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable).requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new PortalTenantFilter(tenants, businessDates, properties), SecurityContextHolderFilter.class)
                .addFilterAfter(new PortalAuthFilter(auth), PortalTenantFilter.class);
        return http.build();
    }
}
