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
package com.advancly.fineract.portfolio.transactiondetails.api;

import com.advancly.fineract.portfolio.transactiondetails.data.SavingsTransactionDetailsData;
import com.advancly.fineract.portfolio.transactiondetails.service.SavingsTransactionDetailsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import lombok.RequiredArgsConstructor;
import org.apache.fineract.infrastructure.core.serialization.DefaultToApiJsonSerializer;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.portfolio.savings.SavingsApiConstants;
import org.springframework.stereotype.Component;

@Path("/v1/savingsaccounts/{savingsId}/transactions/{transactionId}/details")
@Component
@Tag(name = "Savings Transaction Details", description = "Transfer and channel details saved with a savings transaction")
@RequiredArgsConstructor
public class SavingsTransactionDetailsApiResource {

    private final PlatformSecurityContext context;
    private final SavingsTransactionDetailsService savingsTransactionDetailsService;
    private final DefaultToApiJsonSerializer<SavingsTransactionDetailsData> toApiJsonSerializer;

    @GET
    @Produces({ MediaType.APPLICATION_JSON })
    @Operation(summary = "Retrieve a savings transaction's details", description = "Example Request:\n\n"
            + "GET /savingsaccounts/1/transactions/10/details")
    public String retrieve(@PathParam("savingsId") @Parameter(description = "savingsId") final Long savingsId,
            @PathParam("transactionId") @Parameter(description = "transactionId") final Long transactionId) {

        this.context.authenticatedUser().validateHasReadPermission(SavingsApiConstants.SAVINGS_ACCOUNT_RESOURCE_NAME);

        return this.toApiJsonSerializer.serialize(this.savingsTransactionDetailsService.retrieve(savingsId, transactionId));
    }
}
