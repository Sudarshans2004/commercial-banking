package com.commercialbanking.account.api;

import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.infrastructure.persistence.AccountTypeRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Cross-module facade exposing trusted, locked
 * account product information.
 *
 * Requirements:
 * FR-036 - Bank isolation.
 * FR-037 - Concurrent update protection.
 *
 * Architecture Section 6.2:
 * Do not expose internal JPA entities or repositories
 * as public cross-module contracts.
 */
@Service
public class AccountProductLockFacade {

    private final AccountTypeRepository repository;

    public AccountProductLockFacade(
            AccountTypeRepository repository
    ) {

        this.repository = repository;
    }

    /**
     * Immutable snapshot containing only information
     * required for downstream parent validation.
     *
     * The underlying managed JPA entity remains
     * private to the account module.
     */
    public record LockedProduct(

            UUID id,

            UUID bankId,

            boolean active

    ) {

        public LockedProduct {

            Objects.requireNonNull(
                    id,
                    "Account product ID is required"
            );

            Objects.requireNonNull(
                    bankId,
                    "Bank ID is required"
            );
        }
    }

    /**
     * Locks a bank-owned account product inside
     * the caller's existing write transaction.
     *
     * MANDATORY prevents callers from acquiring a lock
     * in a separate short-lived transaction.
     *
     * The lock remains held until the enclosing
     * business transaction commits or rolls back.
     *
     * This internal facade does not establish administrator
     * authority. The caller must supply the trusted bank ID
     * obtained from the authorization context.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<LockedProduct> lockProduct(

            UUID bankId,

            UUID productId

    ) {

        Objects.requireNonNull(
                bankId,
                "Bank ID is required"
        );

        Objects.requireNonNull(
                productId,
                "Account product ID is required"
        );

        return repository
                .lockForLinkByIdAndBankId(
                        productId,
                        bankId
                )

                // Defence in depth: verify the loaded
                // resource matches the requested scope.
                .filter(product ->
                        bankId.equals(product.getBankId())
                                && productId.equals(product.getId())
                )

                // Do not expose the managed account entity
                // outside its owning module.
                .map(product -> new LockedProduct(
                        product.getId(),
                        product.getBankId(),
                        product.getStatus()
                                == AccountTypeStatus.ACTIVE
                ));
    }
}