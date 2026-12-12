package com.commercialbanking.bankingservice.application;

import com.commercialbanking.account.api.AccountProductLockFacade;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.ProductService;

import com.commercialbanking.bankingservice.domain.policy.ProductServiceCompatibilityPolicy;
import com.commercialbanking.bankingservice.domain.policy.ProductServiceCompatibilityPolicy.ProductParent;
import com.commercialbanking.bankingservice.domain.policy.ProductServicePolicyException;

import com.commercialbanking.bankingservice.infrastructure.persistence.BankServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.ProductServiceRepository;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static com.commercialbanking.bankingservice.domain.policy
        .ProductServicePolicyException.Reason.RESOURCE_NOT_FOUND;

/**
 * Acquires and validates compatibility parent resources
 * within an existing write transaction.
 *
 * Requirements:
 * FR-009 - Product-service compatibility.
 * FR-036 - Bank isolation.
 * FR-037 - Concurrent parent-state validation.
 *
 * Lock acquisition order for compatibility operations:
 *
 * 1. Account product.
 * 2. Bank service.
 * 3. Existing product-service mapping.
 *
 * This component does not perform mutations or commit
 * transactions.
 */
@Component
public class ProductServiceParentLocker {

    private final AccountProductLockFacade productFacade;

    private final BankServiceRepository serviceRepository;

    private final ProductServiceRepository compatibilityRepository;

    private final ProductServiceCompatibilityPolicy compatibilityPolicy;

    public ProductServiceParentLocker(

            AccountProductLockFacade productFacade,

            BankServiceRepository serviceRepository,

            ProductServiceRepository compatibilityRepository,

            ProductServiceCompatibilityPolicy compatibilityPolicy

    ) {

        this.productFacade = productFacade;

        this.serviceRepository = serviceRepository;

        this.compatibilityRepository = compatibilityRepository;

        this.compatibilityPolicy = compatibilityPolicy;
    }

    /**
     * Locks the required parent resources, validates
     * their current state and retrieves the existing
     * compatibility mapping if present.
     *
     * Current administrator write authority must be
     * established by the caller before invoking this method.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ProductService> lockAndValidate(

            UUID authorizedBankId,

            UUID productId,

            UUID serviceId,

            boolean requestedSupported

    ) {

        Objects.requireNonNull(
                authorizedBankId,
                "Authorized bank ID is required"
        );

        Objects.requireNonNull(
                productId,
                "Account product ID is required"
        );

        Objects.requireNonNull(
                serviceId,
                "Bank service ID is required"
        );

        /*
         * Lock the account product first.
         *
         * Even when the compatibility mapping does not
         * yet exist, this parent row provides a common
         * serialization point for competing creations.
         */
        var lockedProduct = productFacade
                .lockProduct(
                        authorizedBankId,
                        productId
                )
                .orElseThrow(
                        ProductServiceParentLocker::resourceNotFound
                );

        /*
         * Lock the bank service second.
         *
         * Prevent a concurrent service retirement from
         * changing the validated service state before
         * the current transaction finishes.
         */
        BankService service = serviceRepository
                .lockByIdAndBankId(
                        serviceId,
                        authorizedBankId
                )
                .orElseThrow(
                        ProductServiceParentLocker::resourceNotFound
                );

        /*
         * Convert the account module's trusted snapshot
         * into the compatibility policy's input model.
         */
        ProductParent product = new ProductParent(

                lockedProduct.id(),

                lockedProduct.bankId(),

                lockedProduct.active()
        );

        /*
         * Revalidate bank ownership, parent identity,
         * scope and lifecycle using the locked state.
         */
        compatibilityPolicy.validateCompatibility(

                authorizedBankId,

                productId,

                serviceId,

                product,

                service,

                requestedSupported
        );

        /*
         * Lock the compatibility mapping only after
         * the required parent resources are locked.
         *
         * An absent mapping remains Optional.empty().
         * The mutation policy decides whether creation
         * is permitted by the supplied precondition.
         */
        Optional<ProductService> current =
                compatibilityRepository.lockByPair(

                        authorizedBankId,

                        productId,

                        serviceId
                );

        /*
         * Defence in depth against unexpected repository
         * results. Never mutate a mismatched mapping.
         */
        current.ifPresent(mapping -> {

            if (!authorizedBankId.equals(mapping.getBankId())
                    || !productId.equals(mapping.getAccountTypeId())
                    || !serviceId.equals(mapping.getServiceId())) {

                throw resourceNotFound();
            }
        });

        return current;
    }

    /**
     * Missing and foreign-bank resources deliberately
     * share the same safe failure classification.
     */
    private static ProductServicePolicyException
    resourceNotFound() {

        return new ProductServicePolicyException(
                RESOURCE_NOT_FOUND
        );
    }
}