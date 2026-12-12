package com.commercialbanking.bankingservice.infrastructure.persistence;

import com.commercialbanking.bankingservice.domain.ProductService;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Persistence operations for bank-owned product-service
 * compatibility mappings.
 *
 * Requirements:
 * FR-009 - Compatibility prerequisites.
 * FR-036 - Bank isolation.
 * FR-037 - Concurrent update protection.
 *
 * Deliberately excludes unrestricted findAll(), findById()
 * and physical deletion operations.
 */
public interface ProductServiceRepository
        extends Repository<ProductService, UUID> {

    /**
     * Persists a compatibility decision within an existing
     * business transaction.
     *
     * Flushing exposes database constraint violations
     * and the resulting version before audit creation.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    <S extends ProductService> S saveAndFlush(S compatibility);

    /**
     * Retrieves the exact bank-owned compatibility mapping.
     *
     * Bank identity must originate from the authenticated
     * administrator's trusted authorization context.
     */
    Optional<ProductService>
    findByBankIdAndAccountTypeIdAndServiceId(
            UUID bankId,
            UUID accountTypeId,
            UUID serviceId
    );

    /**
     * Checks the stored compatibility prerequisite.
     *
     * Missing mappings and supported=false both return false.
     *
     * This method does not independently establish
     * effective user authorization.
     */
    boolean existsByBankIdAndAccountTypeIdAndServiceIdAndSupportedTrue(
            UUID bankId,
            UUID accountTypeId,
            UUID serviceId
    );

    /**
     * Locks an existing compatibility mapping before
     * validating its version and applying a mutation.
     *
     * The enclosing transaction retains the lock
     * until commit or rollback.
     *
     * An absent mapping cannot be protected by this
     * row lock. Concurrent first creation requires
     * additional coordination and uniqueness enforcement.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Transactional(propagation = Propagation.MANDATORY)
    @Query("""
            SELECT compatibility
            FROM ProductService compatibility
            WHERE compatibility.bankId = :bankId
              AND compatibility.accountTypeId = :accountTypeId
              AND compatibility.serviceId = :serviceId
            """)
    Optional<ProductService> lockByPair(

            @Param("bankId")
            UUID bankId,

            @Param("accountTypeId")
            UUID accountTypeId,

            @Param("serviceId")
            UUID serviceId
    );
}