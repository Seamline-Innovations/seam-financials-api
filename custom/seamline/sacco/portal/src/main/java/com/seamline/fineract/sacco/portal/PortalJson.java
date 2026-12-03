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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** JSON in and out for the portal API (amounts as numbers, dates as yyyy-MM-dd strings, nulls kept). */
final class PortalJson {

    static final Gson GSON = new GsonBuilder().serializeNulls().create();

    private PortalJson() {}

    static JsonObject object(String body) {
        try {
            JsonElement e = body == null || body.isBlank() ? new JsonObject() : JsonParser.parseString(body);
            if (!e.isJsonObject()) {
                throw PortalException.badRequest("The request is not understood.");
            }
            return e.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            throw PortalException.badRequest("The request is not understood.", e);
        }
    }

    static String text(JsonObject o, String name) {
        JsonElement e = o.get(name);
        return e == null || e.isJsonNull() || !e.isJsonPrimitive() ? null : e.getAsString().trim();
    }

    static BigDecimal decimal(JsonObject o, String name) {
        String t = text(o, name);
        if (t == null || t.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(t.replace(",", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static Long whole(JsonObject o, String name) {
        BigDecimal d = decimal(o, name);
        if (d == null) {
            return null;
        }
        try {
            return d.longValueExact();
        } catch (ArithmeticException e) {
            return null;
        }
    }

    static List<String> texts(JsonObject o, String name) {
        List<String> list = new ArrayList<>();
        JsonElement e = o.get(name);
        if (e != null && e.isJsonArray()) {
            for (JsonElement item : e.getAsJsonArray()) {
                if (item != null && item.isJsonPrimitive()) {
                    list.add(item.getAsString().trim());
                }
            }
        }
        return list;
    }
}
