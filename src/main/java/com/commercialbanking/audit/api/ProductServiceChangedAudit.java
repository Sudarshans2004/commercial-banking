package com.commercialbanking.audit.api;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable success audit evidence for a bank-owned
 * product-service compatibility decision.
 *
 * Requirements:
 * FR-009 - Compatibility management.
 * FR-028 - Restoration review.
 * FR-037 - Version protection.
 * FR-038 - Transactional audit integrity.
 *
 * Contains the compatibility transition and any resulting
 * account eligibility withdrawals.
 *
 * The audit writer must persist all associated evidence
 * within the same business transaction.
 */
public record ProductServiceChangedAudit(

        UUID bankId,

        String actorRef,

        UUID compatibilityId,

        UUID accountTypeId,

        UUID serviceId,

        UUID correlationId,

        Instant eventAt,

        String reason,

        CompatibilityState before,

        CompatibilityState after,

        List<EligibilityChange> affectedEligibility

) {

    /**
     * Captures the persisted compatibility state.
     *
     * ProductService does not contain an epoch.
     * Downstream AccountEligibility owns its review
     * invalidation generation.
     */
    public record CompatibilityState(

            boolean supported,

            long version

    ) {

        public CompatibilityState {

            if (version < 1) {

                throw new IllegalArgumentException(
                        "Compatibility version must be positive"
                );
            }
        }
    }

    /**
     * Evidence for one downstream eligibility withdrawal.
     *
     * The transition is always:
     * ELIGIBLE -> INELIGIBLE.
     *
     * Both version and epoch must advance exactly once.
     */
    public record EligibilityChange(

            UUID eligibilityId,

            UUID companyId,

            long previousVersion,

            long currentVersion,

            long previousEpoch,

            long currentEpoch

    ) {

        public EligibilityChange {

            Objects.requireNonNull(
                    eligibilityId,
                    "Eligibility ID is required"
            );

            Objects.requireNonNull(
                    companyId,
                    "Company ID is required"
            );

            requireNextGeneration(

                    previousVersion,

                    currentVersion,

                    "Eligibility version"
            );

            requireNextGeneration(

                    previousEpoch,

                    currentEpoch,

                    "Eligibility epoch"
            );
        }
    }

    /**
     * Validate the entire audit event before allowing
     * it to reach the audit persistence infrastructure.
     */
    public ProductServiceChangedAudit {

        Objects.requireNonNull(
                bankId,
                "Bank ID is required"
        );

        Objects.requireNonNull(
                compatibilityId,
                "Compatibility ID is required"
        );

        Objects.requireNonNull(
                accountTypeId,
                "Account product ID is required"
        );

        Objects.requireNonNull(
                serviceId,
                "Bank service ID is required"
        );

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        Objects.requireNonNull(
                eventAt,
                "Audit timestamp is required"
        );

        Objects.requireNonNull(
                after,
                "Resulting compatibility state is required"
        );

        validateText(
                actorRef,
                160,
                "Actor reference"
        );

        validateText(
                reason,
                240,
                "Audit reason"
        );

        // Preserve the exact validated reason.
        if (reason.strip().length() < 5) {

            throw new IllegalArgumentException(
                    "Audit reason must contain at least five characters"
            );
        }

        /*
         * Defensive copy prevents later modifications
         * to the caller's eligibility collection.
         */
        affectedEligibility = List.copyOf(
                Objects.requireNonNull(
                        affectedEligibility,
                        "Affected eligibility list is required"
                )
        );

        /*
         * CREATION:
         *
         * No previous compatibility state exists.
         * The persisted mapping must begin at version 1.
         */
        if (before == null) {

            if (after.version() != 1L) {

                throw new IllegalArgumentException(
                        "New compatibility must start at version 1"
                );
            }

        } else {

            /*
             * MAINTENANCE:
             *
             * Exactly one persisted compatibility
             * generation must be advanced.
             */
            requireNextGeneration(

                    before.version(),

                    after.version(),

                    "Compatibility version"
            );

            // Unchanged PUT requests do not represent
            // successful mutations under our proposed contract.
            if (before.supported() == after.supported()) {

                throw new IllegalArgumentException(
                        "Compatibility audit requires a state change"
                );
            }
        }

        boolean withdrawal =
                before != null
                        && before.supported()
                        && !after.supported();

        /*
         * Only true -> false compatibility withdrawal
         * may contain downstream eligibility changes.
         *
         * Restoration must never automatically restore
         * eligibility or user service grants.
         */
        if (!withdrawal
                && !affectedEligibility.isEmpty()) {

            throw new IllegalArgumentException(
                    "Eligibility changes require compatibility withdrawal"
            );
        }

        /*
         * Prevent duplicate audit evidence for the
         * same eligibility resource in one operation.
         */
        Set<UUID> uniqueEligibilityIds =
                new HashSet<>();

        for (EligibilityChange change :
                affectedEligibility) {

            if (!uniqueEligibilityIds.add(
                    change.eligibilityId()
            )) {

                throw new IllegalArgumentException(
                        "Duplicate affected eligibility record"
                );
            }
        }
    }

    /**
     * Derives the audit action from the actual persisted
     * state transition rather than accepting arbitrary
     * action strings from the caller.
     */
    public String action() {

        if (before == null) {

            return "PRODUCT_SERVICE.CREATE";
        }

        if (after.supported()) {

            return "PRODUCT_SERVICE.RESTORE";
        }

        return "PRODUCT_SERVICE.WITHDRAW";
    }

    /**
     * Each valid persisted mutation advances its
     * generation by exactly one.
     *
     * Reject invalid and overflowing generations.
     */
    private static void requireNextGeneration(

            long previous,

            long current,

            String field

    ) {

        if (previous < 1
                || current < 1
                || previous == Long.MAX_VALUE
                || current != previous + 1L) {

            throw new IllegalArgumentException(
                    field + " must advance exactly once"
            );
        }
    }

    /**
     * Validate audit text against existing database
     * constraints without altering the original value.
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
                    "Valid " + field + " is required"
            );
        }
    }
}