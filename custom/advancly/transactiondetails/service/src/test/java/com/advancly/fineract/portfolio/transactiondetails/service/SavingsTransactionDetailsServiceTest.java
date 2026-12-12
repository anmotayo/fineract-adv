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
package com.advancly.fineract.portfolio.transactiondetails.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.advancly.fineract.portfolio.transactiondetails.data.SavingsTransactionDetailsData;
import com.advancly.fineract.portfolio.transactiondetails.validator.SavingsTransactionDetailsDataValidator;
import java.math.BigDecimal;
import java.util.List;
import org.apache.fineract.infrastructure.core.service.database.DatabaseSpecificSQLGenerator;
import org.apache.fineract.portfolio.savings.exception.SavingsAccountTransactionNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

@SuppressWarnings("unchecked")
class SavingsTransactionDetailsServiceTest {

    // Column positions in the insert.
    private static final int TRANSACTION_ID = 0;
    private static final int REFERENCE = 1;
    private static final int FEE = 11;
    private static final int STATUS = 12;
    private static final int TYPE = 13;
    private static final int DOCUMENT = 23;

    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final DatabaseSpecificSQLGenerator sqlGenerator = mock(DatabaseSpecificSQLGenerator.class);
    private SavingsTransactionDetailsService service;

    @BeforeEach
    void setUp() {
        when(sqlGenerator.escape(anyString())).thenAnswer(invocation -> "`" + invocation.getArgument(0) + "`");
        service = new SavingsTransactionDetailsService(new SavingsTransactionDetailsDataValidator(), jdbcTemplate, sqlGenerator);
    }

    @Test
    void aTransactionGetsOneRowWithItsOwnValues() {
        service.saveForTransaction(10L, SavingsTransactionDetailsData.builder().externalReferenceNumber("REF-1").transactionType("Credit")
                .documentPath("https://teststorage.blob.core.windows.net/c/a.pdf").build());

        final List<Object[]> rows = insertedRows();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)[TRANSACTION_ID]).isEqualTo(10L);
        assertThat(rows.get(0)[REFERENCE]).isEqualTo("REF-1");
        assertThat(rows.get(0)[TYPE]).isEqualTo("Credit");
        assertThat(rows.get(0)[DOCUMENT]).isEqualTo("https://teststorage.blob.core.windows.net/c/a.pdf");
    }

    @Test
    void valuesAreSentAsParametersNeverAsSql() {
        service.saveForTransaction(10L, SavingsTransactionDetailsData.builder().sessionId("x'); DROP TABLE m_note; --").build());

        final ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).batchUpdate(sql.capture(), anyList());
        assertThat(sql.getValue()).doesNotContain("DROP").startsWith("INSERT INTO cu_savings_transaction_details (");
        assertThat(sql.getValue().chars().filter(c -> c == '?').count()).isEqualTo(25);
    }

    @Test
    void nothingIsWrittenWithoutDetails() {
        service.saveForTransaction(10L, null);
        service.saveForTransfer(10L, null);

        verify(jdbcTemplate, never()).batchUpdate(anyString(), anyList());
    }

    @Test
    void detailsWithoutATransactionIdFailInsteadOfBeingDropped() {
        assertThatThrownBy(() -> service.saveForTransaction(null, SavingsTransactionDetailsData.builder().build()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void detailsForATransferWithoutSavingsLegsFailInsteadOfBeingDropped() {
        transferLegs(99L, null, null);

        assertThatThrownBy(() -> service.saveForTransfer(99L, SavingsTransactionDetailsData.builder().build()))
                .isInstanceOf(IllegalStateException.class);
        verify(jdbcTemplate, never()).batchUpdate(anyString(), anyList());
    }

    @Test
    void detailsForAnUnknownTransferFail() {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(98L))).thenReturn(List.of());

        assertThatThrownBy(() -> service.saveForTransfer(98L, SavingsTransactionDetailsData.builder().build()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aSavingsTransferGetsADebitAndACreditRowInOneBatch() {
        transferLegs(99L, 301L, 302L);
        service.saveForTransfer(99L, SavingsTransactionDetailsData.builder().externalReferenceNumber("REF-1").build());

        final List<Object[]> rows = insertedRows();
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)[TRANSACTION_ID]).isEqualTo(301L);
        assertThat(rows.get(0)[TYPE]).isEqualTo("Debit");
        assertThat(rows.get(0)[REFERENCE]).isEqualTo("REF-1");
        assertThat(rows.get(1)[TRANSACTION_ID]).isEqualTo(302L);
        assertThat(rows.get(1)[TYPE]).isEqualTo("Credit");
        assertThat((String) rows.get(1)[REFERENCE]).startsWith("REF-1").hasSize(10);
        assertThat(rows.get(0)[FEE]).isEqualTo(BigDecimal.ZERO);
        assertThat(rows.get(0)[STATUS]).isEqualTo("Success");
    }

    @Test
    void aTransferKeepsTheFeeAndStatusItWasGiven() {
        transferLegs(99L, 301L, 302L);
        service.saveForTransfer(99L,
                SavingsTransactionDetailsData.builder().feeCharge(BigDecimal.TEN).transactionStatus("Pending").build());

        assertThat(insertedRows()).allSatisfy(row -> {
            assertThat(row[FEE]).isEqualTo(BigDecimal.TEN);
            assertThat(row[STATUS]).isEqualTo("Pending");
        });
    }

    @Test
    void aTransferToOrFromALoanGetsOnlyTheSavingsSide() {
        transferLegs(88L, 301L, null);
        transferLegs(77L, null, 302L);
        service.saveForTransfer(88L, SavingsTransactionDetailsData.builder().build());
        service.saveForTransfer(77L, SavingsTransactionDetailsData.builder().build());

        final ArgumentCaptor<List<Object[]>> rows = rowsCaptor();
        verify(jdbcTemplate, org.mockito.Mockito.times(2)).batchUpdate(anyString(), rows.capture());
        assertThat(rows.getAllValues().get(0)).singleElement().satisfies(row -> assertThat(row[TYPE]).isEqualTo("Debit"));
        assertThat(rows.getAllValues().get(1)).singleElement().satisfies(row -> assertThat(row[TYPE]).isEqualTo("Credit"));
    }

    @Test
    void theCreditReferenceAlwaysFitsItsColumn() {
        assertThat(SavingsTransactionDetailsService.creditReference(null)).isNull();
        final String guid = "3f2a9c1e-7b44-4d0e-9a51-0c8e2d6b1f77";
        assertThat(SavingsTransactionDetailsService.creditReference(guid)).startsWith(guid).hasSize(41);
        assertThat(SavingsTransactionDetailsService.creditReference("a".repeat(45))).hasSize(50);
        assertThat(SavingsTransactionDetailsService.creditReference("b".repeat(50))).startsWith("b".repeat(45)).hasSize(50);
        assertThat(SavingsTransactionDetailsService.creditReference("c".repeat(46)))
                .isNotEqualTo(SavingsTransactionDetailsService.creditReference("c".repeat(46)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aTransactionOnAnotherSavingsAccountIsNotFound() {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(10L), eq(99L))).thenReturn(List.of());

        assertThatThrownBy(() -> service.retrieve(99L, 10L)).isInstanceOf(SavingsAccountTransactionNotFoundException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void retrieveChecksTheTransactionBelongsToTheAccount() {
        final SavingsTransactionDetailsData details = SavingsTransactionDetailsData.builder().externalReferenceNumber("REF-1").build();
        final ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(sql.capture(), any(RowMapper.class), eq(10L), eq(5L))).thenReturn(List.of(details));

        assertThat(service.retrieve(5L, 10L)).isSameAs(details);
        assertThat(sql.getValue()).contains("LEFT JOIN cu_savings_transaction_details").contains("t.savings_account_id = ?")
                .doesNotContain("created_at");
    }

    private void transferLegs(final Long transferId, final Long debitTransactionId, final Long creditTransactionId) {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(transferId)))
                .thenReturn(List.<Long[]>of(new Long[] { debitTransactionId, creditTransactionId }));
    }

    private List<Object[]> insertedRows() {
        final ArgumentCaptor<List<Object[]>> rows = rowsCaptor();
        verify(jdbcTemplate).batchUpdate(anyString(), rows.capture());
        return rows.getValue();
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static ArgumentCaptor<List<Object[]>> rowsCaptor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(List.class);
    }
}
