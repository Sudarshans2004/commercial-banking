package com.commercialbanking.audit.api;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable success audit evidence for company service
 * suspension and restoration.
 *
 * FR-027, FR-028, FR-037 and FR-038.
 *
 * The application service captures the before and after
 * states from the actual persisted association.
 */
public record CompanyServiceMaintainedAudit(

        UUID bankId,

        UUID companyId,

        String actorRef,

        UUID companyServiceId,

        UUID serviceId,

        UUID correlationId,

        Instant eventAt,

        String reason,

        ServiceState before,

        ServiceState after

) {

    public CompanyServiceMaintainedAudit {

        Objects.requireNonNull(bankId, "Bank ID is required");

        Objects.requireNonNull(companyId, "Company ID is required");

        Objects.requireNonNull(
                companyServiceId,
                "Provisioning ID is required"
        );

        Objects.requireNonNull(serviceId, "Service ID is required");

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        Objects.requireNonNull(eventAt, "Event time is required");

        Objects.requireNonNull(before, "Previous state is required");

        Objects.requireNonNull(after, "Resulting state is required");

        validateText(actorRef, 160, "Actor reference");

        validateText(reason, 240, "Maintenance reason");

        if (reason.strip().length() < 5) {

            throw new IllegalArgumentException(
                    "Invalid maintenance reason"
            );
        }

        /*
         * One successful lifecycle mutation advances
         * the persisted optimistic version exactly once.
         */
        if (after.version() <= before.version()
                || after.version() - before.version() != 1L) {

            throw new IllegalArgumentException(
                    "Invalid provisioning version advancement"
            );
        }

        boolean suspension =
                "ENABLED".equals(before.status())
                        && "SUSPENDED".equals(after.status());

        boolean restoration =
                "SUSPENDED".equals(before.status())
                        && "ENABLED".equals(after.status());

        if (!suspension && !restoration) {

            throw new IllegalArgumentException(
                    "Invalid provisioning audit transition"
            );
        }

        /*
         * Suspension invalidates previously reviewed
         * grants by advancing the parent generation.
         */
        if (suspension) {

            if (after.epoch() <= before.epoch()
                    || after.epoch() - before.epoch() != 1L) {

                throw new IllegalArgumentException(
                        "Suspension must advance the provisioning epoch"
                );
            }

        } else {

            /*
             * Restoration retains the advanced epoch.
             * Never reset previously withdrawn generations.
             */
            if (after.epoch() != before.epoch()) {

                throw new IllegalArgumentException(
                        "Restoration must preserve the provisioning epoch"
                );
            }
        }
    }

    /**
     * Derive the audit action from the verified transition,
     * never from external request data.
     */
    public String action() {

        return "SUSPENDED".equals(after.status())
                ? "COMPANY_SERVICE.SUSPEND"
                : "COMPANY_SERVICE.RESTORE";
    }

    /**
     * Restricted lifecycle state.
     *
     * No JPA entities or sensitive credentials are exposed
     * through the audit module contract.
     */
    public record ServiceState(

            String status,

            long version,

            long epoch

    ) {

        public ServiceState {

            if (!"ENABLED".equals(status)
                    && !"SUSPENDED".equals(status)) {

                throw new IllegalArgumentException(
                        "Invalid provisioning status"
                );
            }

            if (version < 1L || epoch < 1L) {

                throw new IllegalArgumentException(
                        "Invalid provisioning generation"
                );
            }
        }
    }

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