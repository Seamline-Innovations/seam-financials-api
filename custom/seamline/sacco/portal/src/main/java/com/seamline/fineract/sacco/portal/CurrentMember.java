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

/**
 * The signed-in member for the request being served (request-scoped: set by {@link PortalAuthFilter} on the request's
 * thread and cleared when the request ends), and the caller's address for the audit trail.
 */
public final class CurrentMember {

    /**
     * A valid session: the member's client id, the stored hash of the token, and whether a new PIN must be set first.
     */
    public record Session(long clientId, String tokenHash, boolean mustChangePin) {
    }

    private record State(String ip, Session session) {
    }

    private static final ThreadLocal<State> CURRENT = new ThreadLocal<>();

    private CurrentMember() {}

    static void begin(String ip) {
        CURRENT.set(new State(ip, null));
    }

    static void signedIn(Session session) {
        State s = CURRENT.get();
        CURRENT.set(new State(s == null ? null : s.ip(), session));
    }

    static void clear() {
        CURRENT.remove();
    }

    /** The session; never null inside the portal's signed-in endpoints (the filter refuses requests without one). */
    public static Session session() {
        State s = CURRENT.get();
        if (s == null || s.session() == null) {
            throw PortalException.unauthorized("Sign in to continue.");
        }
        return s.session();
    }

    public static long clientId() {
        return session().clientId();
    }

    public static String ip() {
        State s = CURRENT.get();
        return s == null ? null : s.ip();
    }
}
