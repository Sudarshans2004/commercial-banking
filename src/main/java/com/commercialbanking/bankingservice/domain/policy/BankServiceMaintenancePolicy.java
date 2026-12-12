package com.commercialbanking.bankingservice.domain.policy;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import jakarta.persistence.OptimisticLockException;

import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * Validates bank service maintenance operations.
 *
 * Requirements:
 * FR-007 - Service catalog lifecycle.
 * FR-037 - Concurrent update protection.
 *
 * This policy does not mutate entities, access repositories
 * or manage database transactions.
 *
 * Authorization and bank ownership must be established
 * before invoking this policy.
 */
@Component
public class BankServiceMaintenancePolicy {

    /**
     * Validates the expected resource version and
     * requested lifecycle transition before mutation.
     */
    public void validateMaintenance(

            BankService service,

            String requestedDisplayName,

            BankServiceStatus requestedStatus,

            long expectedVersion

    ) {

        Objects.requireNonNull(
                service,
                "Bank service is required"
        );

        // Reject invalid internal version arguments.
        // Missing HTTP If-Match is handled separately
        // by the existing ResourceVersionHeaders utility.
        // Reject invalid internal version arguments.
        if (expectedVersion < 1) {

            throw new IllegalArgumentException(
                    "Expected service version must be positive"
            );
        }
        Long currentVersion = service.getVersion();

        // Maintenance is permitted only for an
        // existing persisted service definition.
        if (currentVersion == null
                || currentVersion < 1) {

            throw new IllegalStateException(
                    "Persisted service version is unavailable"
            );
        }

        // Compare the client's version against the
        // current persisted resource version.
        //
        // A stale request must not mutate the entity.
        if (currentVersion.longValue() != expectedVersion) {

            throw new OptimisticLockException(
                    "Bank service version is stale"
            );
        }

        // Retirement is terminal under the existing
        // service lifecycle design.
        if (service.getStatus() != BankServiceStatus.ACTIVE) {

            throw new BankServiceTransitionException(
                    "Retired services cannot be maintained"
            );
        }

        // Only retirement is a permitted change
        // from the ACTIVE lifecycle state.
        if (requestedStatus != null
                && requestedStatus != service.getStatus()
                && requestedStatus != BankServiceStatus.RETIRED) {

            throw new BankServiceTransitionException(
                    "Unsupported bank service transition"
            );
        }

        boolean nameChanged =
                requestedDisplayName != null
                        && !requestedDisplayName.equals(
                        service.getDisplayName()
                );

        boolean statusChanged =
                requestedStatus != null
                        && requestedStatus != service.getStatus();

        // Do not increment the version or produce a
        // successful mutation audit for a no-op request.
        if (!nameChanged && !statusChanged) {

            throw new BankServiceNoChangeException(
                    "No service changes requested"
            );
        }
    }
}