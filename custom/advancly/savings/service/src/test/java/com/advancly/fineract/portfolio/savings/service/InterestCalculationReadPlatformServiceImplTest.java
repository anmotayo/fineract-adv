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
package com.advancly.fineract.portfolio.savings.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.advancly.fineract.portfolio.savings.data.InterestCalculationData;
import com.advancly.fineract.portfolio.savings.data.InterestCalculationTransactionData;
import com.advancly.fineract.portfolio.savings.data.SimulatedRateData;
import com.advancly.fineract.portfolio.savings.domain.DepositAccountDynamicRateHistory;
import com.advancly.fineract.portfolio.savings.domain.DynamicDepositAccount;
import com.advancly.fineract.portfolio.savings.domain.DynamicDepositRateHistoryEventType;
import com.advancly.fineract.portfolio.savings.service.DynamicDepositRatePreviewService.RatePreview;
import com.advancly.fineract.portfolio.savings.testutil.MoneyHelperInitializer;
import com.advancly.fineract.portfolio.savings.testutil.SavingsAccountSummaryTestBuilder;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.apache.fineract.infrastructure.configuration.domain.ConfigurationDomainService;
import org.apache.fineract.infrastructure.core.domain.LocalDateInterval;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.organisation.monetary.domain.MonetaryCurrency;
import org.apache.fineract.organisation.monetary.domain.Money;
import org.apache.fineract.organisation.office.domain.Office;
import org.apache.fineract.portfolio.account.domain.AccountTransferDetails;
import org.apache.fineract.portfolio.account.domain.AccountTransferRepository;
import org.apache.fineract.portfolio.account.domain.AccountTransferTransaction;
import org.apache.fineract.portfolio.savings.DepositAccountType;
import org.apache.fineract.portfolio.savings.SavingsAccountTransactionType;
import org.apache.fineract.portfolio.savings.domain.FixedDepositAccount;
import org.apache.fineract.portfolio.savings.domain.RecurringDepositAccount;
import org.apache.fineract.portfolio.savings.domain.SavingsAccount;
import org.apache.fineract.portfolio.savings.domain.SavingsAccountAssembler;
import org.apache.fineract.portfolio.savings.domain.SavingsAccountRepositoryWrapper;
import org.apache.fineract.portfolio.savings.domain.SavingsAccountStatusType;
import org.apache.fineract.portfolio.savings.domain.SavingsAccountSummary;
import org.apache.fineract.portfolio.savings.domain.SavingsAccountTransaction;
import org.apache.fineract.portfolio.savings.domain.interest.PostingPeriod;
import org.apache.fineract.useradministration.domain.AppUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class InterestCalculationReadPlatformServiceImplTest {

    private static final Long ACCOUNT_ID = 1L;
    private static final MonetaryCurrency CURRENCY = new MonetaryCurrency("USD", 2, null);

    private PlatformSecurityContext context;
    private SavingsAccountRepositoryWrapper savingsAccountRepositoryWrapper;
    private SavingsAccountAssembler savingsAccountAssembler;
    private ConfigurationDomainService configurationDomainService;
    private DynamicDepositRatePreviewService ratePreviewService;
    private AccountTransferRepository accountTransferRepository;
    private InterestCalculationReadPlatformServiceImpl service;

    @BeforeEach
    void setUp() {
        MoneyHelperInitializer.initialize();
        this.context = mock(PlatformSecurityContext.class);
        final AppUser appUser = mock(AppUser.class);
        lenient().when(this.context.authenticatedUser()).thenReturn(appUser);

        this.savingsAccountRepositoryWrapper = mock(SavingsAccountRepositoryWrapper.class);
        this.savingsAccountAssembler = mock(SavingsAccountAssembler.class);
        this.configurationDomainService = mock(ConfigurationDomainService.class);
        this.ratePreviewService = mock(DynamicDepositRatePreviewService.class);
        this.accountTransferRepository = mock(AccountTransferRepository.class);
        this.service = new InterestCalculationReadPlatformServiceImpl(this.context, this.savingsAccountRepositoryWrapper,
                this.savingsAccountAssembler, this.configurationDomainService, this.ratePreviewService, this.accountTransferRepository);
    }

    private SavingsAccount plainSavingsAccount() {
        final SavingsAccount account = mock(SavingsAccount.class);
        commonStubs(account, DepositAccountType.SAVINGS_DEPOSIT);
        return account;
    }

    private SavingsAccountSummary summaryOf(final SavingsAccount account) {
        return account.getSummary();
    }

    /** The summary is a spy so tests can stub getTotalInterestEarned() per calculateInterestUsing run. */
    private void commonStubs(final SavingsAccount account, final DepositAccountType depositAccountType) {
        final SavingsAccountSummary summary = Mockito
                .spy(new SavingsAccountSummaryTestBuilder().withAccountBalance(BigDecimal.valueOf(1000)).build());
        lenient().when(account.getId()).thenReturn(ACCOUNT_ID);
        lenient().when(account.getAccountNumber()).thenReturn("SA0001");
        lenient().when(account.getExternalId()).thenReturn(null);
        lenient().when(account.clientId()).thenReturn(10L);
        lenient().when(account.groupId()).thenReturn(null);
        lenient().when(account.productId()).thenReturn(20L);
        lenient().when(account.getStatus()).thenReturn(SavingsAccountStatusType.ACTIVE);
        lenient().when(account.getCurrency()).thenReturn(CURRENCY);
        lenient().when(account.getSummary()).thenReturn(summary);
        lenient().when(account.depositAccountType()).thenReturn(depositAccountType);
        lenient().when(account.office()).thenReturn(mock(Office.class));
        lenient().when(account.getTransactions()).thenReturn(List.of());
        lenient().when(account.calculateInterestUsing(any(), any(), anyBoolean(), anyBoolean(), any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(List.of());
        lenient().when(this.savingsAccountRepositoryWrapper.findOneWithNotFoundDetection(ACCOUNT_ID)).thenReturn(account);
    }

    private PostingPeriod postingPeriodWithInterest(final LocalDate from, final LocalDate to, final BigDecimal interest,
            final BigDecimal closingBalance) {
        final PostingPeriod period = mock(PostingPeriod.class);
        lenient().when(period.getPeriodInterval()).thenReturn(LocalDateInterval.create(from, to));
        lenient().when(period.interest()).thenReturn(Money.of(CURRENCY, interest));
        lenient().when(period.closingBalance()).thenReturn(Money.of(CURRENCY, closingBalance));
        return period;
    }

    @Test
    void plainSavingsHasNoMaturityFieldsAndReadsInterestEarnedOffTheSummary() {
        final SavingsAccount account = plainSavingsAccount();
        final LocalDate today = org.apache.fineract.infrastructure.core.service.DateUtils.getBusinessLocalDate();
        // A partial period whose interval ends in the future; asAtTodaySummary must still include it.
        final PostingPeriod currentPartialPeriod = postingPeriodWithInterest(today.withDayOfMonth(1), today.plusDays(10),
                new BigDecimal("5.00"), new BigDecimal("1005.00"));
        when(account.calculateInterestUsing(any(), eq(today.minusDays(1)), anyBoolean(), anyBoolean(), any(), any(), anyBoolean(),
                anyBoolean())).thenReturn(List.of(currentPartialPeriod));
        when(summaryOf(account).getTotalInterestEarned()).thenReturn(new BigDecimal("5.00"));

        final InterestCalculationData result = this.service.calculate(ACCOUNT_ID, null, null);

        assertThat(result.maturityDate()).isNull();
        assertThat(result.maturityAmount()).isNull();
        assertThat(result.asAtTodaySummary().totalInterestEarned()).isEqualByComparingTo("5.00");
        assertThat(result.asAtMaturitySummary()).isNull();
        assertThat(result.postingPeriods()).hasSize(1);
        // Only one calculateInterestUsing call for an account with no maturity date.
        verify(account, org.mockito.Mockito.times(1)).calculateInterestUsing(any(), any(), anyBoolean(), anyBoolean(), any(), any(),
                anyBoolean(), anyBoolean());
    }

    @Test
    void fixedDepositRunsTwoCalculationsAndSnapshotsTodayAndMaturitySummariesSeparately() {
        final FixedDepositAccount account = mock(FixedDepositAccount.class);
        commonStubs(account, DepositAccountType.FIXED_DEPOSIT);
        final LocalDate maturityDate = LocalDate.now().plusMonths(6);
        when(account.maturityDate()).thenReturn(maturityDate);
        when(this.savingsAccountRepositoryWrapper.findOneWithNotFoundDetection(ACCOUNT_ID)).thenReturn(account);

        final LocalDate today = org.apache.fineract.infrastructure.core.service.DateUtils.getBusinessLocalDate();
        final PostingPeriod partialToday = postingPeriodWithInterest(today.withDayOfMonth(1), today.plusDays(10), new BigDecimal("2.00"),
                new BigDecimal("1002.00"));
        final PostingPeriod fullPeriodProjectedToMaturity = postingPeriodWithInterest(today.withDayOfMonth(1), maturityDate,
                new BigDecimal("32.00"), new BigDecimal("1000.00"));
        when(account.calculateInterestUsing(any(), eq(today.minusDays(1)), anyBoolean(), anyBoolean(), any(), any(), anyBoolean(),
                anyBoolean())).thenReturn(List.of(partialToday));
        when(account.calculateInterestUsing(any(), eq(maturityDate), anyBoolean(), anyBoolean(), any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(List.of(fullPeriodProjectedToMaturity));
        // Today-bounded run, then maturity-bounded run.
        when(summaryOf(account).getTotalInterestEarned()).thenReturn(new BigDecimal("2.00"), new BigDecimal("32.00"));

        final InterestCalculationData result = this.service.calculate(ACCOUNT_ID, null, null);

        assertThat(result.maturityDate()).isEqualTo(maturityDate);
        assertThat(result.maturityAmount()).isEqualByComparingTo("1032.00");
        assertThat(result.asAtTodaySummary().totalInterestEarned()).isEqualByComparingTo("2.00");
        assertThat(result.asAtMaturitySummary().totalInterestEarned()).isEqualByComparingTo("32.00");
        assertThat(result.asAtTodaySummary().accountBalance()).isEqualByComparingTo("1000");
        assertThat(result.asAtMaturitySummary().accountBalance()).isEqualByComparingTo("1000");
        // Periods come from the maturity-bounded run.
        assertThat(result.postingPeriods()).hasSize(1);
        assertThat(result.postingPeriods().iterator().next().toDate()).isEqualTo(maturityDate);
        verify(account, org.mockito.Mockito.times(2)).calculateInterestUsing(any(), any(), anyBoolean(), anyBoolean(), any(), any(),
                anyBoolean(), anyBoolean());
    }

    @Test
    void recurringDepositMaturityAmountIsClosingBalancePlusProjectedInterest() {
        final RecurringDepositAccount account = mock(RecurringDepositAccount.class);
        commonStubs(account, DepositAccountType.RECURRING_DEPOSIT);
        final LocalDate maturityDate = LocalDate.now().plusMonths(6);
        when(account.maturityDate()).thenReturn(maturityDate);
        when(this.savingsAccountRepositoryWrapper.findOneWithNotFoundDetection(ACCOUNT_ID)).thenReturn(account);
        // The engine's closing balance carries the principal only; the interest is on the summary.
        final PostingPeriod toMaturity = postingPeriodWithInterest(LocalDate.now().withDayOfMonth(1), maturityDate, new BigDecimal("32.00"),
                new BigDecimal("1000.00"));
        when(account.calculateInterestUsing(any(), eq(maturityDate), anyBoolean(), anyBoolean(), any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(List.of(toMaturity));
        when(summaryOf(account).getTotalInterestEarned()).thenReturn(new BigDecimal("32.00"));

        final InterestCalculationData result = this.service.calculate(ACCOUNT_ID, null, null);

        assertThat(result.maturityAmount()).isEqualByComparingTo("1032.00");
    }

    @Test
    void simulatedTopUpAndWithdrawalAreAddedAsTransientTransactionsBeforeCalculating() {
        final SavingsAccount account = plainSavingsAccount();

        this.service.calculate(ACCOUNT_ID, new BigDecimal("100"), new BigDecimal("40"));

        verify(account).addTransaction(org.mockito.ArgumentMatchers.argThat(
                txn -> txn.getTransactionType().isDeposit() && txn.getAmount(CURRENCY).getAmount().compareTo(new BigDecimal("100")) == 0));
        verify(account).addTransaction(org.mockito.ArgumentMatchers.argThat(txn -> txn.getTransactionType().isWithdrawal()
                && txn.getAmount(CURRENCY).getAmount().compareTo(new BigDecimal("40")) == 0));
    }

    @Test
    void transactionsCarryTheAccountTransferIdsOfTheTransferLegTheyBelongTo() {
        final SavingsAccount account = plainSavingsAccount();
        final SavingsAccountTransaction transferLeg = mock(SavingsAccountTransaction.class);
        lenient().when(transferLeg.getId()).thenReturn(77L);
        lenient().when(transferLeg.getTransactionType()).thenReturn(SavingsAccountTransactionType.DEPOSIT);
        lenient().when(transferLeg.getTransactionDate()).thenReturn(LocalDate.of(2026, 1, 5));
        lenient().when(transferLeg.getAmount(CURRENCY))
                .thenReturn(org.apache.fineract.organisation.monetary.domain.Money.of(CURRENCY, new BigDecimal("100")));
        lenient().when(transferLeg.getRunningBalance()).thenReturn(new BigDecimal("100"));
        lenient().when(transferLeg.getCreatedDate()).thenReturn(java.util.Optional.empty());
        final SavingsAccountTransaction plainLeg = mock(SavingsAccountTransaction.class);
        lenient().when(plainLeg.getId()).thenReturn(78L);
        lenient().when(plainLeg.getTransactionType()).thenReturn(SavingsAccountTransactionType.DEPOSIT);
        lenient().when(plainLeg.getTransactionDate()).thenReturn(LocalDate.of(2026, 1, 6));
        lenient().when(plainLeg.getAmount(CURRENCY))
                .thenReturn(org.apache.fineract.organisation.monetary.domain.Money.of(CURRENCY, new BigDecimal("5")));
        lenient().when(plainLeg.getRunningBalance()).thenReturn(new BigDecimal("105"));
        lenient().when(plainLeg.getCreatedDate()).thenReturn(java.util.Optional.empty());
        when(account.getTransactions()).thenReturn(List.of(transferLeg, plainLeg));

        final AccountTransferDetails details = mock(AccountTransferDetails.class);
        when(details.getId()).thenReturn(900L);
        when(details.transferType()).thenReturn(org.apache.fineract.portfolio.account.domain.AccountTransferType.INTEREST_TRANSFER);
        final AccountTransferTransaction transfer = mock(AccountTransferTransaction.class);
        when(transfer.getId()).thenReturn(910L);
        when(transfer.getDescription()).thenReturn("transfer interest to savings");
        when(transfer.accountTransferDetails()).thenReturn(details);
        when(transfer.getToSavingsTransaction()).thenReturn(transferLeg);
        when(this.accountTransferRepository.findBySavingsTransactionIds(List.of(77L, 78L))).thenReturn(List.of(transfer));

        final InterestCalculationData result = this.service.calculate(ACCOUNT_ID, null, null);

        final List<InterestCalculationTransactionData> rows = List.copyOf(result.transactions());
        assertThat(rows.get(0).accountTransferId()).isEqualTo(900L);
        assertThat(rows.get(0).accountTransferTransactionId()).isEqualTo(910L);
        assertThat(rows.get(0).accountTransferType()).isEqualTo(4);
        assertThat(rows.get(0).accountTransferDescription()).isEqualTo("transfer interest to savings");
        assertThat(rows.get(1).accountTransferId()).isNull();
        assertThat(rows.get(1).accountTransferTransactionId()).isNull();
        assertThat(rows.get(1).accountTransferType()).isNull();
        assertThat(rows.get(1).accountTransferDescription()).isNull();
    }

    @Test
    void transferWithNullTransferTypeDoesNotFailTheSimulation() {
        final SavingsAccount account = plainSavingsAccount();
        final SavingsAccountTransaction transferLeg = mock(SavingsAccountTransaction.class);
        lenient().when(transferLeg.getId()).thenReturn(77L);
        lenient().when(transferLeg.getTransactionType()).thenReturn(SavingsAccountTransactionType.DEPOSIT);
        lenient().when(transferLeg.getTransactionDate()).thenReturn(LocalDate.of(2026, 1, 5));
        lenient().when(transferLeg.getAmount(CURRENCY))
                .thenReturn(org.apache.fineract.organisation.monetary.domain.Money.of(CURRENCY, new BigDecimal("100")));
        lenient().when(transferLeg.getRunningBalance()).thenReturn(new BigDecimal("100"));
        lenient().when(transferLeg.getCreatedDate()).thenReturn(java.util.Optional.empty());
        when(account.getTransactions()).thenReturn(List.of(transferLeg));

        final AccountTransferDetails details = mock(AccountTransferDetails.class);
        when(details.getId()).thenReturn(900L);
        // Same failure as a NULL transfer_type row: AccountTransferType.fromInt(null) unboxes.
        when(details.transferType()).thenThrow(new NullPointerException("statusValue is null"));
        final AccountTransferTransaction transfer = mock(AccountTransferTransaction.class);
        when(transfer.getId()).thenReturn(910L);
        when(transfer.getDescription()).thenReturn("legacy transfer");
        when(transfer.accountTransferDetails()).thenReturn(details);
        when(transfer.getToSavingsTransaction()).thenReturn(transferLeg);
        when(this.accountTransferRepository.findBySavingsTransactionIds(List.of(77L))).thenReturn(List.of(transfer));

        final InterestCalculationData result = this.service.calculate(ACCOUNT_ID, null, null);

        final InterestCalculationTransactionData row = List.copyOf(result.transactions()).get(0);
        assertThat(row.accountTransferId()).isEqualTo(900L);
        assertThat(row.accountTransferTransactionId()).isEqualTo(910L);
        assertThat(row.accountTransferType()).isNull();
        assertThat(row.accountTransferDescription()).isEqualTo("legacy transfer");
    }

    @Test
    void noSimulatedTransactionIsAddedWhenNeitherAmountIsSupplied() {
        final SavingsAccount account = plainSavingsAccount();

        this.service.calculate(ACCOUNT_ID, null, null);

        verify(account, never()).addTransaction(any(SavingsAccountTransaction.class));
    }

    @Test
    void totalPenaltyChargeIsReadFromSummaryAndIncludesInterestCharges() {
        final DynamicDepositAccount account = mock(DynamicDepositAccount.class);
        commonStubs(account, DepositAccountType.DYNAMIC_DEPOSIT);
        when(this.savingsAccountRepositoryWrapper.findOneWithNotFoundDetection(ACCOUNT_ID)).thenReturn(account);
        final SavingsAccountSummary summary = account.getSummary();
        Mockito.doReturn(new BigDecimal("34")).when(summary).getTotalPenaltyCharge();

        final InterestCalculationData result = this.service.calculate(ACCOUNT_ID, null, null);

        assertThat(result.asAtTodaySummary().totalPenaltyCharge()).isEqualByComparingTo("34");
        assertThat(result.asAtTodaySummary().accountBalance()).isEqualByComparingTo("1000");
        assertThat(result.asAtTodaySummary().totalWithholdTax()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    private DynamicDepositAccount dynamicDepositAccount() {
        final DynamicDepositAccount account = mock(DynamicDepositAccount.class);
        commonStubs(account, DepositAccountType.DYNAMIC_DEPOSIT);
        when(this.savingsAccountRepositoryWrapper.findOneWithNotFoundDetection(ACCOUNT_ID)).thenReturn(account);
        return account;
    }

    private RatePreview ratePreview(final boolean rateChanged) {
        return new RatePreview(mock(DepositAccountDynamicRateHistory.class), new SimulatedRateData(new BigDecimal("8"), new BigDecimal("8"),
                "INTEREST_RATE_CHART", 1L, 2L, LocalDate.now(), new BigDecimal("11000"), new BigDecimal("5"), rateChanged));
    }

    @Test
    void dynamicDepositSimulationInjectsThePreviewRowBeforeCalculatingAndReturnsTheSimulatedRate() {
        final DynamicDepositAccount account = dynamicDepositAccount();
        final RatePreview preview = ratePreview(true);
        when(this.ratePreviewService.preview(eq(account), any(SavingsAccountTransaction.class),
                eq(DynamicDepositRateHistoryEventType.DEPOSIT))).thenReturn(preview);

        final InterestCalculationData result = this.service.calculate(ACCOUNT_ID, new BigDecimal("3000"), null);

        final org.mockito.InOrder inOrder = Mockito.inOrder(account);
        inOrder.verify(account).setSimulatedRateHistory(List.of(preview.row()));
        inOrder.verify(account, org.mockito.Mockito.atLeastOnce()).calculateInterestUsing(any(), any(), anyBoolean(), anyBoolean(), any(),
                any(), anyBoolean(), anyBoolean());
        assertThat(result.simulatedRate()).isSameAs(preview.data());
        assertThat(result.simulatedRate().rateChanged()).isTrue();
    }

    @Test
    void dynamicDepositMaturityAmountIsTheGrossAmountInvestedPlusInterestNotTheLastClosingBalance() {
        final DynamicDepositAccount account = dynamicDepositAccount();
        final LocalDate maturityDate = LocalDate.now().plusMonths(6);
        when(account.maturityDate()).thenReturn(maturityDate);
        // The engine's closing balance carries the principal only; the interest is on the summary.
        final PostingPeriod toMaturity = postingPeriodWithInterest(LocalDate.now().withDayOfMonth(1), maturityDate, new BigDecimal("32.00"),
                new BigDecimal("1000.00"));
        when(account.calculateInterestUsing(any(), eq(maturityDate), anyBoolean(), anyBoolean(), any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(List.of(toMaturity));
        when(account.grossMaturityAmountAfterProjection()).thenReturn(new BigDecimal("1032.00"));

        final InterestCalculationData result = this.service.calculate(ACCOUNT_ID, null, null);

        assertThat(result.maturityAmount()).isEqualByComparingTo("1032.00");
    }

    @Test
    void netWithdrawalPreviewsAWithdrawalEvent() {
        final DynamicDepositAccount account = dynamicDepositAccount();
        when(this.ratePreviewService.preview(eq(account), any(SavingsAccountTransaction.class),
                eq(DynamicDepositRateHistoryEventType.WITHDRAWAL))).thenReturn(ratePreview(true));

        final InterestCalculationData result = this.service.calculate(ACCOUNT_ID, new BigDecimal("100"), new BigDecimal("400"));

        assertThat(result.simulatedRate()).isNotNull();
    }

    @Test
    void netZeroSimulationSkipsTheRatePreview() {
        dynamicDepositAccount();

        final InterestCalculationData result = this.service.calculate(ACCOUNT_ID, new BigDecimal("250"), new BigDecimal("250"));

        verify(this.ratePreviewService, never()).preview(any(), any(), any());
        assertThat(result.simulatedRate()).isNull();
    }

    @Test
    void noRatePreviewWithoutASimulationOrForNonDynamicAccounts() {
        dynamicDepositAccount();
        assertThat(this.service.calculate(ACCOUNT_ID, null, null).simulatedRate()).isNull();

        plainSavingsAccount();
        assertThat(this.service.calculate(ACCOUNT_ID, new BigDecimal("50"), null).simulatedRate()).isNull();

        verify(this.ratePreviewService, never()).preview(any(), any(), any());
    }

    @Test
    void neverSavesTheAccountBackToTheRepository() {
        final SavingsAccount account = plainSavingsAccount();

        this.service.calculate(ACCOUNT_ID, new BigDecimal("50"), null);

        org.mockito.Mockito.verifyNoMoreInteractions(org.mockito.Mockito.ignoreStubs(this.savingsAccountRepositoryWrapper));
    }
}
