package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.AccountType;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.infrastructure.persistence.AccountTypeRepository;
import com.commercialbanking.account.web.dto.AccountTypeListResponse;
import com.commercialbanking.account.web.dto.AccountTypeResponse;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for bank-scoped account product catalog listing.
 *
 * Verifies authorization, pagination, cursor validation,
 * status filtering and response mapping.
 */
class AccountTypeApplicationServiceTest {

    private static final Logger log =
            LoggerFactory.getLogger(
                    AccountTypeApplicationServiceTest.class
            );

    private final UUID bankId = UUID.randomUUID();

    private final AccountTypeRepository repository =
            mock(AccountTypeRepository.class);

    private final BankScopePolicy bankScopePolicy =
            mock(BankScopePolicy.class);

    private final AccountTypeApplicationService service =
            new AccountTypeApplicationService(
                    repository,
                    bankScopePolicy
            );

    /**
     * Establishes the authenticated bank scope for each test.
     */
    @BeforeEach
    void setUp() {
        when(bankScopePolicy.resolveBankId()).thenReturn(bankId);
    }

    /**
     * Verifies default page size and empty catalog handling.
     */
    @Test
    void returnsEmptyCatalogWithDefaultPageSize() {

        when(repository.findByBankIdOrderByProductCodeAsc(
                bankId,
                PageRequest.of(0, 26)
        )).thenReturn(List.of());

        AccountTypeListResponse response =
                service.listAccountTypes(null, null, null);

        assertTrue(response.data().isEmpty());
        assertEquals(25, response.page().pageSize());
        assertNull(response.page().nextCursor());

        verify(repository).findByBankIdOrderByProductCodeAsc(
                bankId,
                PageRequest.of(0, 26)
        );

        log.info("Default page size and empty catalog verified");
    }

    /**
     * Verifies that the extra fetched record is not returned
     * and that the cursor references the last returned product.
     */
    @Test
    void returnsNextCursorWhenMoreProductsExist() {

        // Prepare all mocked products before repository stubbing.
        List<AccountType> products = List.of(
                mockProduct("COMM_DDA"),
                mockProduct("COMM_MMDA"),
                mockProduct("COMM_SAV")
        );

        when(repository.findByBankIdOrderByProductCodeAsc(
                bankId,
                PageRequest.of(0, 3)
        )).thenReturn(products);

        AccountTypeListResponse response =
                service.listAccountTypes(null, 2, null);

        assertEquals(2, response.data().size());

        assertEquals(
                List.of("COMM_DDA", "COMM_MMDA"),
                response.data().stream()
                        .map(AccountTypeResponse::productCode)
                        .toList()
        );

        assertNotNull(response.page().nextCursor());

        assertEquals(
                "COMM_MMDA",
                AccountTypeCursor.decode(
                        response.page().nextCursor(),
                        bankId,
                        null
                )
        );

        log.info("Pagination lookahead and next cursor verified");
    }

    /**
     * Verifies that an unfiltered continuation uses the
     * last returned product code as its starting position.
     */
    @Test
    void retrievesUnfilteredContinuationPage() {

        String cursor = AccountTypeCursor.encode(
                bankId,
                null,
                "COMM_MMDA"
        );

        // Prepare the continuation page before stubbing.
        List<AccountType> products = List.of(
                mockProduct("COMM_SAV")
        );

        when(repository
                .findByBankIdAndProductCodeGreaterThanOrderByProductCodeAsc(
                        bankId,
                        "COMM_MMDA",
                        PageRequest.of(0, 3)
                )).thenReturn(products);

        AccountTypeListResponse response =
                service.listAccountTypes(null, 2, cursor);

        assertEquals(1, response.data().size());

        assertEquals(
                "COMM_SAV",
                response.data().getFirst().productCode()
        );

        assertNull(response.page().nextCursor());

        log.info("Unfiltered continuation page verified");
    }

    /**
     * Verifies that the lifecycle filter is applied to both
     * the initial page and its continuation.
     */
    @Test
    void preservesStatusFilterAcrossPages() {

        // Prepare reusable mocked products.
        AccountType dda = mockProduct("COMM_DDA");
        AccountType savings = mockProduct("COMM_SAV");

        List<AccountType> firstPageProducts =
                List.of(dda, savings);

        List<AccountType> secondPageProducts =
                List.of(savings);

        // Configure the initial filtered page.
        when(repository
                .findByBankIdAndStatusOrderByProductCodeAsc(
                        bankId,
                        AccountTypeStatus.ACTIVE,
                        PageRequest.of(0, 2)
                )).thenReturn(firstPageProducts);

        AccountTypeListResponse firstPage =
                service.listAccountTypes(
                        AccountTypeStatus.ACTIVE,
                        1,
                        null
                );

        assertEquals(1, firstPage.data().size());
        assertNotNull(firstPage.page().nextCursor());

        // Configure the continuation with the same status filter.
        when(repository
                .findByBankIdAndStatusAndProductCodeGreaterThanOrderByProductCodeAsc(
                        bankId,
                        AccountTypeStatus.ACTIVE,
                        "COMM_DDA",
                        PageRequest.of(0, 2)
                )).thenReturn(secondPageProducts);

        AccountTypeListResponse secondPage =
                service.listAccountTypes(
                        AccountTypeStatus.ACTIVE,
                        1,
                        firstPage.page().nextCursor()
                );

        assertEquals(1, secondPage.data().size());

        assertEquals(
                "COMM_SAV",
                secondPage.data().getFirst().productCode()
        );

        assertNull(secondPage.page().nextCursor());

        log.info("Status-filtered pagination verified");
    }

    /**
     * Verifies that malformed cursor input is rejected
     * before any product repository query is executed.
     */
    @Test
    void rejectsMalformedCursor() {

        assertThrows(
                InvalidAccountTypeQueryException.class,
                () -> service.listAccountTypes(null, 25, "%%%")
        );

        verifyNoInteractions(repository);

        log.info("Malformed pagination cursor correctly rejected");
    }

    /**
     * Verifies that a cursor issued for another bank
     * cannot be reused unchanged within the current bank.
     */
    @Test
    void rejectsForeignBankCursor() {

        String foreignCursor = AccountTypeCursor.encode(
                UUID.randomUUID(),
                null,
                "COMM_DDA"
        );

        assertThrows(
                InvalidAccountTypeQueryException.class,
                () -> service.listAccountTypes(
                        null,
                        25,
                        foreignCursor
                )
        );

        verifyNoInteractions(repository);

        log.info("Foreign-bank cursor correctly rejected");
    }

    /**
     * Verifies that a cursor cannot be reused unchanged
     * after the requested lifecycle filter is changed.
     */
    @Test
    void rejectsCursorWithDifferentStatusFilter() {

        String cursor = AccountTypeCursor.encode(
                bankId,
                AccountTypeStatus.ACTIVE,
                "COMM_DDA"
        );

        assertThrows(
                InvalidAccountTypeQueryException.class,
                () -> service.listAccountTypes(
                        AccountTypeStatus.RETIRED,
                        25,
                        cursor
                )
        );

        verifyNoInteractions(repository);

        log.info("Mismatched cursor status filter correctly rejected");
    }

    /**
     * Verifies rejection of unsupported page sizes.
     */
    @Test
    void rejectsInvalidPageSizes() {

        assertThrows(
                InvalidAccountTypeQueryException.class,
                () -> service.listAccountTypes(null, 0, null)
        );

        assertThrows(
                InvalidAccountTypeQueryException.class,
                () -> service.listAccountTypes(null, -1, null)
        );

        assertThrows(
                InvalidAccountTypeQueryException.class,
                () -> service.listAccountTypes(null, 101, null)
        );

        verifyNoInteractions(repository);

        log.info("Invalid catalog page sizes correctly rejected");
    }

    /**
     * Verifies that the maximum supported response page
     * size can be requested.
     */
    @Test
    void acceptsMaximumPageSize() {

        when(repository.findByBankIdOrderByProductCodeAsc(
                bankId,
                PageRequest.of(0, 101)
        )).thenReturn(List.of());

        AccountTypeListResponse response =
                service.listAccountTypes(null, 100, null);

        assertEquals(100, response.page().pageSize());

        log.info("Maximum catalog page size verified");
    }

    /**
     * Verifies that authorization failure prevents all
     * account product repository access.
     */
    @Test
    void rejectsUnauthorizedBankAdmin() {

        when(bankScopePolicy.resolveBankId())
                .thenThrow(new UnauthorizedBankAdminException(
                        "Bank Admin access required"
                ));

        assertThrows(
                UnauthorizedBankAdminException.class,
                () -> service.listAccountTypes(null, 25, null)
        );

        verifyNoInteractions(repository);

        log.info("Unauthorized catalog access correctly rejected");
    }

    /**
     * Creates a simulated persisted product for testing
     * catalog pagination and response mapping.
     *
     * @param productCode stable product identifier
     * @return mocked persisted account product
     */
    private AccountType mockProduct(String productCode) {

        AccountType product = mock(AccountType.class);

        when(product.getId()).thenReturn(UUID.randomUUID());
        when(product.getProductCode()).thenReturn(productCode);
        when(product.getStatus()).thenReturn(AccountTypeStatus.ACTIVE);
        when(product.getVersion()).thenReturn(1L);

        return product;
    }
}