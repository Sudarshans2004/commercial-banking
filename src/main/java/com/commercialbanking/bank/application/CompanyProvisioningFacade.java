package com.commercialbanking.bank.application;

import com.commercialbanking.bank.infrastructure.persistence.CompanyRepository;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Cross-module access to company provisioning information.
 *
 * Exposes an immutable company snapshot instead of
 * exposing the managed Company JPA entity.
 *
 * FR-008: Company service provisioning.
 * FR-036: Bank ownership.
 * FR-037: Concurrent mutation protection.
 */
@Component
public class CompanyProvisioningFacade {

    private final CompanyRepository companyRepository;

    public CompanyProvisioningFacade(
            CompanyRepository companyRepository
    ) {
        this.companyRepository = companyRepository;
    }


    /**
     * Read-only company ownership verification.
     *
     * Missing and foreign-bank companies are
     * deliberately indistinguishable.
     *
     * The listing service owns the read transaction.
     */
    @Transactional(
            readOnly = true,
            propagation = Propagation.MANDATORY
    )
    public boolean existsCompany(
            UUID bankId,
            UUID companyId
    ) {

        Objects.requireNonNull(bankId, "Bank ID is required");

        Objects.requireNonNull(
                companyId,
                "Company ID is required"
        );

        return companyRepository.existsByIdAndBankId(
                companyId,
                bankId
        );
    }

    /**
     * Locks the company inside the caller's transaction.
     *
     * The authorized bank ID must originate from
     * trusted Bank Admin authorization.
     *
     * The lock remains held until the caller's
     * transaction commits or rolls back.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<CompanySnapshot> lockCompany(
            UUID bankId,
            UUID companyId
    ) {

        Objects.requireNonNull(bankId, "Bank ID is required");

        Objects.requireNonNull(
                companyId,
                "Company ID is required"
        );

        /*
         * Reuse the existing tenant-scoped pessimistic lock.
         *
         * Missing and foreign-bank companies both
         * produce an empty result.
         */
        return companyRepository
                .lockByIdAndBankId(companyId, bankId)
                .map(company -> new CompanySnapshot(
                        company.getId(),
                        company.getBankId(),
                        company.getDigitalStatus().name()
                ));
    }

    /**
     * Only information required for company provisioning.
     *
     * Contact information, addresses and customer
     * references are deliberately not exposed.
     */
    public record CompanySnapshot(
            UUID id,
            UUID bankId,
            String digitalStatus
    ) {

        public CompanySnapshot {

            Objects.requireNonNull(id);

            Objects.requireNonNull(bankId);

            Objects.requireNonNull(digitalStatus);
        }
    }

}