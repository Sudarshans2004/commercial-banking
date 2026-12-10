package com.commercialbanking.account.application;

import com.commercialbanking.account.infrastructure.persistence.BankAccountRepository;
import com.commercialbanking.bank.application.BankScopePolicy;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Application service for listing existing source bank accounts.
 *
 * Requirements:
 * FR-005 - Existing account inventory and linking.
 * FR-006 - Account classification.
 * FR-036 - Tenant isolation.
 *
 * Architecture:
 * A04 - Bank account inventory.
 * Section 2.3 - Cursor pagination.
 *
 * Responsibilities:
 * - Resolve authenticated Bank Admin authority.
 * - Enforce bank-scoped inventory retrieval.
 * - Validate continuation cursors.
 * - Coordinate filtering and pagination.
 * - Return only the safe inventory projection.
 */
@Service
public class BankAccountInventoryService {

    private final BankScopePolicy bankScopePolicy;

    private final BankAccountRepository bankAccountRepository;

    public BankAccountInventoryService(
            BankScopePolicy bankScopePolicy,
            BankAccountRepository bankAccountRepository
    ) {

        this.bankScopePolicy = bankScopePolicy;

        this.bankAccountRepository = bankAccountRepository;
    }

    /**
     * Returns a filtered page of existing source accounts
     * belonging to the authenticated administrator's bank.
     *
     * This operation is read-only and must not modify
     * account status, version, epoch or digital links.
     */
    @Transactional(readOnly = true)
    public BankAccountInventoryPage listAccounts(
            BankAccountInventoryQuery query
    ) {

        Objects.requireNonNull(
                query,
                "Inventory query is required"
        );

        /*
         * SECURITY BOUNDARY:
         *
         * Resolve local Bank Admin authority and bank scope
         * before accessing account inventory.
         *
         * A valid bank-staff JWT alone is insufficient.
         * The existing BankScopePolicy must verify the
         * authenticated administrator's local authority.
         *
         * Never accept bankId from the client's request.
         */
        UUID bankId = Objects.requireNonNull(
                bankScopePolicy.resolveBankId(),
                "Authorized bank scope is required"
        );

        /*
         * Decode the continuation position against the
         * current authorized bank and normalized filters.
         *
         * A cursor is not proof of authorization.
         * Invalid cursors must be rejected before querying
         * account inventory.
         */
        UUID afterId = BankAccountCursor.decode(
                bankId,
                query
        );

        int pageSize = query.pageSize();

        /*
         * All filters are applied inside the repository.
         *
         * The repository fetches pageSize + 1 records.
         * The additional record is used only to determine
         * whether another page exists.
         */
        List<BankAccountInventoryItem> window =
                bankAccountRepository.findInventoryWindow(
                        bankId,
                        query.status(),
                        query.purpose(),
                        query.accountTypeId(),
                        query.search(),
                        afterId,
                        pageSize
                );

        boolean hasNextPage =
                window.size() > pageSize;

        /*
         * Exclude the additional lookahead record from
         * the current response.
         *
         * Preserve the exact database ordering.
         * Do not sort the results again in Java.
         */
        List<BankAccountInventoryItem> items =
                hasNextPage
                        ? List.copyOf(
                        window.subList(0, pageSize)
                )
                        : List.copyOf(window);

        String nextCursor = null;

        if (hasNextPage) {

            /*
             * The continuation position must be the last
             * account actually returned to the caller.
             *
             * Using the lookahead record would incorrectly
             * skip an account on the following page.
             */
            UUID lastAccountId =
                    items.getLast().id();

            nextCursor = BankAccountCursor.encode(
                    bankId,
                    query,
                    lastAccountId
            );
        }

        /*
         * Return the safe read projection.
         *
         * No raw source account reference, customer
         * reference or persistence entity is exposed.
         */
        return new BankAccountInventoryPage(
                items,
                nextCursor,
                pageSize
        );
    }
}