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
package com.advancly.fineract.portfolio.transactiondetails.validator;

import com.advancly.fineract.portfolio.transactiondetails.data.SavingsTransactionDetailsData;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.fineract.infrastructure.core.api.JsonCommand;
import org.apache.fineract.infrastructure.core.data.ApiParameterError;
import org.apache.fineract.infrastructure.core.data.DataValidatorBuilder;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.springframework.stereotype.Component;

/**
 * Reads the optional {@code transactionDetails} object of a deposit, withdrawal or transfer request. Every value is
 * checked against its column before any money moves, because a value the table rejects would roll the transaction back.
 */
@Component
public class SavingsTransactionDetailsDataValidator {

    public static final String TRANSACTION_DETAILS_PARAM_NAME = "transactionDetails";
    private static final String RESOURCE = "savingsaccount.transaction.details";

    /** Text fields and their column lengths in {@code cu_savings_transaction_details}. */
    private static final Map<String, Integer> TEXT_FIELDS = new LinkedHashMap<>();

    static {
        TEXT_FIELDS.put("externalReferenceNumber", 50);
        TEXT_FIELDS.put("sessionId", 50);
        TEXT_FIELDS.put("senderAccountName", 70);
        TEXT_FIELDS.put("senderAccountNumber", 15);
        TEXT_FIELDS.put("senderBankCode", 10);
        TEXT_FIELDS.put("senderBankName", 60);
        TEXT_FIELDS.put("recipientAccountName", 70);
        TEXT_FIELDS.put("recipientAccountNumber", 15);
        TEXT_FIELDS.put("recipientBankCode", 10);
        TEXT_FIELDS.put("recipientBankName", 50);
        TEXT_FIELDS.put("transactionStatus", 10);
        TEXT_FIELDS.put("transactionType", 10);
        TEXT_FIELDS.put("responseCode", 6);
        TEXT_FIELDS.put("responseMessage", 100);
        TEXT_FIELDS.put("partnerCode", 15);
        TEXT_FIELDS.put("secondaryBeneficiaryAccountName", 150);
        TEXT_FIELDS.put("secondaryBeneficiaryAccountNumber", 20);
        TEXT_FIELDS.put("transferCategory", 150);
        TEXT_FIELDS.put("approvalReference", 50);
        TEXT_FIELDS.put("documentPath", 500);
    }

    private static final List<String> INTEGER_FIELDS = List.of("channelCode", "aggregatorId");
    private static final String FEE_CHARGE = "feeCharge";
    private static final JsonPrimitive NOT_A_PLAIN_VALUE = new JsonPrimitive(Boolean.FALSE);

    // FeeCharge is DECIMAL(19, 6).
    private static final int FEE_CHARGE_INTEGER_DIGITS = 13;
    private static final int FEE_CHARGE_SCALE = 6;

    /**
     * Returns the details in the request, or null when it has none.
     *
     * @throws PlatformApiDataValidationException
     *             when the details are not an object, contain unknown fields, or a value does not fit its column
     */
    public SavingsTransactionDetailsData extract(final JsonCommand command) {
        final JsonElement root = command.parsedJson();
        if (root == null || !root.isJsonObject()) {
            return null;
        }
        final JsonElement element = root.getAsJsonObject().get(TRANSACTION_DETAILS_PARAM_NAME);
        if (element == null || element.isJsonNull()) {
            return null;
        }

        final List<ApiParameterError> errors = new ArrayList<>();
        final DataValidatorBuilder validator = new DataValidatorBuilder(errors).resource(RESOURCE);
        if (!element.isJsonObject()) {
            validator.reset().parameter(TRANSACTION_DETAILS_PARAM_NAME).failWithCode("must.be.an.object");
            throw new PlatformApiDataValidationException(errors);
        }

        final JsonObject details = element.getAsJsonObject();
        for (final String key : details.keySet()) {
            if (!TEXT_FIELDS.containsKey(key) && !INTEGER_FIELDS.contains(key) && !FEE_CHARGE.equals(key)) {
                validator.reset().parameter(TRANSACTION_DETAILS_PARAM_NAME + "." + key).failWithCode("not.supported");
            }
        }

        final Map<String, String> text = new LinkedHashMap<>();
        TEXT_FIELDS.forEach((name, maxLength) -> text.put(name, readText(details, name, maxLength, validator)));
        final Integer channelCode = readInteger(details, "channelCode", validator);
        final Integer aggregatorId = readInteger(details, "aggregatorId", validator);
        final BigDecimal feeCharge = readFeeCharge(details, validator);

        if (!errors.isEmpty()) {
            throw new PlatformApiDataValidationException(errors);
        }

        return new SavingsTransactionDetailsData(text.get("externalReferenceNumber"), text.get("sessionId"), text.get("senderAccountName"),
                text.get("senderAccountNumber"), text.get("senderBankCode"), text.get("senderBankName"), text.get("recipientAccountName"),
                text.get("recipientAccountNumber"), text.get("recipientBankCode"), text.get("recipientBankName"), feeCharge,
                text.get("transactionStatus"), text.get("transactionType"), text.get("responseCode"), channelCode,
                text.get("responseMessage"), aggregatorId, text.get("partnerCode"), text.get("secondaryBeneficiaryAccountName"),
                text.get("secondaryBeneficiaryAccountNumber"), text.get("transferCategory"), text.get("approvalReference"),
                text.get("documentPath"));
    }

    private static String readText(final JsonObject details, final String name, final int maxLength, final DataValidatorBuilder validator) {
        final JsonPrimitive value = primitive(details, name);
        if (value == null) {
            return null;
        }
        if (!value.isString()) {
            validator.reset().parameter(TRANSACTION_DETAILS_PARAM_NAME + "." + name).failWithCode("must.be.text");
            return null;
        }
        final String text = value.getAsString();
        validator.reset().parameter(TRANSACTION_DETAILS_PARAM_NAME + "." + name).value(text).notExceedingLengthOf(maxLength);
        return text;
    }

    private static Integer readInteger(final JsonObject details, final String name, final DataValidatorBuilder validator) {
        final JsonPrimitive value = primitive(details, name);
        if (value == null) {
            return null;
        }
        try {
            if (value.isNumber() || value.isString()) {
                return new BigDecimal(value.getAsString()).intValueExact();
            }
        } catch (final NumberFormatException | ArithmeticException e) {
            // reported below
        }
        validator.reset().parameter(TRANSACTION_DETAILS_PARAM_NAME + "." + name).failWithCode("must.be.a.whole.number");
        return null;
    }

    private static BigDecimal readFeeCharge(final JsonObject details, final DataValidatorBuilder validator) {
        final JsonPrimitive value = primitive(details, FEE_CHARGE);
        if (value == null) {
            return null;
        }
        try {
            if (value.isNumber() || value.isString()) {
                final BigDecimal fee = new BigDecimal(value.getAsString());
                if (fee.signum() >= 0 && fee.scale() <= FEE_CHARGE_SCALE && fee.precision() - fee.scale() <= FEE_CHARGE_INTEGER_DIGITS) {
                    return fee;
                }
            }
        } catch (final NumberFormatException e) {
            // reported below
        }
        validator.reset().parameter(TRANSACTION_DETAILS_PARAM_NAME + "." + FEE_CHARGE).failWithCode("invalid.amount");
        return null;
    }

    private static JsonPrimitive primitive(final JsonObject details, final String name) {
        final JsonElement value = details.get(name);
        if (value == null || value.isJsonNull()) {
            return null;
        }
        // Objects and arrays become a value that is neither text nor a number, so every field rejects them.
        return value.isJsonPrimitive() ? value.getAsJsonPrimitive() : NOT_A_PLAIN_VALUE;
    }
}
