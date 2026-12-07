package com.commercialbanking.bank.infrastructure.persistence;

import com.commercialbanking.bank.domain.Company;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for Company aggregate root.
 * Provides bank-scoped access patterns per multi-tenant architecture.
 *
 * Key Queries:
 * - Duplicate detection: findByBankIdAndCustomerRef (FR-003: 409 Conflict)
 * - Bank-scoped listing: findByBankIdAndDigitalStatus
 * - All access implicitly scoped to bank via BankScopePolicy
 */
@Repository
public interface CompanyRepository extends JpaRepository<Company, UUID> {

    /**
     * Finds a company by bank ID and customer reference.
     *
     * Used for duplicate detection during registration (FR-003).
     * Database has UNIQUE constraint on (bank_id, customer_ref).
     *
     * @param bankId the bank's UUID (from authenticated Bank Admin)
     * @param customerRef bank's internal customer reference
     * @return company if exists, empty otherwise
     */
    Optional<Company> findByBankIdAndCustomerRef(UUID bankId, String customerRef);

    /**
     * Finds companies by bank and digital status.
     * Used for administrative listing and activation checks.
     *
     * @param bankId the bank's UUID
     * @param status digital status to filter by
     * @return list of companies
     */
    @Query("SELECT c FROM Company c WHERE c.bankId = :bankId AND c.digitalStatus = :status")
    List<Company> findByBankIdAndDigitalStatus(UUID bankId, Company.DigitalStatus status);

    /**
     * Finds a company by ID and bank ID (double-check ownership).
     * Defense-in-depth: ensures bank admin only accesses own bank's companies.
     *
     * @param id company UUID
     * @param bankId bank UUID
     * @return company if exists and belongs to bank
     */
    @Query("SELECT c FROM Company c WHERE c.id = :id AND c.bankId = :bankId")
    Optional<Company> findByIdAndBankId(UUID id, UUID bankId);
}