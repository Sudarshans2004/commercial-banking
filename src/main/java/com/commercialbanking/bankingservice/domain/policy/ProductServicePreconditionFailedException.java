package com.commercialbanking.bankingservice.domain.policy;

/**
 * Indicates that the current persisted compatibility
 * state does not satisfy the requested precondition.
 *
 * Intended HTTP mapping: 412 PRECONDITION_FAILED.
 *
 * A failed precondition must not produce a business
 * mutation or successful mutation audit.
 */
public class ProductServicePreconditionFailedException
        extends RuntimeException {

    public ProductServicePreconditionFailedException() {

        super(
                "Compatibility resource precondition failed"
        );
    }
}