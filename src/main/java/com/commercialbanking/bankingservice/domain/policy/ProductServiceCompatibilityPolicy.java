package com.commercialbanking.bankingservice.domain.policy;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.UUID;

import static com.commercialbanking.bankingservice.domain.policy
        .ProductServicePolicyException.Reason.*;

/**
 * Validates bank-owned product-service compatibility decisions.
 *
 * Requirements:
 * FR-009 - Compatibility prerequisites.
 * FR-036 - Bank isolation.
 * FR-037 - Current parent validation.
 *
 * This policy does not perform repository operations,
 * mutate entities or grant effective user access.
 */
@Component
public class ProductServiceCompatibilityPolicy {

    /**
     * Minimal trusted account product information.
     *
     * Avoid coupling this banking service policy directly
     * to the account module's internal JPA entity.
     *
     * The application layer must construct this snapshot
     * from a server-loaded and appropriately locked product.
     *
     * Never deserialize this snapshot from client input.
     */
    public record ProductParent(

            UUID id,

            UUID bankId,

            boolean active

    ) {

        public ProductParent {

            Objects.requireNonNull(
                    id,
                    "Account product ID is required"
            );

            Objects.requireNonNull(
                    bankId,
                    "Product bank ID is required"
            );
        }
    }

    /**
     * Validates the parent resources for a compatibility
     * decision before any mapping is created or updated.
     *
     * The authorized bank ID must originate from
     * authenticated Bank Admin authority.
     *
     * Parent resources must be obtained from trusted
     * persistence lookups within the write transaction.
     */
    public void validateCompatibility(

            UUID authorizedBankId,

            UUID requestedProductId,

            UUID requestedServiceId,

            ProductParent product,

            BankService service,

            boolean requestedSupported

    ) {

        Objects.requireNonNull(
                authorizedBankId,
                "Authorized bank ID is required"
        );

        Objects.requireNonNull(
                requestedProductId,
                "Requested product ID is required"
        );

        Objects.requireNonNull(
                requestedServiceId,
                "Requested service ID is required"
        );

        /*
         * FR-036:
         *
         * Missing resources and foreign-bank resources
         * must produce the same policy failure.
         *
         * Validate ownership before examining lifecycle
         * status to prevent disclosure of foreign state.
         */
        if (product == null
                || service == null
                || !authorizedBankId.equals(
                product.bankId()
        )
                || !authorizedBankId.equals(
                service.getBankId()
        )
                || !requestedProductId.equals(
                product.id()
        )
                || !requestedServiceId.equals(
                service.getId()
        )) {

            throw new ProductServicePolicyException(
                    RESOURCE_NOT_FOUND
            );
        }

        /*
         * Account product compatibility applies only
         * to account-scoped banking services.
         *
         * COMPANY scope is reserved for a separate
         * extension path under the current architecture.
         */
        if (service.getScope()
                != BankServiceScope.ACCOUNT) {

            throw new ProductServicePolicyException(
                    UNSUPPORTED_SCOPE
            );
        }

        /*
         * Enabling or restoring compatibility requires
         * active product and service definitions.
         *
         * Retirement must never be bypassed through a
         * product-service compatibility configuration.
         */
        if (requestedSupported
                && (!product.active()
                || service.getStatus()
                != BankServiceStatus.ACTIVE)) {

            throw new ProductServicePolicyException(
                    INACTIVE_PARENT
            );
        }

        /*
         * A restrictive compatibility decision may
         * pass this parent validation even when a parent
         * has been retired.
         *
         * The application layer must separately validate
         * mapping existence, requested version and
         * downstream review invalidation.
         *
         * Passing this policy alone does not authorize
         * a compatibility mutation or effective access.
         */
    }
}