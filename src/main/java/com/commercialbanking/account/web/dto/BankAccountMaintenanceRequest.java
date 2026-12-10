package com.commercialbanking.account.web.dto;

import com.commercialbanking.account.application.BankAccountMaintenanceCommand;
import com.commercialbanking.account.application.InvalidBankAccountMaintenanceException;

import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;

import java.util.UUID;

/**
 * External request contract for maintaining an existing
 * source bank account.
 *
 * Supports two mutually exclusive operations:
 * 1. Metadata correction.
 * 2. Source account lifecycle transition.
 *
 * Account identity comes from the URL.
 * Expected version comes from the If-Match header.
 * Bank and administrator identity come from authentication.
 *
 * Related requirements:
 * FR-006, FR-025, FR-036, FR-037 and FR-038.
 *
 * Architecture: A04.
 */
public record BankAccountMaintenanceRequest(

        String title,

        String purpose,

        String status,

        String reason

) {

    /**
     * Determines the requested maintenance operation
     * after validating its field combination.
     *
     * Actual account state and authorization checks
     * remain the application service's responsibility.
     */
    public boolean isLifecycleChange() {

        validateShape();

        return status != null;
    }

    /**
     * Converts the external metadata request into
     * the existing validated application command.
     *
     * Reuses command validation instead of duplicating
     * title, reason and version constraints.
     */
    public BankAccountMaintenanceCommand.Metadata toMetadata(

            UUID accountId,

            long expectedVersion

    ) {

        if (isLifecycleChange()) {

            throw invalid(
                    "Lifecycle request cannot be used "
                            + "for metadata maintenance"
            );
        }

        return new BankAccountMaintenanceCommand.Metadata(

                accountId,

                expectedVersion,

                title,

                parsePurpose(),

                reason
        );
    }

    /**
     * Converts the external lifecycle request into
     * the existing validated application command.
     *
     * The requested status is not proof that the
     * transition is allowed.
     *
     * The service must validate the current locked
     * database state before changing the account.
     */
    public BankAccountMaintenanceCommand.Lifecycle toLifecycle(

            UUID accountId,

            long expectedVersion

    ) {

        if (!isLifecycleChange()) {

            throw invalid(
                    "Metadata request cannot be used "
                            + "for lifecycle maintenance"
            );
        }

        return new BankAccountMaintenanceCommand.Lifecycle(

                accountId,

                expectedVersion,

                parseStatus(),

                reason
        );
    }

    /**
     * Prevents ambiguous requests from combining
     * metadata correction and lifecycle changes.
     *
     * A metadata command requires both title and purpose.
     * A lifecycle command requires the target status.
     */
    private void validateShape() {

        boolean metadataRequested =
                title != null || purpose != null;

        boolean lifecycleRequested =
                status != null;

        if (!metadataRequested && !lifecycleRequested) {

            throw invalid(
                    "At least one account maintenance "
                            + "operation is required"
            );
        }

        if (metadataRequested && lifecycleRequested) {

            throw invalid(
                    "Metadata and lifecycle changes "
                            + "require separate requests"
            );
        }

        if (metadataRequested
                && (title == null || purpose == null)) {

            throw invalid(
                    "Account title and purpose are required "
                            + "for metadata maintenance"
            );
        }
    }

    /**
     * Accepts only the existing domain purpose codes.
     *
     * Does not introduce additional account categories
     * or silently convert unsupported values.
     */
    private BankAccountPurpose parsePurpose() {

        try {

            return BankAccountPurpose.valueOf(purpose);

        } catch (IllegalArgumentException exception) {

            // Do not expose the raw invalid client value.
            throw invalid("Invalid account purpose");
        }
    }

    /**
     * Accepts only existing source account status codes.
     *
     * Invalid status values are rejected before reaching
     * the transactional application service.
     */
    private BankAccountStatus parseStatus() {

        try {

            return BankAccountStatus.valueOf(status);

        } catch (IllegalArgumentException exception) {

            throw invalid("Invalid account status");
        }
    }

    private static InvalidBankAccountMaintenanceException invalid(
            String message
    ) {

        return new InvalidBankAccountMaintenanceException(
                message
        );
    }
}