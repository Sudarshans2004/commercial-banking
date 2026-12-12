package com.commercialbanking.audit.api;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable audit evidence for successful bank service
 * metadata maintenance or retirement.
 *
 * Requirements: FR-007, FR-037 and FR-038.
 *
 * The previous and resulting states are captured
 * from the persisted service by the application service.
 */
public record BankServiceMaintainedAudit(

        UUID bankId,

        String actorRef,

        UUID serviceId,

        UUID correlationId,

        Instant eventAt,

        String reason,

        ServiceState before,

        ServiceState after

) {

    public BankServiceMaintainedAudit {

        Objects.requireNonNull(bankId, "Bank ID is required");

        Objects.requireNonNull(serviceId, "Service ID is required");

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        Objects.requireNonNull(
                eventAt,
                "Event timestamp is required"
        );

        Objects.requireNonNull(before, "Previous state is required");

        Objects.requireNonNull(after, "Resulting state is required");

        validateText(actorRef, 160, "Actor reference");

        validateText(reason, 240, "Maintenance reason");

        if (reason.strip().length() < 5) {

            throw new IllegalArgumentException(
                    "Invalid maintenance reason"
            );
        }

        // Maintenance is permitted only from an ACTIVE
        // service under the current terminal lifecycle policy.
        if (!"ACTIVE".equals(before.status())) {

            throw new IllegalArgumentException(
                    "Invalid previous service status"
            );
        }

        // One successful maintenance operation must
        // advance the persisted version exactly once.
        if (after.version() <= before.version()
                || after.version() - before.version() != 1L) {

            throw new IllegalArgumentException(
                    "Invalid service version advancement"
            );
        }

        boolean retired = "RETIRED".equals(after.status());

        if (retired) {

            // Retirement withdraws operational availability.
            // Advance the security review epoch exactly once.
            if (after.epoch() <= before.epoch()
                    || after.epoch() - before.epoch() != 1L) {

                throw new IllegalArgumentException(
                        "Retirement must advance the service epoch"
                );
            }

        } else {

            // Metadata-only changes must not invalidate
            // existing authorization review generations.
            if (after.epoch() != before.epoch()) {

                throw new IllegalArgumentException(
                        "Metadata changes must preserve the epoch"
                );
            }

            // A no-op must not generate success audit evidence.
            if (before.displayName().equals(after.displayName())) {

                throw new IllegalArgumentException(
                        "No service maintenance change detected"
                );
            }
        }
    }

    /**
     * Derives the audit action from the actual state transition.
     *
     * Never accept the action identifier from HTTP input.
     */
    public String action() {

        return "RETIRED".equals(after.status())

                ? "BANK_SERVICE.RETIRE"

                : "BANK_SERVICE.UPDATE";
    }

    /**
     * Immutable and explicitly permitted service state.
     *
     * No JPA entities or sensitive security credentials
     * are exposed through the public audit contract.
     */
    public record ServiceState(

            String displayName,

            String status,

            long version,

            long epoch

    ) {

        public ServiceState {

            validateText(
                    displayName,
                    90,
                    "Service display name"
            );

            if (!"ACTIVE".equals(status)
                    && !"RETIRED".equals(status)) {

                throw new IllegalArgumentException(
                        "Invalid service status"
                );
            }

            if (version < 1L || epoch < 1L) {

                throw new IllegalArgumentException(
                        "Invalid service generation"
                );
            }
        }
    }

    /**
     * Validates text before PostgreSQL persistence.
     */
    private static void validateText(
            String value,
            int maxLength,
            String field
    ) {

        if (value == null
                || value.isBlank()
                || value.length() > maxLength
                || value.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(value)) {

            throw new IllegalArgumentException(
                    field + " is invalid"
            );
        }
    }
}