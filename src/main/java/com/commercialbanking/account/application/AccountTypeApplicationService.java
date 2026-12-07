package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.AccountType;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.infrastructure.persistence.AccountTypeRepository;
import com.commercialbanking.account.web.dto.AccountTypeListResponse;
import com.commercialbanking.account.web.dto.AccountTypeResponse;
import com.commercialbanking.bank.application.BankScopePolicy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Application service for bank-owned account product operations.
 *
 * Coordinates authenticated bank scope, product catalog
 * queries, pagination and response mapping.
 *
 * All product catalog access is restricted to the bank
 * associated with the authenticated Bank Admin.
 *
 * Related requirements: FR-002 and BR-002.
 */
@Service
public class AccountTypeApplicationService {

    private static final Logger log =
            LoggerFactory.getLogger(
                    AccountTypeApplicationService.class
            );

    private static final int DEFAULT_PAGE_SIZE = 25;
    private static final int MAX_PAGE_SIZE = 100;

    private final AccountTypeRepository accountTypeRepository;
    private final BankScopePolicy bankScopePolicy;

    /**
     * Creates the account product application service.
     *
     * @param accountTypeRepository account product persistence
     * @param bankScopePolicy authenticated bank scope resolver
     */
    public AccountTypeApplicationService(
            AccountTypeRepository accountTypeRepository,
            BankScopePolicy bankScopePolicy
    ) {

        this.accountTypeRepository = accountTypeRepository;
        this.bankScopePolicy = bankScopePolicy;
    }

    /**
     * Retrieves a page of account products belonging to
     * the currently authenticated bank.
     *
     * Applies bank authorization before cursor validation
     * and database access.
     *
     * Uses immutable product-code ordering and fetches
     * one additional record to detect another page.
     *
     * @param status optional account product status filter
     * @param requestedPageSize requested size, or null for default
     * @param cursor continuation cursor, or null for first page
     * @return authorized account product catalog page
     */
    @Transactional(readOnly = true)
    public AccountTypeListResponse listAccountTypes(
            AccountTypeStatus status,
            Integer requestedPageSize,
            String cursor
    ) {

        // Resolve bank ownership from authenticated identity.
        // Never use a bank identifier supplied by the client.
        UUID bankId = bankScopePolicy.resolveBankId();

        int pageSize = validatePageSize(requestedPageSize);

        // A null cursor indicates the first page.
        String lastProductCode = cursor == null
                ? null
                : AccountTypeCursor.decode(cursor, bankId, status);

        // Fetch one additional record to determine whether
        // another page exists without executing a count query.
        Pageable pageable = PageRequest.of(0, pageSize + 1);

        List<AccountType> products = findProducts(
                bankId,
                status,
                lastProductCode,
                pageable
        );

        boolean hasNextPage = products.size() > pageSize;

        // Remove the additional record from the returned page.
        List<AccountType> currentPage = hasNextPage
                ? products.subList(0, pageSize)
                : products;

        // Convert authorized entities into response DTOs.
        List<AccountTypeResponse> responseData = currentPage.stream()
                .map(AccountTypeResponse::from)
                .toList();

        String nextCursor = null;

        if (hasNextPage) {

            // The continuation position must reference the
            // last returned record, not the extra fetched record.
            String lastReturnedCode = currentPage.getLast()
                    .getProductCode();

            nextCursor = AccountTypeCursor.encode(
                    bankId,
                    status,
                    lastReturnedCode
            );
        }

        // Log operational metadata only.
        // Do not log authentication tokens or raw cursor values.
        log.debug(
                "Account product catalog query completed: "
                        + "returnedCount={}, pageSize={}, hasNextPage={}",
                responseData.size(),
                pageSize,
                hasNextPage
        );

        return new AccountTypeListResponse(
                responseData,
                new AccountTypeListResponse.PageMetadata(
                        nextCursor,
                        pageSize
                )
        );
    }

    /**
     * Selects the appropriate bank-scoped repository query.
     *
     * Applies lifecycle filtering before pagination and
     * preserves the original continuation position.
     *
     * @param bankId authenticated bank scope
     * @param status optional lifecycle filter
     * @param lastProductCode previous page position
     * @param pageable zero-offset query size
     * @return ordered bank-owned account products
     */
    private List<AccountType> findProducts(
            UUID bankId,
            AccountTypeStatus status,
            String lastProductCode,
            Pageable pageable
    ) {

        // First page without a lifecycle filter.
        if (status == null && lastProductCode == null) {

            return accountTypeRepository
                    .findByBankIdOrderByProductCodeAsc(
                            bankId,
                            pageable
                    );
        }

        // First page with a lifecycle filter.
        if (lastProductCode == null) {

            return accountTypeRepository
                    .findByBankIdAndStatusOrderByProductCodeAsc(
                            bankId,
                            status,
                            pageable
                    );
        }

        // Continuation page without a lifecycle filter.
        if (status == null) {

            return accountTypeRepository
                    .findByBankIdAndProductCodeGreaterThanOrderByProductCodeAsc(
                            bankId,
                            lastProductCode,
                            pageable
                    );
        }

        // Continuation page with the original lifecycle filter.
        return accountTypeRepository
                .findByBankIdAndStatusAndProductCodeGreaterThanOrderByProductCodeAsc(
                        bankId,
                        status,
                        lastProductCode,
                        pageable
                );
    }

    /**
     * Applies the approved default and maximum page sizes.
     *
     * @param requestedPageSize optional requested page size
     * @return validated page size
     */
    private int validatePageSize(Integer requestedPageSize) {

        if (requestedPageSize == null) {
            return DEFAULT_PAGE_SIZE;
        }

        if (requestedPageSize < 1
                || requestedPageSize > MAX_PAGE_SIZE) {

            throw new InvalidAccountTypeQueryException(
                    "Page size must be between 1 and 100"
            );
        }

        return requestedPageSize;
    }
}