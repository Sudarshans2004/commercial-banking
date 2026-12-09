
package com.commercialbanking.account.application;

import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for company account link creation commands.
 *
 * Verifies mandatory resource identifiers, business
 * justification boundaries and safe text handling.
 *
 * Ownership, authorization, lifecycle eligibility
 * and idempotency are verified separately.
 */
class CompanyAccountLinkCreateCommandTest {

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID ACCOUNT_ID =
            UUID.randomUUID();

    private static final String VALID_REASON =
            "Verified company account ownership";

    /**
     * Valid command input must be retained exactly.
     *
     * The supplied business justification must not
     * be silently changed before audit processing.
     */
    @Test
    void shouldCreateValidCommandAndPreserveReason() {

        String reason =
                "  Verified company account ownership  ";

        var command = new CompanyAccountLinkCreateCommand(

                COMPANY_ID,

                ACCOUNT_ID,

                reason
        );

        assertEquals(
                COMPANY_ID,
                command.companyId()
        );

        assertEquals(
                ACCOUNT_ID,
                command.accountId()
        );

        assertEquals(
                reason,
                command.reason()
        );
    }

    /**
     * Verify both approved reason-length boundaries.
     */
    @ParameterizedTest
    @ValueSource(ints = {5, 240})
    void shouldAcceptValidReasonLength(int length) {

        String reason = "A".repeat(length);

        var command = new CompanyAccountLinkCreateCommand(

                COMPANY_ID,

                ACCOUNT_ID,

                reason
        );

        assertEquals(
                length,
                command.reason().length()
        );
    }

    /**
     * The target company must be explicitly identified.
     */
    @Test
    void shouldRejectMissingCompanyId() {

        assertThrows(

                InvalidCompanyAccountLinkCommandException.class,

                () -> new CompanyAccountLinkCreateCommand(

                        null,

                        ACCOUNT_ID,

                        VALID_REASON
                )
        );
    }

    /**
     * Linking cannot proceed without an existing
     * source account identifier.
     */
    @Test
    void shouldRejectMissingAccountId() {

        assertThrows(

                InvalidCompanyAccountLinkCommandException.class,

                () -> new CompanyAccountLinkCreateCommand(

                        COMPANY_ID,

                        null,

                        VALID_REASON
                )
        );
    }

    /**
     * A business justification is mandatory
     * for privileged linking operations.
     */
    @Test
    void shouldRejectMissingReason() {

        assertInvalidReason(null);
    }

    /**
     * Whitespace must not be used to bypass the
     * minimum meaningful reason length.
     */
    @ParameterizedTest
    @ValueSource(strings = {

            "",

            "     ",

            "  abcd  "

    })
    void shouldRejectBlankOrShortReason(String reason) {

        assertInvalidReason(reason);
    }

    /**
     * Prevent input exceeding the database reason
     * column and existing domain length restriction.
     */
    @Test
    void shouldRejectReasonExceedingMaximumLength() {

        assertInvalidReason(
                "A".repeat(241)
        );
    }

    /**
     * PostgreSQL does not support embedded NUL
     * characters in text values.
     */
    @Test
    void shouldRejectEmbeddedNullCharacter() {

        assertInvalidReason(
                "Verified\0 ownership"
        );
    }

    /**
     * Malformed Unicode must not be silently replaced
     * while generating UTF-8 audit values or digests.
     */
    @Test
    void shouldRejectMalformedUnicode() {

        String malformedReason =
                "Verified ownership " + (char) 0xD800;

        assertInvalidReason(malformedReason);
    }

    private void assertInvalidReason(String reason) {

        assertThrows(

                InvalidCompanyAccountLinkCommandException.class,

                () -> new CompanyAccountLinkCreateCommand(

                        COMPANY_ID,

                        ACCOUNT_ID,

                        reason
                )
        );
    }
}
