package com.commercialbanking.bankingservice.domain.policy;

import com.commercialbanking.bankingservice.application.CompanyServiceNoChangeException;

import com.commercialbanking.bankingservice.domain.CompanyService;
import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;

import jakarta.persistence.OptimisticLockException;

import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * Validates company service lifecycle maintenance.
 *
 * FR-027: Company service withdrawal.
 * FR-028: Restoration review.
 * FR-037: Optimistic concurrency protection.
 *
 * This policy does not perform persistence or authorization.
 * The application service must validate bank/company scope
 * and acquire the required locks before invoking it.
 */
@Component
public class CompanyServiceMaintenancePolicy {

    /**
     * Validate the expected resource version and transition
     * before changing the managed provisioning entity.
     */
    public void validateTransition(

            CompanyService current,

            CompanyServiceStatus requestedStatus,

            long expectedVersion

    ) {

        Objects.requireNonNull(
                current,
                "Current provisioning is required"
        );

        if (requestedStatus == null) {

            throw new IllegalArgumentException(
                    "Requested provisioning status is required"
            );
        }

        if (expectedVersion < 1L) {

            throw new IllegalArgumentException(
                    "Expected provisioning version must be positive"
            );
        }

        /*
         * Fail closed if the persisted generation is
         * inconsistent with the database contract.
         */
        Long currentVersion = current.getVersion();

        if (currentVersion == null
                || currentVersion < 1L
                || current.getEpoch() < 1L) {

            throw new IllegalStateException(
                    "Invalid persisted provisioning generation"
            );
        }

        /*
         * Compare versions before checking the lifecycle.
         *
         * A stale command must never overwrite another
         * administrator's committed decision.
         */
        if (currentVersion.longValue() != expectedVersion) {

            throw new OptimisticLockException(
                    "Company service version has changed"
            );
        }

        CompanyServiceStatus currentStatus =
                current.getStatus();

        if (currentStatus == null) {

            throw new IllegalStateException(
                    "Invalid persisted provisioning status"
            );
        }

        /*
         * Do not generate a new version, epoch or success
         * audit for an unchanged lifecycle request.
         */
        if (currentStatus == requestedStatus) {

            throw new CompanyServiceNoChangeException(
                    "No company service changes requested"
            );
        }

        boolean suspension =
                currentStatus == CompanyServiceStatus.ENABLED
                        && requestedStatus
                        == CompanyServiceStatus.SUSPENDED;

        boolean restoration =
                currentStatus == CompanyServiceStatus.SUSPENDED
                        && requestedStatus
                        == CompanyServiceStatus.ENABLED;

        if (!suspension && !restoration) {

            throw new IllegalStateException(
                    "Unsupported company service transition"
            );
        }

        /*
         * The application service must independently
         * validate active parent prerequisites before
         * restoring the provisioning association.
         */
    }
}