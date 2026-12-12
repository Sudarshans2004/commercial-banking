
package com.commercialbanking.bank.infrastructure.persistence;

import com.commercialbanking.bank.domain.Company;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for Company aggregate root.
 *
 * Provides bank-scoped access patterns per
 * multi-tenant architecture.
 *
 * Application services must resolve the authorized
 * bank scope before invoking repository operations.
 */
@Repository
public interface CompanyRepository
        extends JpaRepository<Company, UUID> {

    /**
     * Finds a company by bank ID and customer reference.
     *
     * Used for duplicate detection during registration.
     *
     * FR-003: Duplicate company registration must
     * return HTTP 409 Conflict.
     */
    Optional<Company> findByBankIdAndCustomerRef(
            UUID bankId,
            String customerRef
    );

    /**
     * Finds companies by authorized bank and digital status.
     *
     * Used for administrative listing and activation checks.
     */
    @Query("""
            SELECT c
            FROM Company c
            WHERE c.bankId = :bankId
              AND c.digitalStatus = :status
            """)
    List<Company> findByBankIdAndDigitalStatus(
            UUID bankId,
            Company.DigitalStatus status
    );

    /**
     * Finds a company within the authorized bank.
     *
     * Unknown and foreign-bank companies are excluded
     * by the same scoped lookup.
     *
     * Suitable for read-only operations.
     */
    @Query("""
            SELECT c
            FROM Company c
            WHERE c.id = :id
              AND c.bankId = :bankId
            """)
    Optional<Company> findByIdAndBankId(
            UUID id,
            UUID bankId
    );

    /**
     * Loads and locks a company within the authorized bank.
     *
     * Used during privileged account-link creation to
     * protect ownership and lifecycle validation against
     * concurrent company modifications.
     *
     * The lock must remain active until the enclosing
     * business transaction commits or rolls back.
     *
     * MANDATORY prevents this method from silently
     * creating an independent, short-lived transaction.
     *
     * Requirements:
     * FR-005 - Existing account linking.
     * FR-036 - Tenant isolation.
     * FR-037 - Concurrent update protection.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Transactional(propagation = Propagation.MANDATORY)
    @Query("""
            SELECT c
            FROM Company c
            WHERE c.id = :companyId
              AND c.bankId = :bankId
            """)
    Optional<Company> lockByIdAndBankId(
            @Param("companyId") UUID companyId,
            @Param("bankId") UUID bankId
    );
    /**
     * Verifies company existence within the authorized bank.
     *
     * FR-036: Preserve tenant isolation without loading
     * or locking the complete Company entity.
     */
    boolean existsByIdAndBankId(
            UUID id,
            UUID bankId
    );
}
