package com.commercialbanking.account.infrastructure.persistence;

import com.commercialbanking.account.application.CompanyAccountLinkItem;
import com.commercialbanking.account.domain.CompanyAccountLink;
import com.commercialbanking.account.domain.CompanyAccountLinkStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Provides scoped persistence access to digital
 * company account associations.
 *
 * Requirements:
 * FR-005 - Existing account linking.
 * FR-026 - Digital link revocation.
 * FR-036 - Tenant isolation.
 * FR-037 - Concurrent update protection.
 *
 * Historical links are retained. Permanent deletion
 * and reactivation of ended links are not exposed.
 */
@Repository
public class CompanyAccountLinkRepository {

    private final EntityManager entityManager;

    public CompanyAccountLinkRepository(
            EntityManager entityManager
    ) {
        this.entityManager = entityManager;
    }

    /**
     * Finds the current live digital association for
     * a source account within the authorized bank.
     *
     * Historical ENDED links are deliberately excluded.
     *
     * The partial unique index guarantees that an account
     * can have at most one LINKED record.
     */
    public Optional<CompanyAccountLink>
    findLiveByAccountIdAndBankId(
            UUID accountId,
            UUID bankId
    ) {

        return entityManager.createQuery(
                        """
                        SELECT l
                        FROM CompanyAccountLink l
                        WHERE l.accountId = :accountId
                          AND l.bankId = :bankId
                          AND l.status = :status
                        """,
                        CompanyAccountLink.class
                )
                .setParameter("accountId", accountId)
                .setParameter("bankId", bankId)
                .setParameter(
                        "status",
                        CompanyAccountLinkStatus.LINKED
                )
                .getResultList()
                .stream()
                .findFirst();
    }

    /**
     * Retrieves a digital link within the requested
     * company and authorized bank.
     *
     * Both current and historical links can be retrieved.
     * Visibility and response mapping belong to the
     * authorized application service.
     */
    public Optional<CompanyAccountLink>
    findByIdAndCompanyIdAndBankId(
            UUID linkId,
            UUID companyId,
            UUID bankId
    ) {

        return entityManager.createQuery(
                        """
                        SELECT l
                        FROM CompanyAccountLink l
                        WHERE l.id = :linkId
                          AND l.companyId = :companyId
                          AND l.bankId = :bankId
                        """,
                        CompanyAccountLink.class
                )
                .setParameter("linkId", linkId)
                .setParameter("companyId", companyId)
                .setParameter("bankId", bankId)
                .getResultList()
                .stream()
                .findFirst();
    }

    /**
     * Loads and locks a digital association before
     * performing a privileged mutation.
     *
     * The application service must coordinate the relevant
     * parent account/company locks using the approved
     * transaction locking order.
     */
    @Transactional(
            propagation = Propagation.MANDATORY
    )
    public Optional<CompanyAccountLink>
    lockByIdAndCompanyIdAndBankId(
            UUID linkId,
            UUID companyId,
            UUID bankId
    ) {

        return entityManager.createQuery(
                        """
                        SELECT l
                        FROM CompanyAccountLink l
                        WHERE l.id = :linkId
                          AND l.companyId = :companyId
                          AND l.bankId = :bankId
                        """,
                        CompanyAccountLink.class
                )
                .setParameter("linkId", linkId)
                .setParameter("companyId", companyId)
                .setParameter("bankId", bankId)

                // Serialize conflicting mutations
                // against the same digital link.
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)

                .getResultList()
                .stream()
                .findFirst();
    }

    /**
     * Persists a newly created digital account association.
     *
     * The entity uses an application-assigned UUID and an
     * initial version of 1.
     *
     * Explicit persist() avoids relying on Spring Data's
     * save() new-entity detection for assigned identifiers.
     *
     * The application service must complete authorization,
     * ownership and eligibility checks before insertion.
     */
    @Transactional(
            propagation = Propagation.MANDATORY
    )
    public void insert(CompanyAccountLink link) {

        entityManager.persist(link);
    }
    /**
     * Retrieves a bounded page window of company account links.
     *
     * Supports current and historical digital associations.
     *
     * Both company ID and authorized bank ID must participate
     * in the query before filtering, sorting and pagination.
     *
     * The application service must first establish that the
     * requested company is visible to the authenticated
     * Bank Admin.
     *
     * Returns only permitted account display attributes.
     *
     * Related requirements:
     * FR-005, FR-026, FR-036 and NFR-005.
     *
     * Architecture: A04 and shared pagination conventions.
     *
     * @param bankId server-resolved authorized bank scope
     * @param companyId verified company identifier
     * @param status optional digital link status filter
     * @param afterId optional keyset continuation position
     * @param pageSize requested page size
     * @return at most pageSize + 1 scoped projection records
     */
    @Transactional(readOnly = true)
    public List<CompanyAccountLinkItem> findCompanyLinkWindow(

            UUID bankId,

            UUID companyId,

            CompanyAccountLinkStatus status,

            UUID afterId,

            int pageSize

    ) {

        Objects.requireNonNull(
                bankId,
                "Authorized bank scope is required"
        );

        Objects.requireNonNull(
                companyId,
                "Company identifier is required"
        );

        /*
         * Defensive repository validation.
         *
         * The application layer will separately validate
         * external pagination parameters.
         */
        if (pageSize < 1 || pageSize > 100) {

            throw new IllegalArgumentException(
                    "Page size must be between 1 and 100"
            );
        }

        /*
         * Join the digital association to its existing
         * source bank account.
         *
         * Both account ID and bank ID participate in the join,
         * matching the tenant-safe composite foreign key.
         *
         * Do not retrieve complete source account entities
         * or select restricted customer ownership references.
         */
        StringBuilder jpql = new StringBuilder(
                """
                SELECT new com.commercialbanking.account.application.CompanyAccountLinkItem(
                    l.id,
                    l.companyId,
                    a.id,
                    a.accountTypeId,
                    a.title,
                    a.lastFour,
                    a.purpose,
                    a.currency,
                    a.status,
                    l.status,
                    l.createdAt,
                    l.endedAt,
                    l.version
                )
                FROM CompanyAccountLink l
                JOIN BankAccount a
                    ON a.id = l.accountId
                   AND a.bankId = l.bankId
                WHERE l.bankId = :bankId
                  AND l.companyId = :companyId
                """
        );

        /*
         * Optional digital association lifecycle filter.
         *
         * When omitted, both LINKED and ENDED records
         * are available to the authorized Bank Admin.
         *
         * Source account lifecycle status must not
         * automatically hide historical digital links.
         */
        if (status != null) {

            jpql.append(
                    " AND l.status = :status"
            );
        }

        /*
         * Keyset pagination uses the immutable link ID.
         *
         * Do not use source account ID because multiple
         * historical links may refer to the same account.
         *
         * The cursor is decoded and scope-validated by
         * the application layer before reaching this query.
         */
        if (afterId != null) {

            jpql.append(
                    " AND l.id > :afterId"
            );
        }

        /*
         * Use deterministic ordering independent of
         * mutable account titles and lifecycle status.
         */
        jpql.append(
                " ORDER BY l.id ASC"
        );

        TypedQuery<CompanyAccountLinkItem> query =
                entityManager.createQuery(

                        jpql.toString(),

                        CompanyAccountLinkItem.class
                );

        // Mandatory tenant scope is never optional.
        query.setParameter(
                "bankId",
                bankId
        );

        query.setParameter(
                "companyId",
                companyId
        );

        if (status != null) {

            query.setParameter(
                    "status",
                    status
            );
        }

        if (afterId != null) {

            query.setParameter(
                    "afterId",
                    afterId
            );
        }

        /*
         * Retrieve one additional record to determine
         * whether another page exists.
         *
         * The application service removes the extra record
         * before returning the external API response.
         */
        return query
                .setMaxResults(pageSize + 1)
                .getResultList();
    }

    /**
     * Loads and locks a company within the authenticated
     * Bank Administrator's authorized bank.
     *
     * Used by privileged account-link creation operations
     * that depend on the company's current ownership and
     * lifecycle state.
     *
     * Business rules:
     *
     * 1. Company and authorized bank must both match.
     * 2. Foreign and nonexistent companies are excluded.
     * 3. Conflicting company mutations must wait until
     *    the enclosing business transaction completes.
     *
     * The calling application service must establish
     * the transaction before acquiring this lock.
     *
     * Related requirements:
     * FR-005, FR-036 and FR-037.
     *
     * Architecture:
     * A04, Section 9 and Section 10.2.
     */
    /**
     * Flushes pending digital account link changes to PostgreSQL.
     *
     * Ensures database constraints are evaluated and the
     * persisted resource version is available before constructing
     * mandatory success audit evidence.
     *
     * Flushing does not commit the business transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void flush() {

        entityManager.flush();
    }
    /**
     * Resolves the immutable source account reference of a
     * company-scoped digital link.
     *
     * Retrieve only the account ID so that the application
     * service can lock the source account before loading
     * and locking the actual link entity.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> findAccountIdByLinkScope(
            UUID linkId,
            UUID companyId,
            UUID bankId
    ) {

        return entityManager.createQuery(
                        """
                        SELECT l.accountId
                        FROM CompanyAccountLink l
                        WHERE l.id = :linkId
                          AND l.companyId = :companyId
                          AND l.bankId = :bankId
                        """,
                        UUID.class
                )
                .setParameter("linkId", linkId)
                .setParameter("companyId", companyId)
                .setParameter("bankId", bankId)
                .getResultList()
                .stream()
                .findFirst();
    }
}