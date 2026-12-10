package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;

import java.util.UUID;

/**
 * Validated internal commands for maintaining
 * existing source bank accounts.
 *
 * Requirements:
 * FR-006 - Account classification.
 * FR-025 - Account lifecycle and history.
 * FR-037 - Concurrent updates.
 * FR-038 - Audit integrity.
 *
 * Architecture:
 * A04 - Account inventory and source state.
 *
 * Bank scope and actor identity are deliberately excluded.
 * They must be resolved from authenticated Bank Admin
 * authority by the application service.
 */
public final class BankAccountMaintenanceCommand {

    private static final int MAX_TITLE_LENGTH = 100;

    private static final int MIN_REASON_LENGTH = 5;

    private static final int MAX_REASON_LENGTH = 240;

    private BankAccountMaintenanceCommand() {
    }

    /**
     * Corrects account display metadata without changing
     * source identity, ownership or lifecycle status.
     *
     * expectedVersion represents the version obtained
     * through the HTTP If-Match precondition.
     */
    public record Metadata(

            UUID accountId,

            long expectedVersion,

            String title,

            BankAccountPurpose purpose,

            String reason

    ) {

        public Metadata {

            validateCommon(
                    accountId,
                    expectedVersion,
                    reason
            );

            title = validateTitle(title);

            if (purpose == null) {

                throw invalid(
                        "Account purpose is required"
                );
            }
        }
    }

    /**
     * Requests a transition to a target source account status.
     *
     * The current account status is deliberately excluded.
     * The application service must load the actual account
     * within the authorized bank and lock its database row.
     *
     * The BankAccount domain entity determines whether
     * the requested transition is permitted.
     */
    public record Lifecycle(

            UUID accountId,

            long expectedVersion,

            BankAccountStatus targetStatus,

            String reason

    ) {

        public Lifecycle {

            validateCommon(
                    accountId,
                    expectedVersion,
                    reason
            );

            if (targetStatus == null) {

                throw invalid(
                        "Target account status is required"
                );
            }
        }
    }

    /**
     * Both maintenance operations require a resource
     * identifier, a positive version and an audit reason.
     *
     * Validating the supplied version does not mean
     * the version is current. The application service
     * must compare it with the locked database record.
     */
    private static void validateCommon(
            UUID accountId,
            long expectedVersion,
            String reason
    ) {

        if (accountId == null) {

            throw invalid(
                    "Account identifier is required"
            );
        }

        if (expectedVersion < 1) {

            throw invalid(
                    "Account version must be positive"
            );
        }

        /*
         * Require a meaningful justification.
         *
         * Validate the trimmed length, but preserve the
         * original validated reason for audit consistency.
         */
        if (reason == null
                || reason.strip().length() < MIN_REASON_LENGTH
                || reason.length() > MAX_REASON_LENGTH) {

            throw invalid(
                    "Reason must contain between 5 and 240 characters"
            );
        }
    }

    /**
     * Normalize account display titles and enforce the
     * existing BankAccount domain and database length.
     */
    private static String validateTitle(
            String title
    ) {

        if (title == null
                || title.isBlank()
                || title.length() > MAX_TITLE_LENGTH) {

            throw invalid(
                    "Account title must contain between 1 and 100 characters"
            );
        }

        return title.strip();
    }

    private static InvalidBankAccountMaintenanceException
    invalid(String message) {

        return new InvalidBankAccountMaintenanceException(
                message
        );
    }
}