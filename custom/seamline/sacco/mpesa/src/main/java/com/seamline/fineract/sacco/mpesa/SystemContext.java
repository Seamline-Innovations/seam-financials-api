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

import java.util.function.Supplier;
import org.apache.fineract.infrastructure.businessdate.service.BusinessDateReadPlatformService;
import org.apache.fineract.infrastructure.core.domain.ActionContext;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.infrastructure.core.service.tenant.TenantDetailsService;
import org.apache.fineract.useradministration.domain.AppUser;
import org.apache.fineract.useradministration.domain.AppUserRepositoryWrapper;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Work no person started (callbacks, the background worker) runs as Fineract's system user, as Fineract's own jobs do
 * (JobStarter): the tenant and business dates on the thread, and the system user as the authenticated principal. The
 * previous context is restored after.
 */
public class SystemContext {

    private final TenantDetailsService tenants;
    private final AppUserRepositoryWrapper users;
    private final BusinessDateReadPlatformService businessDates;
    private final TransactionTemplate transactions;

    public SystemContext(TenantDetailsService tenants, AppUserRepositoryWrapper users, BusinessDateReadPlatformService businessDates,
            TransactionTemplate transactions) {
        this.tenants = tenants;
        this.users = users;
        this.businessDates = businessDates;
        this.transactions = transactions;
    }

    /** Runs as the system user; in the given tenant when no tenant is on the thread yet. */
    public <T> T asSystem(String tenantIdentifier, Supplier<T> work) {
        boolean setTenant = ThreadLocalContextUtil.getTenant() == null;
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        try {
            if (setTenant) {
                FineractPlatformTenant tenant = tenants.loadTenantById(tenantIdentifier);
                ThreadLocalContextUtil.setTenant(tenant);
                ThreadLocalContextUtil.setActionContext(ActionContext.DEFAULT);
                ThreadLocalContextUtil.setBusinessDates(businessDates.getBusinessDates());
            }
            AppUser system = transactions.execute(s -> {
                AppUser user = users.fetchSystemUser();
                user.getAuthorities(); // loads the roles while the session is open
                return user;
            });
            SecurityContextHolder.getContext()
                    .setAuthentication(new UsernamePasswordAuthenticationToken(system, system.getPassword(), system.getAuthorities()));
            return work.get();
        } finally {
            SecurityContextHolder.getContext().setAuthentication(previous);
            if (setTenant) {
                ThreadLocalContextUtil.reset();
            }
        }
    }
}
