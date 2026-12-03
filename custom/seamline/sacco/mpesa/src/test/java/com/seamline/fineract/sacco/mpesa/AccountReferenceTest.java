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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class AccountReferenceTest {

    @ParameterizedTest
    @CsvSource({ "M1001,MEMBER_DEFAULT,M1001", "m1001,MEMBER_DEFAULT,M1001", "' M 1001 ',MEMBER_DEFAULT,M1001", "M1001-D,DEPOSITS,M1001",
            "m1001-d,DEPOSITS,M1001", "M1001D,DEPOSITS,M1001", "M1001-S,SAVINGS,M1001", "M1001 - L,OLDEST_LOAN,M1001",
            "M123456-L,OLDEST_LOAN,M123456", "M1001-SH,SHARES,M1001", "m1001 sh,SHARES,M1001", "M1001SH,SHARES,M1001" })
    void member_numbers_and_suffixes(String text, TargetKind kind, String member) {
        AccountReference r = AccountReference.parse(text);
        assertEquals(kind, r.kind());
        assertEquals(member, r.memberNumber());
        assertNull(r.accountNumber());
    }

    @ParameterizedTest
    @ValueSource(strings = { "000000012", "12", " 000 000 012 " })
    void fineract_account_numbers(String text) {
        AccountReference r = AccountReference.parse(text);
        assertEquals(TargetKind.ACCOUNT_NUMBER, r.kind());
        assertEquals(text.replace(" ", ""), r.accountNumber());
        assertNull(r.accountType());
    }

    @ParameterizedTest
    @CsvSource({ "L000000006,LOAN,000000006", "l 000000006,LOAN,000000006", "S000000012,SAVINGS,000000012" })
    void typed_account_numbers(String text, String type, String number) {
        AccountReference r = AccountReference.parse(text);
        assertEquals(TargetKind.ACCOUNT_NUMBER, r.kind());
        assertEquals(type, r.accountType());
        assertEquals(number, r.accountNumber());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "M100", "M1001-X", "M1001-DD", "M1001-SHH", "M1001-HS", "X1001", "ABC", "M1001234", "1001-D", "M-1001",
            "0712345678x", "X000000006", "L" })
    void anything_else_is_unknown(String text) {
        assertEquals(TargetKind.UNKNOWN, AccountReference.parse(text).kind());
    }

    @ParameterizedTest
    @CsvSource({ "0712345678,254712345678", "712345678,254712345678", "+254 712 345 678,254712345678", "254112345678,254112345678",
            "0112345678,254112345678" })
    void phones_normalise(String text, String expected) {
        assertEquals(expected, Phones.normalise(text));
    }

    @ParameterizedTest
    @ValueSource(strings = { "0812345678", "07123", "abc", "25471234567890" })
    void bad_phones_are_refused(String text) {
        assertNull(Phones.normalise(text));
    }

    @ParameterizedTest
    @CsvSource({ "254712345678,2547*****678" })
    void phones_mask(String text, String expected) {
        assertEquals(expected, Phones.mask(text));
    }
}
