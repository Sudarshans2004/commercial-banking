package com.commercialbanking.account.domain.policy;

import com.commercialbanking.account.domain.AccountType;
import com.commercialbanking.account.domain.AccountTypeStatus;

import jakarta.persistence.OptimisticLockException;

import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * Domain policy responsible for validating account product
 * maintenance operations.
 *
 * Ensures that requested changes use the current persisted
 * product version and follow supported lifecycle transitions.
 *
 * This policy performs validation only. It does not mutate
 * entities, access repositories or manage transactions.
 *
 * Authentication and bank ownership must be established by
 * the application service before invoking this policy.
 *
 * Related requirements: FR-002, BR-002 and AT-002.
 */
@Component
public class AccountProductPolicy {

    /**
     * Validates an account product maintenance request before
     * any product attributes are modified.
     *
     * Checks the expected version before evaluating the
     * requested lifecycle transition.
     *
     * @param accountType existing bank-owned account product
     * @param requestedStatus requested status, or null for
     *                        metadata-only maintenance
     * @param expectedVersion version supplied by the caller
     *                        through the API precondition
     */
    public void validateMaintenance(
            AccountType accountType,
            AccountTypeStatus requestedStatus,
            Long expectedVersion
    ) {

        Objects.requireNonNull(
                accountType, "Account product is required"
        );

        // Reject stale maintenance requests before evaluating
        // or modifying any product attributes.
        validateCurrentVersion(accountType, expectedVersion);

        // Validate the lifecycle operation only when the
        // caller requests a status change.
        validateStatusTransition(
                accountType.getStatus(),
                requestedStatus
        );
    }

    /**
     * Verifies that the requested version matches the
     * current persisted account product version.
     *
     * Hibernate performs a separate database-level version
     * check when the actual entity modification is flushed.
     *
     * @param accountType persisted account product
     * @param expectedVersion caller's expected version
     */
    private void validateCurrentVersion(
            AccountType accountType,
            Long expectedVersion
    ) {

        // HTTP precondition handling belongs to the API layer.
        // The policy still rejects invalid internal input.
        if (expectedVersion == null || expectedVersion < 1) {
            throw new IllegalArgumentException(
                    "A valid expected product version is required"
            );
        }

        Long currentVersion = accountType.getVersion();

        // Product maintenance requires an already
        // persisted account product.
        if (currentVersion == null || currentVersion < 1) {
            throw new IllegalStateException(
                    "Account product has no valid persisted version"
            );
        }

        if (!Objects.equals(currentVersion, expectedVersion)) {
            throw new OptimisticLockException(
                    "Account product version does not match"
            );
        }
    }

    /**
     * Validates the requested product lifecycle transition.
     *
     * ACTIVE products may be retired. Existing product
     * references remain unchanged.
     *
     * Reactivation is not supported in the current
     * implementation because its business rules have
     * not yet been established.
     *
     * @param currentStatus persisted product status
     * @param requestedStatus requested status, or null
     */
    private void validateStatusTransition(
            AccountTypeStatus currentStatus,
            AccountTypeStatus requestedStatus
    ) {

        Objects.requireNonNull(
                currentStatus, "Current product status is required"
        );

        // Metadata-only maintenance does not request
        // a lifecycle transition.
        if (requestedStatus == null) {
            return;
        }

        // Requesting the existing status does not require
        // an actual lifecycle state change.
        if (currentStatus == requestedStatus) {
            return;
        }

        // Retirement is the supported lifecycle transition.
        if (currentStatus == AccountTypeStatus.ACTIVE
                && requestedStatus == AccountTypeStatus.RETIRED) {
            return;
        }

        // Reject unsupported lifecycle transitions.
        throw new AccountProductTransitionException(
                "Requested account product status transition "
                        + "is not supported"
        );
    }
}