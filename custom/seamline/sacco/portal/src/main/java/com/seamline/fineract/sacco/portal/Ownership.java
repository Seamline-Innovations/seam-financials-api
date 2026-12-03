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

import java.util.Optional;

/**
 * Every account, loan or payment id in a portal path must belong to the signed-in member; anything else, including an
 * id that does not exist, is answered 404 the same way, so ids of other members cannot be probed.
 */
public final class Ownership {

    private Ownership() {}

    /** {@code owner} is the client id the record belongs to (empty when there is no such record). */
    public static void require(Optional<Long> owner, long clientId) {
        if (owner == null || owner.isEmpty() || owner.get() != clientId) {
            throw PortalException.notFound();
        }
    }

    /** A path id: digits only, else 404. */
    public static long id(String text) {
        if (text == null || text.isEmpty() || text.length() > 18 || !text.chars().allMatch(Character::isDigit)) {
            throw PortalException.notFound();
        }
        return Long.parseLong(text);
    }
}
