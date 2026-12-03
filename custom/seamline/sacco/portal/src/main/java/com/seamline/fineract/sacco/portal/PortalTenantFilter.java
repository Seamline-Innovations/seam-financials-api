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

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.apache.fineract.infrastructure.businessdate.service.BusinessDateReadPlatformService;
import org.apache.fineract.infrastructure.core.domain.ActionContext;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.infrastructure.core.service.tenant.TenantDetailsService;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Resolves the tenant for member requests, which carry no Fineract sign-in: the Fineract-Platform-TenantId header
 * (nginx injects it for /api/v1/seam/portal/), else the configured tenant. Business dates are set as Fineract's own
 * tenant filter sets them; the thread is cleared after.
 */
public class PortalTenantFilter extends OncePerRequestFilter {

    private final TenantDetailsService tenants;
    private final BusinessDateReadPlatformService businessDates;
    private final PortalProperties properties;

    public PortalTenantFilter(TenantDetailsService tenants, BusinessDateReadPlatformService businessDates, PortalProperties properties) {
        this.tenants = tenants;
        this.businessDates = businessDates;
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String tenantId = request.getHeader("Fineract-Platform-TenantId");
        if (tenantId == null || tenantId.isBlank()) {
            tenantId = properties.getTenant();
        }
        try {
            ThreadLocalContextUtil.reset();
            try {
                ThreadLocalContextUtil.setTenant(tenants.loadTenantById(tenantId));
            } catch (RuntimeException e) {
                PortalAuthFilter.answer(response, 404, PortalException.NOT_FOUND, false);
                return;
            }
            ThreadLocalContextUtil.setActionContext(ActionContext.DEFAULT);
            ThreadLocalContextUtil.setBusinessDates(businessDates.getBusinessDates());
            chain.doFilter(request, response);
        } finally {
            ThreadLocalContextUtil.reset();
        }
    }
}
