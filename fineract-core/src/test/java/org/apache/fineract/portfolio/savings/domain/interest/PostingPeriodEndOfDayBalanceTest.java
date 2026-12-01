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
package org.apache.fineract.portfolio.savings.domain.interest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Stream;
import org.apache.fineract.infrastructure.businessdate.domain.BusinessDateType;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.domain.LocalDateInterval;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.organisation.monetary.data.CurrencyData;
import org.apache.fineract.organisation.monetary.domain.MonetaryCurrency;
import org.apache.fineract.organisation.monetary.domain.Money;
import org.apache.fineract.organisation.monetary.domain.MoneyHelper;
import org.apache.fineract.portfolio.savings.SavingsAccountTransactionType;
import org.apache.fineract.portfolio.savings.SavingsCompoundingInterestPeriodType;
import org.apache.fineract.portfolio.savings.SavingsInterestCalculationType;
import org.apache.fineract.portfolio.savings.data.SavingsAccountTransactionData;
import org.apache.fineract.portfolio.savings.data.SavingsAccountTransactionEnumData;
import org.apache.fineract.portfolio.savings.service.SavingsEnumerations;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * End of day balance behaviour of the interest engine for every compounding type, on both the entity path
 * ({@link PostingPeriod#createFrom}) and the scheduled job path ({@link PostingPeriod#createFromDTO}).
 *
 * The central scenario: a customer deposits 5,000, posted interest is spent, so the interest-free balance series goes
 * below zero while the real ledger balance is still positive.
 */
class PostingPeriodEndOfDayBalanceTest {

    private static final String TEST_TENANT = "default";
    private static final MonetaryCurrency CURRENCY = new MonetaryCurrency("USD", 2, null);
    private static final CurrencyData CURRENCY_DATA = new CurrencyData("USD", 2, null);
    private static final BigDecimal NOMINAL_RATE = new BigDecimal("0.10");
    private static final BigDecimal OVERDRAFT_RATE = new BigDecimal("0.20");
    private static final long DAYS_IN_YEAR = 365;
    private static final BigDecimal TOLERANCE = new BigDecimal("0.011");

    enum Path {
        ENTITY, DTO
    }

    private record Tx(long id, LocalDate date, String amount, String ledgerBalance, boolean deposit) {
    }

    @BeforeEach
    void setUp() {
        ThreadLocalContextUtil
                .setTenant(FineractPlatformTenant.builder().id(1L).tenantIdentifier(TEST_TENANT).name("Default").timezoneId("UTC").build());
        MoneyHelper.initializeTenantRoundingMode(TEST_TENANT, RoundingMode.DOWN.ordinal());
        final HashMap<BusinessDateType, LocalDate> businessDates = new HashMap<>();
        businessDates.put(BusinessDateType.BUSINESS_DATE, LocalDate.of(2027, 1, 1));
        businessDates.put(BusinessDateType.COB_DATE, LocalDate.of(2026, 12, 31));
        ThreadLocalContextUtil.setBusinessDates(businessDates);
    }

    @AfterEach
    void tearDown() {
        ThreadLocalContextUtil.reset();
        MoneyHelper.clearCacheForTenant(TEST_TENANT);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // balanceAfterDebitWithoutCompounding
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    void balanceAfterDebitFloorsAtZeroWhileLedgerIsPositive() {
        assertThat(debit("5000", "5400", "300")).isEqualByComparingTo("0");
        assertThat(debit("5000", "500", "5200")).isEqualByComparingTo("4500");
        assertThat(debit("0", "100", "200")).isEqualByComparingTo("0");
    }

    @Test
    void balanceAfterDebitFollowsRealOverdraftDepth() {
        // really overdrawn, nothing else involved
        assertThat(debit("100", "300", "-200")).isEqualByComparingTo("-200");
        // credit interest of 50 covered part of the withdrawal: depth is the ledger, not the interest-free -200
        assertThat(debit("100", "300", "-150")).isEqualByComparingTo("-150");
        // overdraft interest was charged earlier (ledger -210): do not charge interest on interest
        assertThat(debit("100", "300", "-210")).isEqualByComparingTo("-200");
    }

    private BigDecimal debit(final String opening, final String amount, final String ledger) {
        return EndOfDayBalance.balanceAfterDebitWithoutCompounding(Money.of(CURRENCY, new BigDecimal(opening)),
                Money.of(CURRENCY, new BigDecimal(amount)), new BigDecimal(ledger)).getAmount();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // NO_COMPOUNDING_SIMPLE_INTEREST
    // ---------------------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(Path.class)
    void noCompounding_spentInterestDoesNotCreateNegativeBalance(final Path path) {
        final SavingsCompoundingInterestPeriodType type = SavingsCompoundingInterestPeriodType.NO_COMPOUNDING_SIMPLE_INTEREST;
        for (final boolean allowOverdraft : new boolean[] { false, true }) {
            final List<LocalDateInterval> intervals = intervalsFor(type);
            final BigDecimal firstPeriodInterest = firstPeriodInterest(path, type, intervals, allowOverdraft);
            final BigDecimal half = firstPeriodInterest.divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
            final BigDecimal withdrawal = new BigDecimal("5000").add(half);
            final BigDecimal ledgerAfterWithdrawal = new BigDecimal("5000").add(firstPeriodInterest).subtract(withdrawal);
            final LocalDate secondStart = intervals.get(1).startDate();

            final List<Tx> afterWithdrawal = List.of(deposit(1, intervals.get(0).startDate(), "5000", "5000"),
                    withdrawal(2, secondStart, withdrawal.toPlainString(), ledgerAfterWithdrawal.toPlainString()));
            final List<PostingPeriod> periods = calculate(path, type, intervals, afterWithdrawal, allowOverdraft);

            // principal is spent, base is 0 (it used to be -half) and never a negative interest
            assertThat(periods.get(1).closingBalance().getAmount()).isEqualByComparingTo("0");
            assertThat(periods.get(1).getInterestEarned().getAmount()).as("allowOverdraft=%s", allowOverdraft).isEqualByComparingTo("0");

            // a later deposit earns interest on the deposit alone (used to be reduced by the negative base)
            final LocalDate depositDate = secondStart.plusDays(10);
            final List<Tx> withDeposit = new ArrayList<>(afterWithdrawal);
            withDeposit.add(deposit(3, depositDate, "1000", ledgerAfterWithdrawal.add(new BigDecimal("1000")).toPlainString()));
            final List<PostingPeriod> withDepositPeriods = calculate(path, type, intervals, withDeposit, allowOverdraft);

            assertThat(withDepositPeriods.get(1).closingBalance().getAmount()).isEqualByComparingTo("1000");
            final long days = ChronoUnit.DAYS.between(depositDate, intervals.get(1).endDate()) + 1;
            final BigDecimal expected = new BigDecimal("1000").multiply(NOMINAL_RATE).multiply(BigDecimal.valueOf(days))
                    .divide(BigDecimal.valueOf(DAYS_IN_YEAR), 2, RoundingMode.DOWN);
            assertThat(withDepositPeriods.get(1).getInterestEarned().getAmount()).as("allowOverdraft=%s", allowOverdraft)
                    .isCloseTo(expected, within(TOLERANCE));
        }
    }

    @ParameterizedTest
    @EnumSource(Path.class)
    void noCompounding_realOverdraftIsStillCharged(final Path path) {
        final SavingsCompoundingInterestPeriodType type = SavingsCompoundingInterestPeriodType.NO_COMPOUNDING_SIMPLE_INTEREST;
        final List<LocalDateInterval> intervals = List.of(LocalDateInterval.create(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 31)),
                LocalDateInterval.create(LocalDate.of(2025, 2, 1), LocalDate.of(2025, 2, 28)));
        final LocalDate withdrawalDate = LocalDate.of(2025, 1, 11);

        final List<Tx> txs = List.of(deposit(1, LocalDate.of(2025, 1, 1), "100", "100"), withdrawal(2, withdrawalDate, "300", "-200"));
        final List<PostingPeriod> periods = calculate(path, type, intervals.subList(0, 1), txs, true);

        assertThat(periods.get(0).closingBalance().getAmount()).isEqualByComparingTo("-200");
        // interest of the whole period is netted: 10 positive days on 100 minus 21 overdrawn days on 200
        final BigDecimal expected = netInterest("100", ChronoUnit.DAYS.between(intervals.get(0).startDate(), withdrawalDate), "200",
                ChronoUnit.DAYS.between(withdrawalDate, intervals.get(0).endDate()) + 1);
        assertThat(periods.get(0).getInterestEarned().getAmount()).isCloseTo(expected, within(TOLERANCE));
    }

    @ParameterizedTest
    @EnumSource(Path.class)
    void noCompounding_creditInterestCoveringPartOfWithdrawalReducesOverdraftDepth(final Path path) {
        final SavingsCompoundingInterestPeriodType type = SavingsCompoundingInterestPeriodType.NO_COMPOUNDING_SIMPLE_INTEREST;
        final LocalDateInterval january = LocalDateInterval.create(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 31));
        final LocalDate withdrawalDate = LocalDate.of(2025, 1, 11);

        // deposit 100, 50 of interest posted earlier (ledger 150), withdraw 300 => really overdrawn by 150
        final List<Tx> txs = List.of(deposit(1, january.startDate(), "100", "100"), withdrawal(2, withdrawalDate, "300", "-150"));
        final List<PostingPeriod> periods = calculate(path, type, List.of(january), txs, true);

        assertThat(periods.get(0).closingBalance().getAmount()).isEqualByComparingTo("-150");
        // 10 positive days on 100 minus 21 overdrawn days on 150 (it would be 200 without the credit interest)
        final BigDecimal expected = netInterest("100", ChronoUnit.DAYS.between(january.startDate(), withdrawalDate), "150",
                ChronoUnit.DAYS.between(withdrawalDate, january.endDate()) + 1);
        assertThat(periods.get(0).getInterestEarned().getAmount()).isCloseTo(expected, within(TOLERANCE));
    }

    @ParameterizedTest
    @EnumSource(Path.class)
    void noCompounding_forcedChargeOnAccountWithoutOverdraftKeepsRealLedgerNegative(final Path path) {
        final SavingsCompoundingInterestPeriodType type = SavingsCompoundingInterestPeriodType.NO_COMPOUNDING_SIMPLE_INTEREST;
        final LocalDateInterval january = LocalDateInterval.create(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 31));

        // forced fee of 150 takes the ledger to -50, a later deposit of 1000 must give 950 (not 1000)
        final List<Tx> txs = List.of(deposit(1, january.startDate(), "100", "100"), withdrawal(2, LocalDate.of(2025, 1, 5), "150", "-50"),
                deposit(3, LocalDate.of(2025, 1, 10), "1000", "950"));
        final List<PostingPeriod> periods = calculate(path, type, List.of(january), txs, false);

        assertThat(periods.get(0).closingBalance().getAmount()).isEqualByComparingTo("950");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // compounding types keep their behaviour (interest is added back through interestToCompound)
    // ---------------------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @MethodSource("compoundingTypes")
    void compoundingTypes_keepExistingBalanceBehaviour(final Path path, final SavingsCompoundingInterestPeriodType type) {
        for (final boolean allowOverdraft : new boolean[] { false, true }) {
            final List<LocalDateInterval> intervals = intervalsFor(type);
            final BigDecimal firstPeriodInterest = firstPeriodInterest(path, type, intervals, allowOverdraft);
            assertThat(firstPeriodInterest).as("%s first period interest", type).isGreaterThan(BigDecimal.ZERO);

            final BigDecimal half = firstPeriodInterest.divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
            final BigDecimal withdrawal = new BigDecimal("5000").add(half);
            final BigDecimal ledgerAfterWithdrawal = new BigDecimal("5000").add(firstPeriodInterest).subtract(withdrawal);
            final LocalDate secondStart = intervals.get(1).startDate();

            final List<Tx> txs = List.of(deposit(1, intervals.get(0).startDate(), "5000", "5000"),
                    withdrawal(2, secondStart, withdrawal.toPlainString(), ledgerAfterWithdrawal.toPlainString()));
            final List<PostingPeriod> periods = calculate(path, type, intervals, txs, allowOverdraft);

            // base without interest is negative exactly as before (not clamped) ...
            assertThat(periods.get(1).closingBalance().getAmount()).as("%s allowOverdraft=%s", type, allowOverdraft)
                    .isEqualByComparingTo(new BigDecimal("5000").subtract(withdrawal));
            // ... and the compounded interest brings the effective balance back above zero: interest, not overdraft
            // charge
            assertThat(periods.get(1).getInterestEarned().getAmount()).as("%s allowOverdraft=%s", type, allowOverdraft)
                    .isGreaterThan(BigDecimal.ZERO);

            // a later deposit adds on top of the unclamped base
            final List<Tx> withDeposit = new ArrayList<>(txs);
            withDeposit
                    .add(deposit(3, secondStart.plusDays(10), "1000", ledgerAfterWithdrawal.add(new BigDecimal("1000")).toPlainString()));
            final List<PostingPeriod> withDepositPeriods = calculate(path, type, intervals, withDeposit, allowOverdraft);
            assertThat(withDepositPeriods.get(1).closingBalance().getAmount()).isEqualByComparingTo(new BigDecimal("1000").subtract(half));
        }
    }

    static Stream<org.junit.jupiter.params.provider.Arguments> compoundingTypes() {
        final List<SavingsCompoundingInterestPeriodType> types = List.of(SavingsCompoundingInterestPeriodType.DAILY,
                SavingsCompoundingInterestPeriodType.MONTHLY, SavingsCompoundingInterestPeriodType.QUATERLY,
                SavingsCompoundingInterestPeriodType.BI_ANNUAL, SavingsCompoundingInterestPeriodType.ANNUAL);
        return types.stream()
                .flatMap(type -> Stream.of(Path.values()).map(path -> org.junit.jupiter.params.provider.Arguments.of(path, type)));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------------------------------------------------

    /** Two consecutive posting periods whose length equals (or, for daily, exceeds) the compounding period. */
    private List<LocalDateInterval> intervalsFor(final SavingsCompoundingInterestPeriodType type) {
        return switch (type) {
            case QUATERLY -> List.of(LocalDateInterval.create(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 3, 31)),
                    LocalDateInterval.create(LocalDate.of(2025, 4, 1), LocalDate.of(2025, 6, 30)));
            case BI_ANNUAL -> List.of(LocalDateInterval.create(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 6, 30)),
                    LocalDateInterval.create(LocalDate.of(2025, 7, 1), LocalDate.of(2025, 12, 31)));
            case ANNUAL -> List.of(LocalDateInterval.create(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31)),
                    LocalDateInterval.create(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)));
            default -> List.of(LocalDateInterval.create(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 31)),
                    LocalDateInterval.create(LocalDate.of(2025, 2, 1), LocalDate.of(2025, 2, 28)));
        };
    }

    private BigDecimal firstPeriodInterest(final Path path, final SavingsCompoundingInterestPeriodType type,
            final List<LocalDateInterval> intervals, final boolean allowOverdraft) {
        final List<Tx> onlyDeposit = List.of(deposit(1, intervals.get(0).startDate(), "5000", "5000"));
        return calculate(path, type, intervals.subList(0, 1), onlyDeposit, allowOverdraft).get(0).getInterestEarned().getAmount();
    }

    /** Net interest of a period: credit interest on positive days minus overdraft interest on overdrawn days. */
    private BigDecimal netInterest(final String positiveBalance, final long positiveDays, final String overdrawnBy,
            final long overdrawnDays) {
        final BigDecimal credit = new BigDecimal(positiveBalance).multiply(NOMINAL_RATE).multiply(BigDecimal.valueOf(positiveDays));
        final BigDecimal debit = new BigDecimal(overdrawnBy).multiply(OVERDRAFT_RATE).multiply(BigDecimal.valueOf(overdrawnDays));
        return credit.subtract(debit).divide(BigDecimal.valueOf(DAYS_IN_YEAR), 2, RoundingMode.DOWN);
    }

    private Tx deposit(final long id, final LocalDate date, final String amount, final String ledger) {
        return new Tx(id, date, amount, ledger, true);
    }

    private Tx withdrawal(final long id, final LocalDate date, final String amount, final String ledger) {
        return new Tx(id, date, amount, ledger, false);
    }

    /**
     * Builds the posting periods for the given transactions the way the interest posting does, then runs the
     * calculation.
     */
    private List<PostingPeriod> calculate(final Path path, final SavingsCompoundingInterestPeriodType type,
            final List<LocalDateInterval> intervals, final List<Tx> txs, final boolean allowOverdraft) {
        final LocalDate end = intervals.get(intervals.size() - 1).endDate();
        final List<Tx> ordered = txs.stream().sorted(Comparator.comparing(Tx::date).thenComparing(Tx::id)).toList();
        final BigDecimal overdraftRate = allowOverdraft ? OVERDRAFT_RATE : BigDecimal.ZERO;

        final List<PostingPeriod> periods = new ArrayList<>();
        Money periodStartingBalance = Money.zero(CURRENCY);
        for (final LocalDateInterval interval : intervals) {
            final PostingPeriod period = switch (path) {
                case ENTITY -> PostingPeriod.createFrom(interval, periodStartingBalance, entityTransactions(ordered, end, allowOverdraft),
                        CURRENCY, type, SavingsInterestCalculationType.DAILY_BALANCE, NOMINAL_RATE, DAYS_IN_YEAR, end, List.of(), false,
                        Money.zero(CURRENCY), true, overdraftRate, Money.zero(CURRENCY), false, 1);
                case DTO -> PostingPeriod.createFromDTO(interval, periodStartingBalance, dtoTransactions(ordered, end), CURRENCY, type,
                        SavingsInterestCalculationType.DAILY_BALANCE, NOMINAL_RATE, DAYS_IN_YEAR, end, List.of(), false,
                        Money.zero(CURRENCY), true, overdraftRate, Money.zero(CURRENCY), false, 1, allowOverdraft);
            };
            periods.add(period);
            periodStartingBalance = period.closingBalance();
        }
        new CompoundInterestHelper().calculateInterestForAllPostingPeriods(CURRENCY, periods, null, false);
        return periods;
    }

    private LocalDate balanceEnd(final List<Tx> ordered, final int index, final LocalDate end) {
        return index + 1 < ordered.size() ? ordered.get(index + 1).date().minusDays(1) : end;
    }

    private List<SavingsAccountTransactionDetailsForPostingPeriod> entityTransactions(final List<Tx> ordered, final LocalDate end,
            final boolean allowOverdraft) {
        final List<SavingsAccountTransactionDetailsForPostingPeriod> result = new ArrayList<>();
        for (int i = 0; i < ordered.size(); i++) {
            final Tx tx = ordered.get(i);
            final LocalDate balanceEnd = balanceEnd(ordered, i, end);
            final int days = (int) ChronoUnit.DAYS.between(tx.date(), balanceEnd) + 1;
            result.add(new SavingsAccountTransactionDetailsForPostingPeriod(tx.id(), tx.date(), balanceEnd,
                    new BigDecimal(tx.ledgerBalance()), new BigDecimal(tx.amount()), CURRENCY, days, tx.deposit(), !tx.deposit(),
                    allowOverdraft, false, false, false, false));
        }
        return result;
    }

    private List<SavingsAccountTransactionData> dtoTransactions(final List<Tx> ordered, final LocalDate end) {
        final List<SavingsAccountTransactionData> result = new ArrayList<>();
        for (int i = 0; i < ordered.size(); i++) {
            final Tx tx = ordered.get(i);
            final LocalDate balanceEnd = balanceEnd(ordered, i, end);
            final int days = (int) ChronoUnit.DAYS.between(tx.date(), balanceEnd) + 1;
            final SavingsAccountTransactionEnumData type = SavingsEnumerations
                    .transactionType(tx.deposit() ? SavingsAccountTransactionType.DEPOSIT : SavingsAccountTransactionType.WITHDRAWAL);
            final SavingsAccountTransactionData data = SavingsAccountTransactionData.create(tx.id(), type, null, 1L, "000000001", tx.date(),
                    CURRENCY_DATA, new BigDecimal(tx.amount()), null, new BigDecimal(tx.ledgerBalance()), false, tx.date(), false, null,
                    balanceEnd, OffsetDateTime.now());
            data.setBalanceNumberOfDays(days);
            result.add(data);
        }
        return result;
    }
}
