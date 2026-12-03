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

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * An answer to the member's phone other than success: the HTTP status and {@code {message}} (plus any extra fields).
 */
public class PortalException extends RuntimeException {

    public static final String NOT_FOUND = "Not found.";

    private final int status;
    private final Map<String, Object> extra = new LinkedHashMap<>();

    public PortalException(int status, String message) {
        super(message);
        this.status = status;
    }

    public PortalException(int status, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    public static PortalException badRequest(String message) {
        return new PortalException(400, message);
    }

    public static PortalException badRequest(String message, Throwable cause) {
        return new PortalException(400, message, cause);
    }

    public static PortalException unauthorized(String message) {
        return new PortalException(401, message);
    }

    /** Anything that is not the signed-in member's own: answered as if it did not exist. */
    public static PortalException notFound() {
        return new PortalException(404, NOT_FOUND);
    }

    public PortalException with(String key, Object value) {
        extra.put(key, value);
        return this;
    }

    public int getStatus() {
        return status;
    }

    public Map<String, Object> body() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("message", getMessage());
        m.putAll(extra);
        return m;
    }
}
