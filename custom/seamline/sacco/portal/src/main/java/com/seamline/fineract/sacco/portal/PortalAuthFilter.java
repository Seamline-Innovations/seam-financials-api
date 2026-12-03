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
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Member sign-in for /api/v1/seam/portal/**: every request but {@code POST auth/login} needs
 * {@code Authorization: Bearer
 * <token>} for a live session, whose member is put in {@link CurrentMember} for the request. A member signed in with a
 * one-time PIN may only set their own PIN (or sign out) until they do.
 */
public class PortalAuthFilter extends OncePerRequestFilter {

    private static final Pattern PORTAL_PATH = Pattern.compile("^/api/[^/]+/seam/portal/(.*?)/?$");
    private static final String LOGIN = "auth/login";
    private static final Set<String> ALLOWED_BEFORE_OWN_PIN = Set.of("auth/change-pin", "auth/logout");

    private final PortalAuthService auth;

    public PortalAuthFilter(PortalAuthService auth) {
        this.auth = auth;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = portalPath(request);
        CurrentMember.begin(clientIp(request));
        try {
            if (LOGIN.equals(path)) {
                chain.doFilter(request, response);
                return;
            }
            Optional<CurrentMember.Session> session = auth.authenticate(bearer(request));
            if (session.isEmpty()) {
                answer(response, 401, "Your session has ended. Sign in again.", false);
                return;
            }
            if (session.get().mustChangePin() && !ALLOWED_BEFORE_OWN_PIN.contains(path)) {
                answer(response, 403, "Set your own PIN first.", true);
                return;
            }
            CurrentMember.signedIn(session.get());
            chain.doFilter(request, response);
        } finally {
            CurrentMember.clear();
        }
    }

    /** The path after /api/v1/seam/portal/ ("auth/login", "loans/12"), or "" when it is not a portal path. */
    static String portalPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        if (uri == null) {
            return "";
        }
        if (context != null && !context.isEmpty() && uri.startsWith(context)) {
            uri = uri.substring(context.length());
        }
        Matcher m = PORTAL_PATH.matcher(uri);
        return m.matches() ? m.group(1) : "";
    }

    static String bearer(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        return header.substring(7).trim();
    }

    /** The phone's address as nginx passes it on (first X-Forwarded-For entry), else the connection's. */
    static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        String real = request.getHeader("X-Real-IP");
        return real != null && !real.isBlank() ? real.trim() : request.getRemoteAddr();
    }

    static void answer(HttpServletResponse response, int status, String message, boolean mustChangePin) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("message", message);
        if (mustChangePin) {
            body.put("mustChangePin", true);
        }
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write(PortalJson.GSON.toJson(body));
    }
}
