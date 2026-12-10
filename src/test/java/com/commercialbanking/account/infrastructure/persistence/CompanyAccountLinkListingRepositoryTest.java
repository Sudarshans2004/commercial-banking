package com.commercialbanking.account.infrastructure.persistence;

import com.commercialbanking.account.application.CompanyAccountLinkItem;
import com.commercialbanking.account.domain.CompanyAccountLinkStatus;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for company account link listing.
 *
 * Verifies query construction, mandatory tenant scope,
 * optional filters and bounded keyset pagination.
 *
 * Actual JPQL execution and PostgreSQL tenant isolation
 * are verified separately through integration tests.
 *
 * Related requirements:
 * FR-005, FR-026, FR-036 and NFR-005.
 */
class CompanyAccountLinkListingRepositoryTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private EntityManager entityManager;

    private TypedQuery<CompanyAccountLinkItem> query;

    private CompanyAccountLinkRepository repository;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {

        entityManager = mock(EntityManager.class);

        /*
         * RETURNS_SELF supports fluent JPA query operations
         * such as setParameter() and setMaxResults().
         */
        query = mock(
                TypedQuery.class,
                RETURNS_SELF
        );

        repository =
                new CompanyAccountLinkRepository(
                        entityManager
                );

        when(entityManager.createQuery(

                anyString(),

                eq(CompanyAccountLinkItem.class)

        )).thenReturn(query);

        when(query.getResultList())
                .thenReturn(List.of());
    }

    /**
     * Listing must always include both bank and company scope.
     *
     * Omitting the status filter must retain access to both
     * current and historical links.
     */
    @Test
    void shouldApplyMandatoryBankAndCompanyScope() {

        List<CompanyAccountLinkItem> result =
                repository.findCompanyLinkWindow(

                        BANK_ID,

                        COMPANY_ID,

                        null,

                        null,

                        25
                );

        assertTrue(result.isEmpty());

        ArgumentCaptor<String> jpqlCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(entityManager).createQuery(

                jpqlCaptor.capture(),

                eq(CompanyAccountLinkItem.class)
        );

        String jpql = jpqlCaptor.getValue();

        assertTrue(
                jpql.contains("l.bankId = :bankId")
        );

        assertTrue(
                jpql.contains("l.companyId = :companyId")
        );

        /*
         * Verify the tenant-safe join to source inventory.
         */
        assertTrue(
                jpql.contains("a.id = l.accountId")
        );

        assertTrue(
                jpql.contains("a.bankId = l.bankId")
        );

        assertTrue(
                jpql.contains("ORDER BY l.id ASC")
        );

        assertFalse(
                jpql.contains("l.status = :status")
        );

        assertFalse(
                jpql.contains("l.id > :afterId")
        );

        /*
         * Restricted source identifiers must not be
         * included in the read projection.
         */
        assertFalse(
                jpql.contains("ownerCustomerRef")
        );

        assertFalse(
                jpql.contains("sourceAccountRef")
        );

        verify(query).setParameter(
                "bankId",
                BANK_ID
        );

        verify(query).setParameter(
                "companyId",
                COMPANY_ID
        );

        // Retrieve one additional row for continuation detection.
        verify(query).setMaxResults(26);

        verify(query).getResultList();

        verifyNoMoreInteractions(query);
    }

    /**
     * Optional filters must be applied before pagination.
     *
     * The continuation position must reference a link ID,
     * not a source account ID.
     */
    @Test
    void shouldApplyStatusAndContinuationFilters() {

        UUID afterId = UUID.randomUUID();

        repository.findCompanyLinkWindow(

                BANK_ID,

                COMPANY_ID,

                CompanyAccountLinkStatus.ENDED,

                afterId,

                10
        );

        ArgumentCaptor<String> jpqlCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(entityManager).createQuery(

                jpqlCaptor.capture(),

                eq(CompanyAccountLinkItem.class)
        );

        String jpql = jpqlCaptor.getValue();

        assertTrue(
                jpql.contains("l.bankId = :bankId")
        );

        assertTrue(
                jpql.contains("l.companyId = :companyId")
        );

        assertTrue(
                jpql.contains("l.status = :status")
        );

        assertTrue(
                jpql.contains("l.id > :afterId")
        );

        assertTrue(
                jpql.contains("ORDER BY l.id ASC")
        );

        verify(query).setParameter(
                "bankId",
                BANK_ID
        );

        verify(query).setParameter(
                "companyId",
                COMPANY_ID
        );

        verify(query).setParameter(

                "status",

                CompanyAccountLinkStatus.ENDED
        );

        verify(query).setParameter(
                "afterId",
                afterId
        );

        verify(query).setMaxResults(11);

        verify(query).getResultList();

        verifyNoMoreInteractions(query);
    }

    /**
     * Public pages cannot exceed the approved maximum
     * of 100 records.
     *
     * The repository retrieves at most 101 records,
     * including the internal continuation indicator.
     */
    @Test
    void shouldBoundMaximumPageSize() {

        repository.findCompanyLinkWindow(

                BANK_ID,

                COMPANY_ID,

                null,

                null,

                100
        );

        verify(query).setMaxResults(101);
    }

    /**
     * Reject invalid pagination values before accessing
     * the persistence provider.
     */
    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 101})
    void shouldRejectInvalidPageSize(int pageSize) {

        assertThrows(

                IllegalArgumentException.class,

                () -> repository.findCompanyLinkWindow(

                        BANK_ID,

                        COMPANY_ID,

                        null,

                        null,

                        pageSize
                )
        );

        verifyNoInteractions(
                entityManager,
                query
        );
    }

    /**
     * An absent bank scope must never result in
     * an unrestricted database query.
     */
    @Test
    void shouldRejectMissingBankScope() {

        assertThrows(

                NullPointerException.class,

                () -> repository.findCompanyLinkWindow(

                        null,

                        COMPANY_ID,

                        null,

                        null,

                        25
                )
        );

        verifyNoInteractions(
                entityManager,
                query
        );
    }

    /**
     * An absent company identifier must not return
     * every company's links within the bank.
     */
    @Test
    void shouldRejectMissingCompanyScope() {

        assertThrows(

                NullPointerException.class,

                () -> repository.findCompanyLinkWindow(

                        BANK_ID,

                        null,

                        null,

                        null,

                        25
                )
        );

        verifyNoInteractions(
                entityManager,
                query
        );
    }
}