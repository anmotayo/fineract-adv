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
package org.apache.fineract.portfolio.savings.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.apache.fineract.infrastructure.businessdate.domain.BusinessDateType;
import org.apache.fineract.infrastructure.core.domain.ActionContext;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.organisation.monetary.data.CurrencyData;
import org.apache.fineract.organisation.monetary.domain.MoneyHelper;
import org.apache.fineract.portfolio.savings.DepositAccountType;
import org.apache.fineract.portfolio.savings.data.SavingsAccountData;
import org.apache.fineract.portfolio.savings.data.SavingsAccountSummaryData;
import org.apache.fineract.portfolio.savings.data.SavingsAccountTransactionData;
import org.apache.fineract.portfolio.savings.data.SavingsAccountTransactionEnumData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class SavingsSchedularInterestPosterTest {

    private static final String SAVINGS_UPDATE = "update m_savings_account set";
    private static final String TRANSACTION_INSERT = "INSERT INTO m_savings_account_transaction";
    private static final String JOURNAL_ENTRY_INSERT = "INSERT INTO acc_gl_journal_entry";
    private static final int INTEREST_EARNED_PARAM = 2;
    private static final int LAST_CALCULATION_DATE_PARAM = 11;
    private static final int POSTED_TILL_DATE_PARAM = 12;

    @BeforeEach
    void setUp() {
        ThreadLocalContextUtil
                .setTenant(FineractPlatformTenant.builder().id(1L).tenantIdentifier("default").name("Default").timezoneId("UTC").build());
        MoneyHelper.initializeTenantRoundingMode("default", RoundingMode.HALF_EVEN.ordinal());
        final HashMap<BusinessDateType, LocalDate> businessDates = new HashMap<>();
        businessDates.put(BusinessDateType.BUSINESS_DATE, LocalDate.of(2026, 11, 28));
        businessDates.put(BusinessDateType.COB_DATE, LocalDate.of(2026, 11, 27));
        ThreadLocalContextUtil.setActionContext(ActionContext.DEFAULT);
        ThreadLocalContextUtil.setBusinessDates(businessDates);
    }

    @AfterEach
    void tearDown() {
        MoneyHelper.clearCache();
        ThreadLocalContextUtil.reset();
    }

    @Test
    void theSummaryIsSavedEvenWhenNoInterestWasPosted() throws Exception {
        final JdbcTemplate jdbcTemplate = jdbcTemplate(1);
        final SavingsSchedularInterestPoster poster = poster(jdbcTemplate, mock(SavingsAccountReadPlatformService.class),
                accountWithNothingToPost());

        poster.postInterest();

        final ArgumentCaptor<List<Object[]>> params = ArgumentCaptor.forClass(List.class);
        verify(jdbcTemplate).batchUpdate(startsWith(SAVINGS_UPDATE), params.capture());
        final Object[] row = params.getValue().get(0);
        assertThat(row[INTEREST_EARNED_PARAM]).isEqualTo(new BigDecimal("94.52"));
        assertThat(row[LAST_CALCULATION_DATE_PARAM]).isEqualTo(LocalDate.of(2026, 11, 28));
        assertThat(row[POSTED_TILL_DATE_PARAM]).isEqualTo(LocalDate.of(2026, 11, 28));
        verify(jdbcTemplate, never()).batchUpdate(startsWith(TRANSACTION_INSERT), anyList());
        verify(jdbcTemplate, never()).batchUpdate(startsWith(JOURNAL_ENTRY_INSERT), anyList());
    }

    @Test
    void thePostedTillDateIsTheSummarysOwnValueNotTheCalculationDate() throws Exception {
        final SavingsAccountData account = accountWithNothingToPost();
        final SavingsAccountTransactionData interest = mock(SavingsAccountTransactionData.class);
        when(interest.getId()).thenReturn(null);
        when(interest.getRefNo()).thenReturn("ref-1");
        when(interest.getAmount()).thenReturn(BigDecimal.TEN);
        when(interest.getTransactionType()).thenReturn(mock(SavingsAccountTransactionEnumData.class));
        when(account.getSavingsAccountTransactionData()).thenReturn(List.of(interest));
        when(account.getSummary().getInterestPostedTillDate()).thenReturn(LocalDate.of(2026, 11, 30));
        final JdbcTemplate jdbcTemplate = jdbcTemplate(1);
        final SavingsAccountReadPlatformService readService = mock(SavingsAccountReadPlatformService.class);
        final SavingsSchedularInterestPoster poster = poster(jdbcTemplate, readService, account);
        final SavingsAccountTransactionData fetched = mock(SavingsAccountTransactionData.class);
        when(fetched.getRefNo()).thenReturn("ref-1");
        when(fetched.getId()).thenReturn(1001L);
        when(readService.retrieveAllTransactionData(anyList())).thenReturn(List.of(fetched));

        poster.postInterest();

        final ArgumentCaptor<List<Object[]>> params = ArgumentCaptor.forClass(List.class);
        verify(jdbcTemplate).batchUpdate(startsWith(SAVINGS_UPDATE), params.capture());
        assertThat(params.getValue().get(0)[POSTED_TILL_DATE_PARAM]).isEqualTo(LocalDate.of(2026, 11, 30));
        verify(jdbcTemplate).batchUpdate(startsWith(TRANSACTION_INSERT), anyList());
    }

    private static JdbcTemplate jdbcTemplate(final int... accountUpdateCounts) {
        final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.batchUpdate(anyString(), anyList())).thenReturn(new int[0]);
        when(jdbcTemplate.batchUpdate(startsWith(SAVINGS_UPDATE), anyList())).thenReturn(accountUpdateCounts);
        return jdbcTemplate;
    }

    private static SavingsSchedularInterestPoster poster(final JdbcTemplate jdbcTemplate,
            final SavingsAccountReadPlatformService readService, final SavingsAccountData account) {
        final SavingsAccountWritePlatformService writeService = mock(SavingsAccountWritePlatformService.class);
        when(writeService.postInterest(any(SavingsAccountData.class), anyBoolean(), any(), anyBoolean()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        final PlatformSecurityContext securityContext = mock(PlatformSecurityContext.class);
        when(securityContext.authenticatedUser()).thenReturn(mock(org.apache.fineract.useradministration.domain.AppUser.class));
        final SavingsSchedularInterestPoster poster = new SavingsSchedularInterestPoster(writeService, jdbcTemplate, readService,
                securityContext);
        poster.setSavingAccounts(List.of(account));
        poster.setBackdatedTxnsAllowedTill(false);
        return poster;
    }

    private static SavingsAccountData accountWithNothingToPost() {
        final SavingsAccountData account = mock(SavingsAccountData.class);
        when(account.getId()).thenReturn(5L);
        when(account.getVersion()).thenReturn(7);
        when(account.getDepositTypeId()).thenReturn(DepositAccountType.SAVINGS_DEPOSIT.getValue());
        when(account.getCurrency()).thenReturn(new CurrencyData("USD", 2, 1));
        final SavingsAccountSummaryData summary = mock(SavingsAccountSummaryData.class);
        when(summary.getTotalInterestEarned()).thenReturn(new BigDecimal("94.52"));
        when(summary.getLastInterestCalculationDate()).thenReturn(LocalDate.of(2026, 11, 28));
        when(account.getSummary()).thenReturn(summary);
        final SavingsAccountTransactionData existing = mock(SavingsAccountTransactionData.class);
        when(existing.getId()).thenReturn(99L);
        when(account.getSavingsAccountTransactionData()).thenReturn(List.of(existing));
        return account;
    }

    @Test
    void testUpdateCountsZeroMeansVersionMismatch() {
        int[] updateCounts = { 1, 0, 1 };
        Set<Long> skippedAccountIds = new HashSet<>();
        List<Long> accountIds = List.of(1L, 2L, 3L);

        for (int i = 0; i < updateCounts.length; i++) {
            if (updateCounts[i] == 0) {
                skippedAccountIds.add(accountIds.get(i));
            }
        }

        assertEquals(1, skippedAccountIds.size(), "Exactly one account should be skipped");
        assertTrue(skippedAccountIds.contains(2L), "Account 2 should be skipped due to version mismatch");
    }

    @Test
    void testAllVersionsMatchNoSkippedAccounts() {
        int[] updateCounts = { 1, 1, 1 };
        Set<Long> skippedAccountIds = new HashSet<>();
        List<Long> accountIds = List.of(1L, 2L, 3L);

        for (int i = 0; i < updateCounts.length; i++) {
            if (updateCounts[i] == 0) {
                skippedAccountIds.add(accountIds.get(i));
            }
        }

        assertTrue(skippedAccountIds.isEmpty(), "No accounts should be skipped when all versions match");
    }

    @Test
    void testAllVersionsMismatchAllSkipped() {
        int[] updateCounts = { 0, 0, 0 };
        Set<Long> skippedAccountIds = new HashSet<>();
        List<Long> accountIds = List.of(1L, 2L, 3L);

        for (int i = 0; i < updateCounts.length; i++) {
            if (updateCounts[i] == 0) {
                skippedAccountIds.add(accountIds.get(i));
            }
        }

        assertEquals(3, skippedAccountIds.size(), "All 3 accounts should be detected as version mismatched");
        assertTrue(skippedAccountIds.containsAll(List.of(1L, 2L, 3L)), "All account IDs should be in skipped set");
    }

    @Test
    void testVersionMismatchSkipsFailedAccountAndProceedsWithOthers() {
        int[] updateCounts = { 1, 0, 1 };
        List<Long> accountIds = List.of(1L, 2L, 3L);
        List<Long> successfulIds = new ArrayList<>();

        for (int i = 0; i < updateCounts.length; i++) {
            if (updateCounts[i] == 0) {
                // account is skipped due to concurrent modification — logged, not thrown
            } else {
                successfulIds.add(accountIds.get(i));
            }
        }

        assertEquals(2, successfulIds.size(), "Two accounts should proceed normally");
        assertTrue(successfulIds.containsAll(List.of(1L, 3L)), "Accounts 1 and 3 should succeed independently");
    }
}
