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

import com.advancly.fineract.portfolio.transactiondetails.data.SavingsTransactionDetailsData;
import com.advancly.fineract.portfolio.transactiondetails.validator.SavingsTransactionDetailsDataValidator;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.apache.fineract.infrastructure.core.api.JsonCommand;
import org.apache.fineract.infrastructure.core.service.DateUtils;
import org.apache.fineract.infrastructure.core.service.database.DatabaseSpecificSQLGenerator;
import org.apache.fineract.portfolio.savings.exception.SavingsAccountTransactionNotFoundException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Saves and reads the details kept with savings transactions in {@code cu_savings_transaction_details}. Writes run in
 * the caller's transaction, so a transaction is never posted without its details.
 */
@Service
@RequiredArgsConstructor
public class SavingsTransactionDetailsService {

    static final String DEBIT = "Debit";
    static final String CREDIT = "Credit";
    static final String SUCCESS = "Success";

    // The credit leg's reference gets a suffix so it differs from the debit leg's; references are cut so both fit.
    static final int CREDIT_REFERENCE_SUFFIX_LENGTH = 5;
    static final int MAX_REFERENCE_LENGTH = 50;

    private static final List<String> COLUMNS = List.of("savings_transaction_id", "ExternalReferenceNumber", "SessionId",
            "SenderAccountName", "SenderAccountNumber", "SenderBankCode", "SenderBankName", "RecipientAccountName",
            "RecipientAccountNumber", "RecipientBankCode", "RecipientBankName", "FeeCharge", "TransactionStatus", "TransactionType",
            "ResponseCode", "ChannelCode", "ResponseMessage", "AggregatorId", "PartnerCode", "SecondaryBeneficiaryAccountName",
            "SecondaryBeneficiaryAccountNumber", "TransferCategory", "ApprovalReference", "DocumentPath", "created_at");

    private final SavingsTransactionDetailsDataValidator validator;
    private final JdbcTemplate jdbcTemplate;
    private final DatabaseSpecificSQLGenerator sqlGenerator;

    /** Reads and checks the request's details; call it before posting anything. Null when the request has none. */
    public SavingsTransactionDetailsData extract(final JsonCommand command) {
        return validator.extract(command);
    }

    public void saveForTransaction(final Long savingsTransactionId, final SavingsTransactionDetailsData details) {
        if (details == null) {
            return;
        }
        if (savingsTransactionId == null) {
            throw new IllegalStateException("Transaction details were sent but the transaction has no id to save them with");
        }
        insert(List.<Object[]>of(row(savingsTransactionId, details)));
    }

    /**
     * Saves a Debit row on the sender's savings leg and a Credit row on the recipient's savings leg of a saved
     * transfer. The legs are read back by the transfer's id: the transaction objects the transfer was built with are
     * not the persisted copies, so their ids are not set. A leg is missing when that side of the transfer is a loan.
     */
    public void saveForTransfer(final Long accountTransferDetailsId, final SavingsTransactionDetailsData details) {
        if (details == null) {
            return;
        }
        final List<Long[]> legs = jdbcTemplate.query(
                "SELECT from_savings_transaction_id, to_savings_transaction_id FROM m_account_transfer_transaction"
                        + " WHERE account_transfer_details_id = ?",
                (rs, rowNum) -> new Long[] { rs.getObject(1, Long.class), rs.getObject(2, Long.class) }, accountTransferDetailsId);
        if (legs.size() != 1 || (legs.get(0)[0] == null && legs.get(0)[1] == null)) {
            throw new IllegalStateException("Transaction details were sent but transfer " + accountTransferDetailsId
                    + " has no savings transaction to save them with");
        }
        final Long debitTransactionId = legs.get(0)[0];
        final Long creditTransactionId = legs.get(0)[1];
        final SavingsTransactionDetailsData transfer = details.toBuilder()
                .feeCharge(details.feeCharge() == null ? BigDecimal.ZERO : details.feeCharge())
                .transactionStatus(details.transactionStatus() == null ? SUCCESS : details.transactionStatus()).build();

        final List<Object[]> rows = new ArrayList<>();
        if (debitTransactionId != null) {
            rows.add(row(debitTransactionId, transfer.toBuilder().transactionType(DEBIT).build()));
        }
        if (creditTransactionId != null) {
            rows.add(row(creditTransactionId, transfer.toBuilder().transactionType(CREDIT)
                    .externalReferenceNumber(creditReference(transfer.externalReferenceNumber())).build()));
        }
        insert(rows);
    }

    /**
     * Returns the details of a transaction on the given savings account; every value is null when it has none.
     *
     * @throws SavingsAccountTransactionNotFoundException
     *             when the transaction does not exist or belongs to another savings account
     */
    public SavingsTransactionDetailsData retrieve(final Long savingsId, final Long savingsTransactionId) {
        final String columns = COLUMNS.stream().skip(1).limit(COLUMNS.size() - 2L).map(c -> "d." + sqlGenerator.escape(c))
                .collect(Collectors.joining(", "));
        final String sql = "SELECT " + columns + " FROM m_savings_account_transaction t"
                + " LEFT JOIN cu_savings_transaction_details d ON d.savings_transaction_id = t.id"
                + " WHERE t.id = ? AND t.savings_account_id = ?";
        return jdbcTemplate.query(sql, (rs, rowNum) -> map(rs), savingsTransactionId, savingsId).stream().findFirst()
                .orElseThrow(() -> new SavingsAccountTransactionNotFoundException(savingsId, savingsTransactionId));
    }

    static String creditReference(final String reference) {
        if (reference == null) {
            return null;
        }
        final int keep = MAX_REFERENCE_LENGTH - CREDIT_REFERENCE_SUFFIX_LENGTH;
        final String base = reference.length() > keep ? reference.substring(0, keep) : reference;
        final String random = UUID.randomUUID().toString().replace("-", "");
        return base + random.substring(random.length() - CREDIT_REFERENCE_SUFFIX_LENGTH);
    }

    private void insert(final List<Object[]> rows) {
        if (rows.isEmpty()) {
            return;
        }
        final String sql = "INSERT INTO cu_savings_transaction_details ("
                + COLUMNS.stream().map(sqlGenerator::escape).collect(Collectors.joining(", ")) + ") VALUES ("
                + COLUMNS.stream().map(c -> "?").collect(Collectors.joining(", ")) + ")";
        jdbcTemplate.batchUpdate(sql, rows);
    }

    private static Object[] row(final Long savingsTransactionId, final SavingsTransactionDetailsData d) {
        return new Object[] { savingsTransactionId, d.externalReferenceNumber(), d.sessionId(), d.senderAccountName(),
                d.senderAccountNumber(), d.senderBankCode(), d.senderBankName(), d.recipientAccountName(), d.recipientAccountNumber(),
                d.recipientBankCode(), d.recipientBankName(), d.feeCharge(), d.transactionStatus(), d.transactionType(), d.responseCode(),
                d.channelCode(), d.responseMessage(), d.aggregatorId(), d.partnerCode(), d.secondaryBeneficiaryAccountName(),
                d.secondaryBeneficiaryAccountNumber(), d.transferCategory(), d.approvalReference(), d.documentPath(),
                DateUtils.getAuditLocalDateTime() };
    }

    private static SavingsTransactionDetailsData map(final ResultSet rs) throws SQLException {
        return new SavingsTransactionDetailsData(rs.getString("ExternalReferenceNumber"), rs.getString("SessionId"),
                rs.getString("SenderAccountName"), rs.getString("SenderAccountNumber"), rs.getString("SenderBankCode"),
                rs.getString("SenderBankName"), rs.getString("RecipientAccountName"), rs.getString("RecipientAccountNumber"),
                rs.getString("RecipientBankCode"), rs.getString("RecipientBankName"), rs.getBigDecimal("FeeCharge"),
                rs.getString("TransactionStatus"), rs.getString("TransactionType"), rs.getString("ResponseCode"),
                rs.getObject("ChannelCode", Integer.class), rs.getString("ResponseMessage"), rs.getObject("AggregatorId", Integer.class),
                rs.getString("PartnerCode"), rs.getString("SecondaryBeneficiaryAccountName"),
                rs.getString("SecondaryBeneficiaryAccountNumber"), rs.getString("TransferCategory"), rs.getString("ApprovalReference"),
                rs.getString("DocumentPath"));
    }
}
