package com.commercialbanking.common.idempotency;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * Append-only JPA repository for successful command receipts.
 *
 * Provides scoped receipt retrieval and explicit insertion.
 * Does not expose unrestricted lookup, merge or deletion.
 *
 * All operations require the enclosing command transaction.
 *
 * Related requirements: FR-038, FR-041 and BR-041.
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class CommandReceiptRepository {

    private final EntityManager entityManager;

    /**
     * Creates the repository using the Spring-managed
     * application persistence context.
     *
     * @param entityManager managed JPA entity manager
     */
    public CommandReceiptRepository(
            EntityManager entityManager
    ) {

        this.entityManager = entityManager;
    }

    /**
     * Retrieves a receipt belonging to the complete
     * authenticated command scope.
     *
     * Bank-level and company-level commands use separate
     * queries to match the existing partial unique indexes.
     *
     * Expired receipts are deliberately not filtered out.
     * The application service must evaluate expiry and
     * the approved cleanup/reuse policy.
     *
     * @param scope authenticated command scope
     * @param keyDigest SHA-256 key digest
     * @return matching receipt, if present
     */
    public Optional<CommandReceipt> findByScopeAndKey(
            CommandScope scope,
            byte[] keyDigest
    ) {

        if (scope == null
                || keyDigest == null
                || keyDigest.length != 32) {

            throw new IllegalArgumentException(
                    "Valid command scope and digest are required"
            );
        }

        TypedQuery<CommandReceipt> query;

        // Explicitly distinguish bank-owned commands
        // from company-owned commands.
        if (scope.isBankScoped()) {

            query = entityManager.createQuery(
                    """
                    SELECT r
                    FROM CommandReceipt r
                    WHERE r.bankId = :bankId
                      AND r.companyId IS NULL
                      AND r.actorRef = :actorRef
                      AND r.route = :route
                      AND r.keyDigest = :keyDigest
                    """,
                    CommandReceipt.class
            );

        } else {

            query = entityManager.createQuery(
                    """
                    SELECT r
                    FROM CommandReceipt r
                    WHERE r.bankId = :bankId
                      AND r.companyId = :companyId
                      AND r.actorRef = :actorRef
                      AND r.route = :route
                      AND r.keyDigest = :keyDigest
                    """,
                    CommandReceipt.class
            );

            query.setParameter(
                    "companyId",
                    scope.companyId()
            );
        }

        query.setParameter(
                "bankId", scope.bankId()
        );

        query.setParameter(
                "actorRef", scope.actorRef()
        );

        query.setParameter(
                "route", scope.route()
        );

        query.setParameter(
                "keyDigest", keyDigest.clone()
        );

        // Database uniqueness guarantees at most one
        // matching receipt for the complete scope.
        return Optional.ofNullable(
                query.getSingleResultOrNull()
        );
    }

    /**
     * Appends a new successful command receipt.
     *
     * Uses persist rather than merge because an existing
     * receipt must never be overwritten.
     *
     * Flushes changes so database uniqueness and integrity
     * violations propagate to the business transaction.
     *
     * @param receipt newly created command receipt
     */
    public void insert(CommandReceipt receipt) {

        if (receipt == null) {

            throw new IllegalArgumentException(
                    "Command receipt is required"
            );
        }

        entityManager.persist(receipt);

        // Flush is not commit. The enclosing transaction
        // controls atomic completion of the operation.
        entityManager.flush();
    }
}