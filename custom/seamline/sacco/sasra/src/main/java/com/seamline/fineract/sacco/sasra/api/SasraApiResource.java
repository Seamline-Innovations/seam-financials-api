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
package com.seamline.fineract.sacco.sasra.api;

import com.seamline.fineract.sacco.sasra.data.SasraReturnData.ReturnSet;
import com.seamline.fineract.sacco.sasra.data.SasraReturnData.SasraReturn;
import com.seamline.fineract.sacco.sasra.service.SasraExcelWriter;
import com.seamline.fineract.sacco.sasra.service.SasraReturnsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * SASRA prudential returns for a deposit-taking SACCO, computed live from the ledger, loans and deposits as at a date:
 * capital adequacy (Form 1), liquidity (Form 2), statement of deposits (Form 3) and risk classification of assets and
 * provisioning (Form 4).
 */
@Path("/v1/seam/sasra")
@Component
@Tag(name = "Seam SASRA returns", description = "SASRA prudential returns (Sacco Societies (Deposit-Taking Sacco Business) Regulations, 2010)")
@RequiredArgsConstructor
public class SasraApiResource {

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final SasraReturnsService service;

    @GET
    @Path("returns")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(summary = "All four returns as at a date (default today)")
    public ReturnSet returns(@QueryParam("asAt") @Parameter(description = "yyyy-MM-dd") String asAt) {
        return service.returns(asAt);
    }

    @GET
    @Path("returns/{code}")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(summary = "One return: capital-adequacy, liquidity, deposits or risk-classification")
    public SasraReturn one(@PathParam("code") String code, @QueryParam("asAt") String asAt) {
        ReturnSet set = service.returns(asAt);
        return service.one(set, code);
    }

    @GET
    @Path("returns/{code}/excel")
    @Produces(XLSX)
    @Operation(summary = "One return as an Excel workbook")
    public Response oneExcel(@PathParam("code") String code, @QueryParam("asAt") String asAt) {
        ReturnSet set = service.returns(asAt);
        SasraReturn r = service.one(set, code);
        return file(SasraExcelWriter.write(set, List.of(r)), SasraExcelWriter.fileName(set, r.title()));
    }

    @GET
    @Path("excel")
    @Produces(XLSX)
    @Operation(summary = "Every return in one Excel workbook")
    public Response allExcel(@QueryParam("asAt") String asAt) {
        ReturnSet set = service.returns(asAt);
        return file(SasraExcelWriter.write(set, set.returns()), SasraExcelWriter.fileName(set, "returns"));
    }

    private static Response file(byte[] bytes, String name) {
        return Response.ok(bytes, XLSX).header("Content-Disposition", "attachment; filename=\"" + name + "\"").build();
    }
}
