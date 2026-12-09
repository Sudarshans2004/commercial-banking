package com.commercialbanking.account.infrastructure.persistence;

import com.commercialbanking.account.domain.BankAccount;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.commercialbanking.account.application.BankAccountInventoryItem;
import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Provides bank-scoped persistence access to existing
 * source bank accounts.
 *
 * Requirements:
 * FR-005 - Existing account linking.
 * FR-025 - Account lifecycle management.
 * FR-036 - Tenant isolation.
 * FR-037 - Concurrent update protection.
 *
 * Source account creation and permanent deletion are
 * deliberately not exposed by this repository.
 */
@Repository
public class BankAccountRepository {

    private final EntityManager entityManager;

    public BankAccountRepository(
            EntityManager entityManager
    ) {
        this.entityManager = entityManager;
    }

    /**
     * Retrieves an existing account within the authorized bank.
     *
     * Both account ID and bank ID must participate in the query.
     * Never retrieve a global account by ID and rely exclusively
     * on a later authorization check.
     *
     * The bank ID must originate from the authenticated
     * Bank Admin's server-resolved scope.
     */
    public Optional<BankAccount> findByIdAndBankId(
            UUID accountId,
            UUID bankId
    ) {

        return entityManager.createQuery(
                        """
                        SELECT a
                        FROM BankAccount a
                        WHERE a.id = :accountId
                          AND a.bankId = :bankId
                        """,
                        BankAccount.class
                )
                .setParameter("accountId", accountId)
                .setParameter("bankId", bankId)
                .getResultList()
                .stream()
                .findFirst();
    }

    /**
     * Loads and locks an existing source account for a
     * transactional business operation.
     *
     * Used during account maintenance and digital linking.
     *
     * The application service must establish the transaction
     * before calling this method and retain the lock until
     * business validation, mutation and auditing are complete.
     */
    @Transactional(
            propagation = Propagation.MANDATORY
    )
    public Optional<BankAccount> lockByIdAndBankId(
            UUID accountId,
            UUID bankId
    ) {

        return entityManager.createQuery(
                        """
                        SELECT a
                        FROM BankAccount a
                        WHERE a.id = :accountId
                          AND a.bankId = :bankId
                        """,
                        BankAccount.class
                )
                .setParameter("accountId", accountId)
                .setParameter("bankId", bankId)

                // Prevent conflicting source account mutations
                // while the business transaction is in progress.
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)

                .getResultList()
                .stream()
                .findFirst();
    }
    /**
     * Retrieves a bounded window of source account inventory.
     *
     * All bank scope and optional filters are applied before
     * ordering and pagination.
     *
     * The caller must obtain bankId from the authenticated
     * Bank Admin's server-resolved authorization context.
     *
     * The query returns only safe display fields. Restricted
     * source account and owner references are never selected.
     *
     * UUID ordering provides a deterministic continuation
     * position without relying on mutable account titles.
     *
     * One extra record is retrieved to determine whether
     * another page exists.
     */
    @Transactional(readOnly = true)
    public List<BankAccountInventoryItem> findInventoryWindow(
            UUID bankId,
            BankAccountStatus status,
            BankAccountPurpose purpose,
            UUID accountTypeId,
            String search,
            UUID afterId,
            int pageSize
    ) {

        Objects.requireNonNull(
                bankId,
                "Authorized bank scope is required"
        );

        // Defensive repository limit.
        // The application layer will validate public requests.
        if (pageSize < 1 || pageSize > 100) {

            throw new IllegalArgumentException(
                    "Page size must be between 1 and 100"
            );
        }

        String normalizedSearch = search == null
                ? null
                : search.strip();

        if (normalizedSearch != null
                && normalizedSearch.length() > 100) {

            throw new IllegalArgumentException(
                    "Search value exceeds maximum length"
            );
        }

        boolean hasSearch = normalizedSearch != null
                && !normalizedSearch.isEmpty();

        /*
         * Join the source account to its actual product.
         *
         * Both product ID and bank ID participate in the join,
         * matching the tenant-safe composite foreign key
         * defined by the existing PostgreSQL schema.
         */
        StringBuilder jpql = new StringBuilder(
                """
                SELECT new com.commercialbanking.account.application.BankAccountInventoryItem(
                    a.id,
                    a.accountTypeId,
                    p.productCode,
                    p.family,
                    p.displayName,
                    p.interestBearing,
                    p.status,
                    a.title,
                    a.lastFour,
                    a.purpose,
                    a.currency,
                    a.status,
                    a.version
                )
                FROM BankAccount a
                JOIN AccountType p
                    ON p.id = a.accountTypeId
                   AND p.bankId = a.bankId
                WHERE a.bankId = :bankId
                """
        );

        // Optional account lifecycle filter.
        if (status != null) {

            jpql.append(" AND a.status = :status");
        }

        // Account purpose is independent of product classification.
        if (purpose != null) {

            jpql.append(" AND a.purpose = :purpose");
        }

        if (accountTypeId != null) {

            jpql.append(" AND a.accountTypeId = :accountTypeId");
        }

        /*
         * Search only permitted display fields:
         *
         * - Case-insensitive title substring.
         * - Exact four-digit account suffix.
         *
         * LOCATE treats the search value as literal text,
         * rather than allowing LIKE wildcard expansion.
         */
        if (hasSearch) {

            jpql.append(
                    """
                     AND (
                        LOCATE(LOWER(:search), LOWER(a.title)) > 0
                        OR a.lastFour = :search
                     )
                    """
            );
        }

        /*
         * Keyset pagination.
         *
         * afterId is the decoded and validated continuation
         * position supplied by the application layer.
         *
         * Bank and other filters remain mandatory on every page.
         */
        if (afterId != null) {

            jpql.append(" AND a.id > :afterId");
        }

        jpql.append(" ORDER BY a.id ASC");

        var query = entityManager.createQuery(
                jpql.toString(),
                BankAccountInventoryItem.class
        );

        // Bind all values as query parameters.
        // Never concatenate client input into the query.
        query.setParameter("bankId", bankId);

        if (status != null) {

            query.setParameter("status", status);
        }

        if (purpose != null) {

            query.setParameter("purpose", purpose);
        }

        if (accountTypeId != null) {

            query.setParameter(
                    "accountTypeId",
                    accountTypeId
            );
        }

        if (hasSearch) {

            query.setParameter(
                    "search",
                    normalizedSearch
            );
        }

        if (afterId != null) {

            query.setParameter("afterId", afterId);
        }

        // Fetch one additional row to detect the next page.
        query.setMaxResults(pageSize + 1);

        return query.getResultList();
    }
    /**
     * Flushes managed source account changes within the
     * existing business transaction.
     *
     * Hibernate performs optimistic version checking and
     * evaluates database constraints during the flush.
     *
     * The updated resource version must be available before
     * constructing the corresponding success audit event.
     *
     * Flushing does not commit the transaction. If mandatory
     * audit persistence subsequently fails, the account changes
     * must still roll back.
     *
     * Related requirements:
     * FR-037 - Concurrent updates.
     * FR-038 - Audit integrity.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void flush() {

        entityManager.flush();
    }
}