package com.commercialbanking.audit.api;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable success audit event for maintenance of
 * an existing source bank account.
 *
 * Captures the previous and resulting account state
 * without exposing restricted source banking information.
 *
 * Related requirements:
 * FR-006 - Account classification.
 * FR-025 - Account lifecycle and history.
 * FR-028 - Restoration review.
 * FR-037 - Concurrent updates.
 * FR-038 - Audit integrity.
 */
public record BankAccountMaintainedAudit(

        UUID bankId,

        String actorRef,

        UUID accountId,

        UUID correlationId,

        Instant eventAt,

        String reason,

        AccountState before,

        AccountState after

) {

    private static final Set<String> ALLOWED_PURPOSES =
            Set.of(
                    "OPERATING",
                    "PAYROLL",
                    "RESERVE",
                    "OTHER"
            );

    private static final Set<String> ALLOWED_STATUSES =
            Set.of(
                    "ACTIVE",
                    "SUSPENDED",
                    "CLOSED"
            );

    /**
     * Validates the audit event before allowing it
     * to reach the audit persistence layer.
     */
    public BankAccountMaintainedAudit {

        Objects.requireNonNull(
                bankId,
                "Bank ID is required"
        );

        Objects.requireNonNull(
                accountId,
                "Account ID is required"
        );

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        Objects.requireNonNull(
                eventAt,
                "Event time is required"
        );

        Objects.requireNonNull(
                before,
                "Previous account state is required"
        );

        Objects.requireNonNull(
                after,
                "Resulting account state is required"
        );

        actorRef = validateText(
                actorRef,
                160,
                "Actor reference"
        );

        reason = validateText(
                reason,
                240,
                "Audit reason"
        );

        if (reason.strip().length() < 5) {

            throw new IllegalArgumentException(
                    "Audit reason must contain at least 5 characters"
            );
        }

        // Every successful maintenance command must produce
        // exactly one new persisted optimistic-lock version.
        if (after.version() - before.version() != 1) {

            throw new IllegalArgumentException(
                    "Invalid account version transition"
            );
        }

        boolean metadataChanged =
                !before.title().equals(after.title())
                        || !before.purpose().equals(after.purpose());

        boolean statusChanged =
                !before.status().equals(after.status());

        // A success audit must represent an actual mutation.
        if (!metadataChanged && !statusChanged) {

            throw new IllegalArgumentException(
                    "Account maintenance requires a state change"
            );
        }

        /*
         * Existing maintenance commands separate metadata
         * correction from lifecycle transitions.
         */
        if (metadataChanged && statusChanged) {

            throw new IllegalArgumentException(
                    "Metadata and lifecycle changes require separate commands"
            );
        }

        validateLifecycleAndEpoch(
                before,
                after,
                statusChanged
        );
    }

    /**
     * Determines the audit action from the actual
     * before/after state rather than trusting client input.
     */
    public String action() {

        if (before.status().equals(after.status())) {

            return "BANK_ACCOUNT.UPDATE";
        }

        return switch (after.status()) {

            case "SUSPENDED" ->
                    "BANK_ACCOUNT.SUSPEND";

            case "ACTIVE" ->
                    "BANK_ACCOUNT.RESTORE";

            case "CLOSED" ->
                    "BANK_ACCOUNT.CLOSE";

            default -> throw new IllegalStateException(
                    "Unsupported account maintenance action"
            );
        };
    }

    /**
     * Provides an immutable snapshot of permitted
     * account maintenance audit fields.
     *
     * Deliberately excludes:
     * - Source account reference.
     * - Owner customer reference.
     * - Account number and suffix.
     * - Authentication information.
     */
    public record AccountState(

            String title,

            String purpose,

            String status,

            long version,

            long epoch

    ) {

        public AccountState {

            title = validateText(
                    title,
                    100,
                    "Account title"
            );

            if (purpose == null
                    || !ALLOWED_PURPOSES.contains(purpose)) {

                throw new IllegalArgumentException(
                        "Invalid account purpose"
                );
            }

            if (status == null
                    || !ALLOWED_STATUSES.contains(status)) {

                throw new IllegalArgumentException(
                        "Invalid account status"
                );
            }

            if (version < 1) {

                throw new IllegalArgumentException(
                        "Invalid account version"
                );
            }

            if (epoch < 1) {

                throw new IllegalArgumentException(
                        "Invalid account epoch"
                );
            }
        }
    }

    /**
     * Verifies that the recorded lifecycle transition
     * and authorization generation are consistent.
     *
     * This is a defensive audit integrity check.
     * The BankAccount domain entity remains responsible
     * for enforcing the actual business transition.
     */
    private static void validateLifecycleAndEpoch(

            AccountState before,

            AccountState after,

            boolean statusChanged

    ) {

        if (!statusChanged) {

            // Metadata corrections never withdraw access.
            requireUnchangedEpoch(before, after);

            return;
        }

        boolean validTransition = switch (before.status()) {

            case "ACTIVE" ->
                    "SUSPENDED".equals(after.status())
                            || "CLOSED".equals(after.status());

            case "SUSPENDED" ->
                    "ACTIVE".equals(after.status())
                            || "CLOSED".equals(after.status());

            // Closure is terminal.
            case "CLOSED" -> false;

            default -> false;
        };

        if (!validTransition) {

            throw new IllegalArgumentException(
                    "Invalid account lifecycle transition"
            );
        }

        boolean withdrawal =
                "SUSPENDED".equals(after.status())
                        || "CLOSED".equals(after.status());

        if (withdrawal) {

            /*
             * Suspension and closure must advance the
             * authorization review boundary.
             */
            if (after.epoch() - before.epoch() != 1) {

                throw new IllegalArgumentException(
                        "Account withdrawal must advance epoch"
                );
            }

        } else {

            /*
             * Restoration preserves the previously advanced
             * epoch. Old assignments and grants must not
             * become effective automatically.
             */
            requireUnchangedEpoch(before, after);
        }
    }

    /**
     * Metadata correction and account restoration
     * must preserve the existing security generation.
     */
    private static void requireUnchangedEpoch(

            AccountState before,

            AccountState after

    ) {

        if (before.epoch() != after.epoch()) {

            throw new IllegalArgumentException(
                    "Account epoch must remain unchanged"
            );
        }
    }

    /**
     * Rejects invalid text and malformed Unicode before
     * the event reaches PostgreSQL.
     */
    private static String validateText(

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

        return value;
    }
}