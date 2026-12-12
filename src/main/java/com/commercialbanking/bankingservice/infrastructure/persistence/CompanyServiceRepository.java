package com.commercialbanking.bankingservice.infrastructure.persistence;

import com.commercialbanking.bankingservice.domain.CompanyService;
import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence boundary for bank-controlled
 * company service provisioning.
 *
 * FR-008: Unique company/service provisioning.
 * FR-036: Tenant isolation.
 * FR-037: Concurrent mutation protection.
 *
 * No unrestricted lookup or deletion operations
 * are exposed through this repository.
 */
public interface CompanyServiceRepository
        extends Repository<CompanyService, UUID> {

    /**
     * Persists provisioning changes and flushes them
     * within the application transaction.
     *
     * Database constraints and optimistic versions
     * are checked before recording success audits.
     */
    <S extends CompanyService> S saveAndFlush(S provisioning);

    /**
     * Resolves one provisioning record within its
     * exact bank and company scope.
     */
    Optional<CompanyService> findByIdAndBankIdAndCompanyId(
            UUID id,
            UUID bankId,
            UUID companyId
    );

    /**
     * Resolves the unique company/service association.
     *
     * Used when checking for duplicate provisioning.
     */
    Optional<CompanyService> findByBankIdAndCompanyIdAndServiceId(
            UUID bankId,
            UUID companyId,
            UUID serviceId
    );

    /**
     * Bounded provisioning listing.
     *
     * Filtering by tenant occurs before pagination.
     * The stable ID ordering avoids arbitrary results.
     */
    List<CompanyService> findAllByBankIdAndCompanyIdOrderByIdAsc(
            UUID bankId,
            UUID companyId,
            Pageable pageable
    );

    /**
     * Lists provisioning records matching a requested
     * lifecycle status within the authorized company.
     */
    List<CompanyService>
    findAllByBankIdAndCompanyIdAndStatusOrderByIdAsc(
            UUID bankId,
            UUID companyId,
            CompanyServiceStatus status,
            Pageable pageable
    );

    /**
     * Acquires an exclusive database row lock for
     * suspension and restoration operations.
     *
     * MANDATORY ensures that the lock belongs to an
     * existing application transaction and remains
     * held until that transaction completes.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Transactional(propagation = Propagation.MANDATORY)
    @Query("""
            SELECT provisioning
            FROM CompanyService provisioning
            WHERE provisioning.id = :id
              AND provisioning.bankId = :bankId
              AND provisioning.companyId = :companyId
            """)
    Optional<CompanyService> lockByIdAndBankIdAndCompanyId(
            @Param("id") UUID id,
            @Param("bankId") UUID bankId,
            @Param("companyId") UUID companyId
    );
    /**
     * Retrieves the next page using the last returned
     * provisioning identifier.
     *
     * Bank and company filters remain mandatory
     * on every continuation request.
     */
    List<CompanyService>
    findAllByBankIdAndCompanyIdAndIdGreaterThanOrderByIdAsc(
            UUID bankId,
            UUID companyId,
            UUID afterId,
            Pageable pageable
    );

    /**
     * Status-filtered keyset pagination.
     *
     * The cursor position must belong to the same
     * bank, company and requested status filter.
     */
    List<CompanyService>
    findAllByBankIdAndCompanyIdAndStatusAndIdGreaterThanOrderByIdAsc(
            UUID bankId,
            UUID companyId,
            CompanyServiceStatus status,
            UUID afterId,
            Pageable pageable
    );
    /**
     * Resolves the immutable parent service identifier
     * without loading the provisioning entity.
     *
     * This allows the maintenance service to acquire
     * parent locks before locking the association.
     *
     * Bank and company scope remain mandatory.
     */
    @Query("""
        SELECT provisioning.serviceId
        FROM CompanyService provisioning
        WHERE provisioning.id = :id
          AND provisioning.bankId = :bankId
          AND provisioning.companyId = :companyId
        """)
    Optional<UUID> findServiceIdByProvisioningId(
            @Param("id") UUID id,
            @Param("bankId") UUID bankId,
            @Param("companyId") UUID companyId
    );
}