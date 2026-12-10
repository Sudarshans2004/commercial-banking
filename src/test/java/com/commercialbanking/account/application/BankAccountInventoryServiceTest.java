package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.AccountTypeFamily;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;
import com.commercialbanking.account.infrastructure.persistence.BankAccountRepository;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BankAccountInventoryServiceTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID FOREIGN_BANK_ID =
            UUID.randomUUID();

    private static final UUID PRODUCT_ID =
            UUID.randomUUID();

    private BankScopePolicy bankScopePolicy;

    private BankAccountRepository repository;

    private BankAccountInventoryService service;

    @BeforeEach
    void setUp() {

        bankScopePolicy = mock(BankScopePolicy.class);

        repository = mock(BankAccountRepository.class);

        service = new BankAccountInventoryService(
                bankScopePolicy,
                repository
        );
    }

    /**
     * Verifies that the authenticated administrator's
     * server-resolved bank is passed to the repository.
     */
    @Test
    void shouldReturnInventoryForAuthorizedBank() {

        when(bankScopePolicy.resolveBankId())
                .thenReturn(BANK_ID);

        BankAccountInventoryItem account =
                inventoryItem(UUID.randomUUID());

        when(repository.findInventoryWindow(
                BANK_ID,
                null,
                null,
                null,
                null,
                null,
                25
        )).thenReturn(List.of(account));

        BankAccountInventoryPage result =
                service.listAccounts(
                        defaultQuery()
                );

        assertEquals(
                List.of(account),
                result.items()
        );

        assertEquals(25, result.pageSize());

        assertNull(result.nextCursor());

        // Authorization must precede inventory retrieval.
        var order = inOrder(
                bankScopePolicy,
                repository
        );

        order.verify(bankScopePolicy)
                .resolveBankId();

        order.verify(repository)
                .findInventoryWindow(
                        BANK_ID,
                        null,
                        null,
                        null,
                        null,
                        null,
                        25
                );
    }

    /**
     * All validated inventory filters must reach
     * the bank-scoped repository.
     */
    @Test
    void shouldForwardNormalizedInventoryFilters() {

        when(bankScopePolicy.resolveBankId())
                .thenReturn(BANK_ID);

        BankAccountInventoryQuery query =
                new BankAccountInventoryQuery(
                        BankAccountStatus.ACTIVE,
                        BankAccountPurpose.PAYROLL,
                        PRODUCT_ID,
                        "  Payroll  ",
                        10,
                        null
                );

        when(repository.findInventoryWindow(
                BANK_ID,
                BankAccountStatus.ACTIVE,
                BankAccountPurpose.PAYROLL,
                PRODUCT_ID,
                "Payroll",
                null,
                10
        )).thenReturn(List.of());

        BankAccountInventoryPage result =
                service.listAccounts(query);

        assertTrue(result.items().isEmpty());

        assertEquals(10, result.pageSize());

        verify(repository).findInventoryWindow(
                BANK_ID,
                BankAccountStatus.ACTIVE,
                BankAccountPurpose.PAYROLL,
                PRODUCT_ID,
                "Payroll",
                null,
                10
        );
    }

    /**
     * The additional lookahead record must not
     * appear in the returned inventory page.
     */
    @Test
    void shouldExcludeLookaheadAndGenerateNextCursor() {

        when(bankScopePolicy.resolveBankId())
                .thenReturn(BANK_ID);

        BankAccountInventoryItem first =
                inventoryItem(UUID.randomUUID());

        BankAccountInventoryItem second =
                inventoryItem(UUID.randomUUID());

        BankAccountInventoryItem lookahead =
                inventoryItem(UUID.randomUUID());

        BankAccountInventoryQuery query =
                new BankAccountInventoryQuery(
                        null, null, null,
                        null, 2, null
                );

        when(repository.findInventoryWindow(
                BANK_ID,
                null, null, null,
                null, null, 2
        )).thenReturn(
                List.of(first, second, lookahead)
        );

        BankAccountInventoryPage result =
                service.listAccounts(query);

        assertEquals(
                List.of(first, second),
                result.items()
        );

        assertEquals(2, result.pageSize());

        assertNotNull(result.nextCursor());

        assertFalse(
                result.items().contains(lookahead)
        );

        BankAccountInventoryQuery nextQuery =
                new BankAccountInventoryQuery(
                        null, null, null,
                        null, 2,
                        result.nextCursor()
                );

        // The cursor points to the last returned record,
        // not to the additional lookahead record.
        UUID continuationPosition =
                BankAccountCursor.decode(
                        BANK_ID,
                        nextQuery
                );

        assertEquals(
                second.id(),
                continuationPosition
        );
    }

    /**
     * A valid continuation cursor must be decoded
     * and forwarded to the repository.
     */
    @Test
    void shouldRetrieveNextInventoryPage() {

        when(bankScopePolicy.resolveBankId())
                .thenReturn(BANK_ID);

        UUID previousAccountId = UUID.randomUUID();

        BankAccountInventoryItem nextAccount =
                inventoryItem(UUID.randomUUID());

        BankAccountInventoryQuery firstQuery =
                new BankAccountInventoryQuery(
                        BankAccountStatus.ACTIVE,
                        null,
                        PRODUCT_ID,
                        null,
                        2,
                        null
                );

        String cursor = BankAccountCursor.encode(
                BANK_ID,
                firstQuery,
                previousAccountId
        );

        BankAccountInventoryQuery nextQuery =
                new BankAccountInventoryQuery(
                        BankAccountStatus.ACTIVE,
                        null,
                        PRODUCT_ID,
                        null,
                        2,
                        cursor
                );

        when(repository.findInventoryWindow(
                BANK_ID,
                BankAccountStatus.ACTIVE,
                null,
                PRODUCT_ID,
                null,
                previousAccountId,
                2
        )).thenReturn(List.of(nextAccount));

        BankAccountInventoryPage result =
                service.listAccounts(nextQuery);

        assertEquals(
                List.of(nextAccount),
                result.items()
        );

        assertNull(result.nextCursor());

        verify(repository).findInventoryWindow(
                BANK_ID,
                BankAccountStatus.ACTIVE,
                null,
                PRODUCT_ID,
                null,
                previousAccountId,
                2
        );
    }

    /**
     * Exactly pageSize records without a lookahead
     * means that no further page has been detected.
     */
    @Test
    void shouldNotGenerateCursorForFinalFullPage() {

        when(bankScopePolicy.resolveBankId())
                .thenReturn(BANK_ID);

        BankAccountInventoryItem first =
                inventoryItem(UUID.randomUUID());

        BankAccountInventoryItem second =
                inventoryItem(UUID.randomUUID());

        when(repository.findInventoryWindow(
                BANK_ID,
                null, null, null,
                null, null, 2
        )).thenReturn(List.of(first, second));

        BankAccountInventoryPage result =
                service.listAccounts(
                        new BankAccountInventoryQuery(
                                null, null, null,
                                null, 2, null
                        )
                );

        assertEquals(2, result.items().size());

        assertNull(result.nextCursor());
    }

    /**
     * An authorized bank with no matching accounts
     * receives an empty page, not a missing-resource error.
     */
    @Test
    void shouldReturnEmptyInventoryPage() {

        when(bankScopePolicy.resolveBankId())
                .thenReturn(BANK_ID);

        when(repository.findInventoryWindow(
                BANK_ID,
                null, null, null,
                null, null, 25
        )).thenReturn(List.of());

        BankAccountInventoryPage result =
                service.listAccounts(defaultQuery());

        assertTrue(result.items().isEmpty());

        assertEquals(25, result.pageSize());

        assertNull(result.nextCursor());
    }

    /**
     * An unauthorized administrator must never
     * reach the account inventory repository.
     */
    @Test
    void shouldRejectUnauthorizedAdministratorBeforeQuery() {

        when(bankScopePolicy.resolveBankId())
                .thenThrow(
                        new UnauthorizedBankAdminException(
                                "Bank Admin access required"
                        )
                );

        assertThrows(
                UnauthorizedBankAdminException.class,
                () -> service.listAccounts(defaultQuery())
        );

        verifyNoInteractions(repository);
    }

    /**
     * A missing bank scope must fail closed.
     * The repository must not execute an unscoped query.
     */
    @Test
    void shouldRejectMissingAuthorizedBankScope() {

        when(bankScopePolicy.resolveBankId())
                .thenReturn(null);

        assertThrows(
                NullPointerException.class,
                () -> service.listAccounts(defaultQuery())
        );

        verifyNoInteractions(repository);
    }

    /**
     * Malformed continuation cursors must be rejected
     * before executing the inventory query.
     */
    @Test
    void shouldRejectInvalidCursorBeforeQuery() {

        when(bankScopePolicy.resolveBankId())
                .thenReturn(BANK_ID);

        BankAccountInventoryQuery query =
                new BankAccountInventoryQuery(
                        null, null, null,
                        null, 25,
                        "invalid-cursor"
                );

        assertThrows(
                InvalidBankAccountQueryException.class,
                () -> service.listAccounts(query)
        );

        verifyNoInteractions(repository);
    }

    /**
     * An unchanged cursor issued under another bank
     * cannot be reused in the current authorized scope.
     */
    @Test
    void shouldRejectForeignBankCursorBeforeQuery() {

        when(bankScopePolicy.resolveBankId())
                .thenReturn(BANK_ID);

        String foreignCursor =
                BankAccountCursor.encode(
                        FOREIGN_BANK_ID,
                        defaultQuery(),
                        UUID.randomUUID()
                );

        BankAccountInventoryQuery query =
                new BankAccountInventoryQuery(
                        null, null, null,
                        null, 25,
                        foreignCursor
                );

        assertThrows(
                InvalidBankAccountQueryException.class,
                () -> service.listAccounts(query)
        );

        verifyNoInteractions(repository);
    }

    /**
     * A repository failure must not be converted
     * into a misleading successful empty response.
     */
    @Test
    void shouldPropagateRepositoryFailure() {

        when(bankScopePolicy.resolveBankId())
                .thenReturn(BANK_ID);

        RuntimeException failure =
                new RuntimeException(
                        "Test database failure"
                );

        when(repository.findInventoryWindow(
                BANK_ID,
                null, null, null,
                null, null, 25
        )).thenThrow(failure);

        RuntimeException actual = assertThrows(
                RuntimeException.class,
                () -> service.listAccounts(defaultQuery())
        );

        assertSame(failure, actual);
    }

    /**
     * Returned page collections must not be mutable
     * by callers.
     */
    @Test
    void shouldReturnImmutableInventoryItems() {

        when(bankScopePolicy.resolveBankId())
                .thenReturn(BANK_ID);

        BankAccountInventoryItem account =
                inventoryItem(UUID.randomUUID());

        when(repository.findInventoryWindow(
                BANK_ID,
                null, null, null,
                null, null, 25
        )).thenReturn(List.of(account));

        BankAccountInventoryPage result =
                service.listAccounts(defaultQuery());

        assertThrows(
                UnsupportedOperationException.class,
                () -> result.items().clear()
        );
    }

    /**
     * Creates a validated first-page query.
     */
    private BankAccountInventoryQuery defaultQuery() {

        return new BankAccountInventoryQuery(
                null,
                null,
                null,
                null,
                null,
                null
        );
    }

    /**
     * Creates a synthetic safe inventory projection.
     *
     * No actual banking customer identifiers or
     * source references are used.
     */
    private BankAccountInventoryItem inventoryItem(
            UUID id
    ) {

        return new BankAccountInventoryItem(
                id,
                PRODUCT_ID,
                "COMM_DDA",
                AccountTypeFamily.DDA,
                "Commercial Checking",
                false,
                AccountTypeStatus.ACTIVE,
                "Business Operating",
                "4521",
                BankAccountPurpose.OPERATING,
                "USD",
                BankAccountStatus.ACTIVE,
                1L
        );
    }
}