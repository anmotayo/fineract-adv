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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.advancly.fineract.portfolio.transactiondetails.data.SavingsTransactionDetailsData;
import com.google.gson.JsonParser;
import java.math.BigDecimal;
import org.apache.fineract.infrastructure.core.api.JsonCommand;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SavingsTransactionDetailsDataValidatorTest {

    private final SavingsTransactionDetailsDataValidator validator = new SavingsTransactionDetailsDataValidator();

    @Test
    void aRequestWithoutDetailsHasNone() {
        assertThat(validator.extract(command("{\"transactionAmount\": 10}"))).isNull();
        assertThat(validator.extract(command("{\"transactionDetails\": null}"))).isNull();
    }

    @Test
    void everyFieldIsRead() {
        final SavingsTransactionDetailsData details = validator.extract(command("""
                {"transactionDetails": {"externalReferenceNumber": "REF-1", "sessionId": "S1", "senderAccountName": "Test Sender",
                 "senderAccountNumber": "1000000001", "senderBankCode": "000", "senderBankName": "Test Bank",
                 "recipientAccountName": "Test Recipient", "recipientAccountNumber": "2000000002", "recipientBankCode": "058",
                 "recipientBankName": "Other Bank", "feeCharge": 10.5, "transactionStatus": "Success", "transactionType": "Debit",
                 "responseCode": "00", "channelCode": 2, "responseMessage": "Approved", "aggregatorId": "7", "partnerCode": "P1",
                 "secondaryBeneficiaryAccountName": "Second", "secondaryBeneficiaryAccountNumber": "3000000003",
                 "transferCategory": "Salary Payment_SALA", "approvalReference": "APPR-1",
                 "documentPath": "https://teststorage.blob.core.windows.net/c/a.pdf"}}
                """));

        assertThat(details.externalReferenceNumber()).isEqualTo("REF-1");
        assertThat(details.feeCharge()).isEqualByComparingTo("10.5");
        assertThat(details.channelCode()).isEqualTo(2);
        assertThat(details.aggregatorId()).isEqualTo(7);
        assertThat(details.transferCategory()).isEqualTo("Salary Payment_SALA");
        assertThat(details.approvalReference()).isEqualTo("APPR-1");
        assertThat(details.documentPath()).isEqualTo("https://teststorage.blob.core.windows.net/c/a.pdf");
    }

    @Test
    void injectionTextIsKeptAsPlainText() {
        assertThat(validator.extract(command("{\"transactionDetails\": {\"sessionId\": \"x'); DROP TABLE m_note; --\"}}")).sessionId())
                .isEqualTo("x'); DROP TABLE m_note; --");
    }

    @Test
    void valuesAtTheirColumnLengthAreAccepted() {
        assertThat(validator.extract(command(details("externalReferenceNumber", "\"" + "a".repeat(50) + "\""))).externalReferenceNumber())
                .hasSize(50);
        assertThat(validator.extract(command(details("documentPath", "\"" + "a".repeat(500) + "\""))).documentPath()).hasSize(500);
    }

    @ParameterizedTest
    @ValueSource(strings = { "{\"transactionDetails\": \"not an object\"}", "{\"transactionDetails\": [1]}",
            "{\"transactionDetails\": {\"balance\": 1000}}", "{\"transactionDetails\": {\"savings_transaction_id\": 5}}",
            "{\"transactionDetails\": {\"externalReferenceNumber\": 12}}",
            "{\"transactionDetails\": {\"responseCode\": {\"nested\": \"x\"}}}", "{\"transactionDetails\": {\"channelCode\": \"two\"}}",
            "{\"transactionDetails\": {\"channelCode\": 1.5}}", "{\"transactionDetails\": {\"aggregatorId\": 99999999999}}",
            "{\"transactionDetails\": {\"feeCharge\": -1}}", "{\"transactionDetails\": {\"feeCharge\": 1.1234567}}",
            "{\"transactionDetails\": {\"feeCharge\": 12345678901234}}", "{\"transactionDetails\": {\"feeCharge\": \"abc\"}}",
            "{\"transactionDetails\": {\"feeCharge\": true}}" })
    void malformedOrUnknownDetailsAreRejected(final String json) {
        assertThatThrownBy(() -> validator.extract(command(json))).isInstanceOf(PlatformApiDataValidationException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = { "externalReferenceNumber:51", "responseCode:7", "transactionType:11", "transferCategory:151",
            "approvalReference:51", "documentPath:501", "senderAccountNumber:16" })
    void valuesLongerThanTheirColumnAreRejected(final String fieldAndLength) {
        final String[] parts = fieldAndLength.split(":");
        final String json = details(parts[0], "\"" + "a".repeat(Integer.parseInt(parts[1])) + "\"");

        assertThatThrownBy(() -> validator.extract(command(json))).isInstanceOf(PlatformApiDataValidationException.class);
    }

    @Test
    void theLargestFeeThatFitsItsColumnIsAccepted() {
        assertThat(validator.extract(command(details("feeCharge", "1234567890123.123456"))).feeCharge())
                .isEqualByComparingTo(new BigDecimal("1234567890123.123456"));
    }

    private static String details(final String field, final String jsonValue) {
        return "{\"transactionDetails\": {\"" + field + "\": " + jsonValue + "}}";
    }

    private static JsonCommand command(final String json) {
        final JsonCommand command = mock(JsonCommand.class);
        when(command.parsedJson()).thenReturn(JsonParser.parseString(json));
        return command;
    }
}
