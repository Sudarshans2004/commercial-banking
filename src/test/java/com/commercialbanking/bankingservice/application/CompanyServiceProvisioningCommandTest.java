package com.commercialbanking.bankingservice.application;

import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CompanyServiceProvisioningCommandTest {

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    /**
     * Accept a valid bank service and preserve the
     * original administrative justification.
     */
    @Test
    void shouldAcceptValidProvisioningCommand() {

        String reason =
                "Approved statements provisioning";

        var command =
                new CompanyServiceProvisioningCommand(
                        SERVICE_ID,
                        reason
                );

        assertEquals(
                SERVICE_ID,
                command.serviceId()
        );

        assertEquals(reason, command.reason());
    }

    @Test
    void shouldRejectMissingServiceId() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> new CompanyServiceProvisioningCommand(
                        null,
                        "Approved provisioning"
                )
        );
    }

    /**
     * Audit justification must be meaningful.
     */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "",
            " ",
            "abc",
            "    ab    "
    })
    void shouldRejectInvalidReason(String reason) {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> new CompanyServiceProvisioningCommand(
                        SERVICE_ID,
                        reason
                )
        );
    }

    @Test
    void shouldAcceptMaximumReasonLength() {

        String reason = "A".repeat(240);

        var command =
                new CompanyServiceProvisioningCommand(
                        SERVICE_ID,
                        reason
                );

        assertEquals(reason, command.reason());
    }

    @Test
    void shouldRejectOversizedReason() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> new CompanyServiceProvisioningCommand(
                        SERVICE_ID,
                        "A".repeat(241)
                )
        );
    }

    /**
     * PostgreSQL text fields cannot contain NUL.
     */
    @Test
    void shouldRejectNullCharacterInReason() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> new CompanyServiceProvisioningCommand(
                        SERVICE_ID,
                        "Approved\0provisioning"
                )
        );
    }

    /**
     * Reject malformed Unicode before persistence
     * and future command digest generation.
     */
    @Test
    void shouldRejectInvalidUnicode() {

        String malformedReason =
                "Approved provisioning " + '\uD800';

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> new CompanyServiceProvisioningCommand(
                        SERVICE_ID,
                        malformedReason
                )
        );
    }

    @Test
    void shouldPreserveOriginalReason() {

        String reason =
                "  Approved provisioning  ";

        var command =
                new CompanyServiceProvisioningCommand(
                        SERVICE_ID,
                        reason
                );

        assertEquals(reason, command.reason());
    }
}