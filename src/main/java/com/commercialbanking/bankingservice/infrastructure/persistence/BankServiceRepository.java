package com.commercialbanking.bankingservice.infrastructure.persistence;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import jakarta.persistence.LockModeType;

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
 * Persistence boundary for bank-owned service definitions.
 *
 * Requirements:
 * FR-007 - Service catalog.
 * FR-036 - Bank-scoped resource isolation.
 * FR-037 - Concurrent update protection.
 *
 * All resource queries must include the bank identifier
 * resolved from the authenticated Bank Admin.
 *
 * Do not expose unrestricted findAll, findById or delete
 * operations through this repository.
 */
public interface BankServiceRepository
        extends Repository<BankService, UUID> {

    /**
     * Persists a service definition.
     *
     * The caller must establish authorization and the
     * enclosing application transaction before writing.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    BankService saveAndFlush(BankService service);

    /**
     * Retrieves a service belonging to the authorized bank.
     *
     * Foreign-bank and unknown identifiers both produce
     * an empty result.
     */
    Optional<BankService> findByIdAndBankId(
            UUID id,
            UUID bankId
    );

    /**
     * Resolves a service by its stable business code
     * within one bank.
     *
     * Used for duplicate service-code detection.
     * The database unique constraint remains the final
     * protection against concurrent duplicate creation.
     */
    Optional<BankService> findByBankIdAndServiceCode(
            UUID bankId,
            BankServiceCode serviceCode
    );

    /**
     * Retrieves administrative catalog metadata,
     * including retired definitions.
     *
     * Release 1.0 permits only five approved service
     * codes per bank.
     */
    List<BankService> findAllByBankIdOrderByServiceCodeAsc(
            UUID bankId
    );

    /**
     * Retrieves service definitions with a particular
     * lifecycle state within the authorized bank.
     *
     * ACTIVE results are candidates for provisioning,
     * not proof of effective company-user authorization.
     */
    List<BankService>
    findAllByBankIdAndStatusOrderByServiceCodeAsc(
            UUID bankId,
            BankServiceStatus status
    );

    /**
     * Checks whether the bank already has the specified
     * service code.
     *
     * This check alone cannot prevent concurrent inserts.
     */
    boolean existsByBankIdAndServiceCode(
            UUID bankId,
            BankServiceCode serviceCode
    );

    /**
     * Locks an existing service within the authorized bank.
     *
     * Used by lifecycle and provisioning transactions
     * that must prevent concurrent service retirement
     * from invalidating a checked parent state.
     *
     * A transaction must already be active.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Transactional(propagation = Propagation.MANDATORY)
    @Query("""
            SELECT s
            FROM BankService s
            WHERE s.id = :serviceId
              AND s.bankId = :bankId
            """)
    Optional<BankService> lockByIdAndBankId(
            @Param("serviceId") UUID serviceId,
            @Param("bankId") UUID bankId
    );
}