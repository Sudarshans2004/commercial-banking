package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;
import com.commercialbanking.account.domain.CompanyAccountLinkStatus;

import com.commercialbanking.account.infrastructure.persistence.CompanyAccountLinkRepository;

import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.CompanyNotFoundException;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bank.domain.Company;

import com.commercialbanking.bank.infrastructure.persistence.CompanyRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.InOrder;

import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Tests company account link listing orchestration.
 *
 * Verifies authorization, company scope, pagination,
 * cursor handling and immutable application results.
 *
 * Database query execution is verified separately
 * through PostgreSQL integration tests.
 */
class CompanyAccountLinkListServiceTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private BankScopePolicy bankScopePolicy;

    private CompanyRepository companyRepository;

    private CompanyAccountLinkRepository linkRepository;

    private CompanyAccountLinkListService service;

    @BeforeEach
    void setUp() {

        bankScopePolicy =
                mock(BankScopePolicy.class);

        companyRepository =
                mock(CompanyRepository.class);

        linkRepository =
                mock(CompanyAccountLinkRepository.class);

        service = new CompanyAccountLinkListService(

                bankScopePolicy,

                companyRepository,

                linkRepository
        );

        when(bankScopePolicy.resolveBankId())
                .thenReturn(BANK_ID);

        when(companyRepository.findByIdAndBankId(

                COMPANY_ID,

                BANK_ID

        )).thenReturn(Optional.of(mock(Company.class)));
    }

    /**
     * An authorized company without linked accounts
     * must receive an empty page, not a 404.
     */
    @Test
    void shouldReturnEmptyPageForExistingCompany() {

        when(linkRepository.findCompanyLinkWindow(

                BANK_ID, COMPANY_ID, null, null, 25

        )).thenReturn(List.of());

        CompanyAccountLinkPage result =
                service.list(query(25, null));

        assertTrue(result.items().isEmpty());

        assertNull(result.nextCursor());

        assertEquals(25, result.pageSize());
    }

    /**
     * All results fit within one page.
     * No continuation cursor is required.
     */
    @Test
    void shouldReturnFinalPageWithoutCursor() {

        var first = item();

        var second = item();

        when(linkRepository.findCompanyLinkWindow(

                BANK_ID, COMPANY_ID, null, null, 2

        )).thenReturn(List.of(first, second));

        var result = service.list(query(2, null));

        assertEquals(
                List.of(first, second),
                result.items()
        );

        assertNull(result.nextCursor());
    }

    /**
     * The extra look-ahead row must not be returned.
     *
     * The next cursor must reference the last row
     * actually included in the response.
     */
    @Test
    void shouldTrimLookAheadRecordAndGenerateCursor() {

        var first = item();

        var second = item();

        var extra = item();

        when(linkRepository.findCompanyLinkWindow(

                BANK_ID, COMPANY_ID, null, null, 2

        )).thenReturn(List.of(first, second, extra));

        var result = service.list(query(2, null));

        assertEquals(
                List.of(first, second),
                result.items()
        );

        assertNotNull(result.nextCursor());

        UUID position = CompanyAccountLinkCursor.decode(

                BANK_ID,

                query(2, result.nextCursor())
        );

        assertEquals(second.id(), position);

        assertNotEquals(extra.id(), position);
    }

    @Test
    void shouldPassDecodedContinuationToRepository() {

        UUID lastLinkId = UUID.randomUUID();

        String cursor = CompanyAccountLinkCursor.encode(

                BANK_ID,

                query(25, null),

                lastLinkId
        );

        when(linkRepository.findCompanyLinkWindow(

                BANK_ID,

                COMPANY_ID,

                null,

                lastLinkId,

                25

        )).thenReturn(List.of());

        service.list(query(25, cursor));

        verify(linkRepository).findCompanyLinkWindow(

                BANK_ID,

                COMPANY_ID,

                null,

                lastLinkId,

                25
        );
    }

    @Test
    void shouldApplyRequestedLinkStatusFilter() {

        var query = new CompanyAccountLinkQuery(

                COMPANY_ID,

                CompanyAccountLinkStatus.ENDED,

                25,

                null
        );

        when(linkRepository.findCompanyLinkWindow(

                BANK_ID,

                COMPANY_ID,

                CompanyAccountLinkStatus.ENDED,

                null,

                25

        )).thenReturn(List.of());

        service.list(query);

        verify(linkRepository).findCompanyLinkWindow(

                BANK_ID,

                COMPANY_ID,

                CompanyAccountLinkStatus.ENDED,

                null,

                25
        );
    }

    /**
     * Authorization failure must stop all company
     * and account link persistence access.
     */
    @Test
    void shouldRejectUnauthorizedAdministrator() {

        when(bankScopePolicy.resolveBankId())

                .thenThrow(
                        new UnauthorizedBankAdminException(
                                "Bank Admin authority required"
                        )
                );

        assertThrows(

                UnauthorizedBankAdminException.class,

                () -> service.list(query(25, null))
        );

        verifyNoInteractions(

                companyRepository,

                linkRepository
        );
    }

    /**
     * Foreign and unknown companies are concealed
     * by the same scoped lookup.
     */
    @Test
    void shouldRejectUnknownOrForeignCompany() {

        when(companyRepository.findByIdAndBankId(

                COMPANY_ID,

                BANK_ID

        )).thenReturn(Optional.empty());

        assertThrows(

                CompanyNotFoundException.class,

                () -> service.list(query(25, null))
        );

        verifyNoInteractions(linkRepository);
    }

    /**
     * A cursor generated under another bank's scope
     * must not reach the account link query.
     */
    @Test
    void shouldRejectCursorFromDifferentBank() {

        String cursor = CompanyAccountLinkCursor.encode(

                UUID.randomUUID(),

                query(25, null),

                UUID.randomUUID()
        );

        assertThrows(

                InvalidCompanyAccountLinkQueryException.class,

                () -> service.list(query(25, cursor))
        );

        verifyNoInteractions(linkRepository);
    }

    /**
     * Company authorization takes precedence over
     * decoding a scope-mismatched continuation.
     */
    @Test
    void shouldVerifyCompanyScopeBeforeCursor() {

        String cursor = CompanyAccountLinkCursor.encode(

                UUID.randomUUID(),

                query(25, null),

                UUID.randomUUID()
        );

        when(companyRepository.findByIdAndBankId(

                COMPANY_ID,

                BANK_ID

        )).thenReturn(Optional.empty());

        assertThrows(

                CompanyNotFoundException.class,

                () -> service.list(query(25, cursor))
        );

        verifyNoInteractions(linkRepository);
    }

    /**
     * Database failures must propagate instead of
     * appearing as a misleading empty result.
     */
    @Test
    void shouldPropagateRepositoryFailure() {

        var failure = new DataAccessResourceFailureException(
                "Simulated database failure"
        );

        when(linkRepository.findCompanyLinkWindow(

                BANK_ID, COMPANY_ID, null, null, 25

        )).thenThrow(failure);

        var exception = assertThrows(

                DataAccessResourceFailureException.class,

                () -> service.list(query(25, null))
        );

        assertSame(failure, exception);
    }

    /**
     * Verify authorization executes before the
     * actual account link listing operation.
     */
    @Test
    void shouldAuthorizeBeforeListing() {

        when(linkRepository.findCompanyLinkWindow(

                BANK_ID, COMPANY_ID, null, null, 25

        )).thenReturn(List.of());

        service.list(query(25, null));

        InOrder order = inOrder(

                bankScopePolicy,

                companyRepository,

                linkRepository
        );

        order.verify(bankScopePolicy)
                .resolveBankId();

        order.verify(companyRepository)
                .findByIdAndBankId(COMPANY_ID, BANK_ID);

        order.verify(linkRepository)
                .findCompanyLinkWindow(
                        BANK_ID, COMPANY_ID, null, null, 25
                );
    }

    /**
     * Returned application page data must not be
     * modifiable by consumers.
     */
    @Test
    void shouldReturnImmutablePageItems() {

        when(linkRepository.findCompanyLinkWindow(

                BANK_ID, COMPANY_ID, null, null, 25

        )).thenReturn(List.of(item()));

        var result = service.list(query(25, null));

        assertThrows(

                UnsupportedOperationException.class,

                () -> result.items().clear()
        );
    }

    private CompanyAccountLinkQuery query(

            int pageSize,

            String cursor

    ) {

        return new CompanyAccountLinkQuery(

                COMPANY_ID,

                null,

                pageSize,

                cursor
        );
    }

    /**
     * Creates a synthetic safe listing projection.
     *
     * No source account or customer ownership
     * reference is included.
     */
    private CompanyAccountLinkItem item() {

        return new CompanyAccountLinkItem(

                UUID.randomUUID(),

                COMPANY_ID,

                UUID.randomUUID(),

                UUID.randomUUID(),

                "Business Payroll",

                "7812",

                BankAccountPurpose.PAYROLL,

                "USD",

                BankAccountStatus.ACTIVE,

                CompanyAccountLinkStatus.LINKED,

                Instant.parse("2026-01-01T00:00:00Z"),

                null,

                1L
        );
    }
}