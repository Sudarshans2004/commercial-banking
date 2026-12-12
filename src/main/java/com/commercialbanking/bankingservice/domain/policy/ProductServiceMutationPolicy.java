package com.commercialbanking.bankingservice.domain.policy;

import com.commercialbanking.bankingservice.domain.ProductService;

import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Optional;

/**
 * Determines whether a compatibility request should
 * create, update or preserve an existing mapping.
 *
 * FR-037 - Concurrent update protection.
 *
 * Authorization, bank ownership and parent locking
 * must be established by the enclosing application
 * transaction before invoking this policy.
 *
 * This policy does not perform database operations.
 */
@Component
public class ProductServiceMutationPolicy {

    public enum Decision {

        CREATE,

        UPDATE,

        UNCHANGED
    }

    /**
     * Evaluates the requested precondition against
     * the current bank-scoped compatibility state.
     *
     * The existing mapping must originate from a
     * trusted repository lookup within the transaction.
     */
    public Decision decide(

            ProductServicePrecondition precondition,

            Optional<ProductService> currentMapping,

            boolean requestedSupported

    ) {

        Objects.requireNonNull(
                precondition,
                "Compatibility precondition is required"
        );

        Objects.requireNonNull(
                currentMapping,
                "Compatibility lookup result is required"
        );

        /*
         * CREATE-ONLY REQUEST
         *
         * A create-only request must never overwrite
         * a mapping created by another administrator.
         */
        if (precondition.createOnly()) {

            if (currentMapping.isPresent()) {

                throw new ProductServicePreconditionFailedException();
            }

            return Decision.CREATE;
        }

        /*
         * VERSION-CHECKED UPDATE
         *
         * An update cannot silently become a creation
         * when the expected mapping does not exist.
         */
        ProductService existing = currentMapping
                .orElseThrow(
                        ProductServicePreconditionFailedException::new
                );

        Long currentVersion = existing.getVersion();

        // Persisted resources must have a valid version.
        if (currentVersion == null
                || currentVersion < 1) {

            throw new IllegalStateException(
                    "Persisted compatibility version is unavailable"
            );
        }

        /*
         * Compare versions before checking whether the
         * requested supported value is unchanged.
         *
         * Even an unchanged request must not bypass
         * a stale version precondition.
         */
        if (currentVersion.longValue()
                != precondition.expectedVersion().longValue()) {

            throw new ProductServicePreconditionFailedException();
        }

        /*
         * Proposed idempotent PUT behavior:
         *
         * Identical supported state does not require
         * another database mutation or version advance.
         */
        if (existing.isSupported() == requestedSupported) {

            return Decision.UNCHANGED;
        }

        /*
         * A changed compatibility decision requires
         * transactional persistence and auditing.
         *
         * Withdrawal additionally requires downstream
         * eligibility review invalidation.
         */
        return Decision.UPDATE;
    }
}