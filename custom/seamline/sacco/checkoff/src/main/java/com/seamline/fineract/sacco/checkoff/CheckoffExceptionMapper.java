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
package com.seamline.fineract.sacco.checkoff;

import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Answers a {@link CheckoffException} in Fineract's error shape (defaultUserMessage and errors[]), so the web app shows
 * the message.
 */
@Provider
@Component
public class CheckoffExceptionMapper implements ExceptionMapper<CheckoffException> {

    @Override
    public Response toResponse(CheckoffException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("developerMessage", e.getMessage());
        body.put("httpStatusCode", String.valueOf(e.getStatus()));
        body.put("defaultUserMessage", e.getMessage());
        body.put("userMessageGlobalisationCode", "error.msg.seam.checkoff");
        body.put("errors", List.of(Map.of("defaultUserMessage", e.getMessage(), "developerMessage", e.getMessage())));
        return Response.status(e.getStatus()).entity(body).type(MediaType.APPLICATION_JSON).build();
    }
}
