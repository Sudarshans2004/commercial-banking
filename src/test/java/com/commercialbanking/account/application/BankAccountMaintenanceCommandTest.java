package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BankAccountMaintenanceCommandTest {

    private static final UUID ACCOUNT_ID =
            UUID.randomUUID();

    private static final String REASON =
            "Authorized account maintenance";

    /**
     * Valid metadata is accepted and the display title
     * is normalized before application processing.
     */
    @Test
    void shouldCreateNormalizedMetadataCommand() {

        var command =
                new BankAccountMaintenanceCommand.Metadata(
                        ACCOUNT_ID,
                        1L,
                        "  ABC Operating Account  ",
                        BankAccountPurpose.OPERATING,
                        REASON
                );

        assertEquals(ACCOUNT_ID, command.accountId());

        assertEquals(1L, command.expectedVersion());

        assertEquals(
                "ABC Operating Account",
                command.title()
        );

        assertEquals(
                BankAccountPurpose.OPERATING,
                command.purpose()
        );

        assertEquals(REASON, command.reason());
    }

    /**
     * A valid lifecycle command describes the requested
     * target state without assuming the current state.
     */
    @Test
    void shouldCreateLifecycleCommand() {

        var command =
                new BankAccountMaintenanceCommand.Lifecycle(
                        ACCOUNT_ID,
                        1L,
                        BankAccountStatus.SUSPENDED,
                        REASON
                );

        assertEquals(ACCOUNT_ID, command.accountId());

        assertEquals(1L, command.expectedVersion());

        assertEquals(
                BankAccountStatus.SUSPENDED,
                command.targetStatus()
        );
    }

    /**
     * Resource identifiers are mandatory for both
     * metadata and lifecycle maintenance.
     */
    @Test
    void shouldRejectMissingAccountId() {

        assertAll(

                () -> assertThrows(
                        InvalidBankAccountMaintenanceException.class,
                        () -> new BankAccountMaintenanceCommand.Metadata(
                                null,
                                1L,
                                "Operating Account",
                                BankAccountPurpose.OPERATING,
                                REASON
                        )
                ),

                () -> assertThrows(
                        InvalidBankAccountMaintenanceException.class,
                        () -> new BankAccountMaintenanceCommand.Lifecycle(
                                null,
                                1L,
                                BankAccountStatus.ACTIVE,
                                REASON
                        )
                )
        );
    }

    /**
     * Invalid resource versions must be rejected before
     * any database maintenance operation executes.
     */
    @ParameterizedTest
    @ValueSource(longs = {0L, -1L})
    void shouldRejectInvalidVersion(long version) {

        assertThrows(
                InvalidBankAccountMaintenanceException.class,
                () -> new BankAccountMaintenanceCommand.Lifecycle(
                        ACCOUNT_ID,
                        version,
                        BankAccountStatus.SUSPENDED,
                        REASON
                )
        );
    }

    @Test
    void shouldRejectMissingOrBlankTitle() {

        assertAll(

                () -> assertInvalidTitle(null),

                () -> assertInvalidTitle(""),

                () -> assertInvalidTitle("   ")
        );
    }

    @Test
    void shouldRejectExcessiveTitleLength() {

        assertInvalidTitle("a".repeat(101));
    }

    @Test
    void shouldRejectMissingAccountPurpose() {

        assertThrows(
                InvalidBankAccountMaintenanceException.class,
                () -> new BankAccountMaintenanceCommand.Metadata(
                        ACCOUNT_ID,
                        1L,
                        "Operating Account",
                        null,
                        REASON
                )
        );
    }

    @Test
    void shouldRejectMissingTargetStatus() {

        assertThrows(
                InvalidBankAccountMaintenanceException.class,
                () -> new BankAccountMaintenanceCommand.Lifecycle(
                        ACCOUNT_ID,
                        1L,
                        null,
                        REASON
                )
        );
    }

    /**
     * Every maintenance command requires an audit
     * justification within the permitted length.
     */
    @Test
    void shouldRejectInvalidReasons() {

        assertAll(

                () -> assertInvalidReason(null),

                () -> assertInvalidReason(""),

                () -> assertInvalidReason("    "),

                () -> assertInvalidReason("Test"),

                () -> assertInvalidReason("a".repeat(241))
        );
    }

    /**
     * Preserve the validated audit reason rather than
     * silently changing the administrator's justification.
     */
    @Test
    void shouldPreserveOriginalReason() {

        String reason =
                "  Compliance review required  ";

        var command =
                new BankAccountMaintenanceCommand.Lifecycle(
                        ACCOUNT_ID,
                        1L,
                        BankAccountStatus.SUSPENDED,
                        reason
                );

        assertEquals(reason, command.reason());
    }

    @Test
    void shouldAcceptMaximumPermittedLengths() {

        var command =
                new BankAccountMaintenanceCommand.Metadata(
                        ACCOUNT_ID,
                        1L,
                        "a".repeat(100),
                        BankAccountPurpose.OPERATING,
                        "b".repeat(240)
                );

        assertEquals(100, command.title().length());

        assertEquals(240, command.reason().length());
    }

    private void assertInvalidTitle(String title) {

        assertThrows(
                InvalidBankAccountMaintenanceException.class,
                () -> new BankAccountMaintenanceCommand.Metadata(
                        ACCOUNT_ID,
                        1L,
                        title,
                        BankAccountPurpose.OPERATING,
                        REASON
                )
        );
    }

    private void assertInvalidReason(String reason) {

        assertAll(

                () -> assertThrows(
                        InvalidBankAccountMaintenanceException.class,
                        () -> new BankAccountMaintenanceCommand.Metadata(
                                ACCOUNT_ID,
                                1L,
                                "Operating Account",
                                BankAccountPurpose.OPERATING,
                                reason
                        )
                ),

                () -> assertThrows(
                        InvalidBankAccountMaintenanceException.class,
                        () -> new BankAccountMaintenanceCommand.Lifecycle(
                                ACCOUNT_ID,
                                1L,
                                BankAccountStatus.SUSPENDED,
                                reason
                        )
                )
        );
    }
}