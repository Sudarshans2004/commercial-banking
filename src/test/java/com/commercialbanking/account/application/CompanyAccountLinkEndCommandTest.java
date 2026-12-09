package com.commercialbanking.account.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CompanyAccountLinkEndCommandTest {

    private static final UUID COMPANY_ID = UUID.randomUUID();
    private static final UUID LINK_ID = UUID.randomUUID();

    private static final String REASON =
            "Company requested digital account withdrawal";

    @Test
    void shouldAcceptValidCommandAndPreserveReason() {

        String reason = "  " + REASON + "  ";

        var command = new CompanyAccountLinkEndCommand(
                COMPANY_ID, LINK_ID, 1L, reason
        );

        assertEquals(COMPANY_ID, command.companyId());
        assertEquals(LINK_ID, command.linkId());
        assertEquals(1L, command.expectedVersion());
        assertEquals(reason, command.reason());
    }

    @Test
    void shouldRejectMissingCompanyId() {

        assertThrows(
                InvalidCompanyAccountLinkCommandException.class,
                () -> new CompanyAccountLinkEndCommand(
                        null, LINK_ID, 1L, REASON
                )
        );
    }

    @Test
    void shouldRejectMissingLinkId() {

        assertThrows(
                InvalidCompanyAccountLinkCommandException.class,
                () -> new CompanyAccountLinkEndCommand(
                        COMPANY_ID, null, 1L, REASON
                )
        );
    }

    @ParameterizedTest
    @ValueSource(longs = {-1L, 0L})
    void shouldRejectInvalidVersion(long version) {

        assertThrows(
                InvalidCompanyAccountLinkCommandException.class,
                () -> new CompanyAccountLinkEndCommand(
                        COMPANY_ID, LINK_ID, version, REASON
                )
        );
    }

    @Test
    void shouldRejectInvalidReasons() {

        assertInvalidReason(null);
        assertInvalidReason("");
        assertInvalidReason("     ");
        assertInvalidReason("abcd");
        assertInvalidReason("A".repeat(241));
    }

    @Test
    void shouldRejectUnsupportedText() {

        assertInvalidReason("Invalid\0 reason");
        assertInvalidReason("Invalid reason " + (char) 0xD800);
    }

    @Test
    void shouldAcceptReasonLengthBoundaries() {

        assertDoesNotThrow(
                () -> command("A".repeat(5))
        );

        assertDoesNotThrow(
                () -> command("A".repeat(240))
        );
    }

    private void assertInvalidReason(String reason) {

        assertThrows(
                InvalidCompanyAccountLinkCommandException.class,
                () -> command(reason)
        );
    }

    private CompanyAccountLinkEndCommand command(String reason) {

        return new CompanyAccountLinkEndCommand(
                COMPANY_ID, LINK_ID, 1L, reason
        );
    }
}