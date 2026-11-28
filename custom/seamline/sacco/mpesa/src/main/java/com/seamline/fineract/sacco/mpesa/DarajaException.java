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

import lombok.Getter;

/**
 * Daraja refused a request or could not be reached. {@code sentNothing}: raised before the request was posted (fetching
 * the token).
 */
@Getter
public class DarajaException extends RuntimeException {

    /** Daraja refused our consumer key and secret: our set-up, not the payer, is at fault. */
    public static final String CREDENTIALS_REFUSED = "credentials";
    /** No answer in time: whether Daraja took the request is unknown, so it is never sent again by itself. */
    public static final String TIMED_OUT = "timeout";
    public static final String BUSY = "busy";

    private final String code;
    private final boolean retryable;
    private final boolean sentNothing;

    public DarajaException(String code, String message, boolean retryable, boolean sentNothing) {
        super("Daraja " + code + ": " + message);
        this.code = code;
        this.retryable = retryable;
        this.sentNothing = sentNothing;
    }

    public DarajaException(String code, String message, boolean retryable, boolean sentNothing, Throwable cause) {
        super("Daraja " + code + ": " + message, cause);
        this.code = code;
        this.retryable = retryable;
        this.sentNothing = sentNothing;
    }
}
