package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;

import java.util.Objects;
import java.util.UUID;

/**
 * Immutable result of successful company service
 * suspension or restoration.
 *
 * Represents the actual resulting persisted state.
 * No JPA entity is exposed to the controller.
 */
public record CompanyServiceMaintenanceResult(

        UUID id,

        UUID companyId,

        UUID serviceId,

        CompanyServiceStatus status,

        long version,

        long epoch

) {

    public CompanyServiceMaintenanceResult {

        Objects.requireNonNull(id, "Provisioning ID is required");

        Objects.requireNonNull(companyId, "Company ID is required");

        Objects.requireNonNull(serviceId, "Service ID is required");

        Objects.requireNonNull(status, "Provisioning status is required");

        if (version < 1L || epoch < 1L) {

            throw new IllegalArgumentException(
                    "Invalid provisioning generation"
            );
        }
    }
}