package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.common.idempotency.CommandDigests;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the canonical command digest contract
 * for retry-safe bank service creation.
 *
 * Uses the production shared CommandDigests utility.
 * No mocking or external infrastructure is required.
 */
class BankServiceCreationDigestTest {

    private static final String DISPLAY_NAME =
            "Account Statements";

    private static final String REASON =
            "Approved service catalog configuration";

    private static final List<String> PERMISSIONS =
            List.of(
                    "STATEMENTS.VIEW",
                    "STATEMENTS.DOWNLOAD"
            );

    private BankServiceCreateCommand createCommand(
            String displayName,
            List<String> permissions,
            String reason
    ) {

        return new BankServiceCreateCommand(
                BankServiceCode.STATEMENTS,
                displayName,
                BankServiceScope.ACCOUNT,
                permissions,
                reason
        );
    }

    /**
     * An identical validated command must produce
     * the same 32-byte SHA-256 digest.
     */
    @Test
    void shouldProduceDeterministicSha256Digest() {

        var first = createCommand(
                DISPLAY_NAME,
                PERMISSIONS,
                REASON
        );

        var second = createCommand(
                DISPLAY_NAME,
                PERMISSIONS,
                REASON
        );

        assertEquals(32, first.bodyDigest().length);

        assertArrayEquals(
                first.bodyDigest(),
                second.bodyDigest()
        );
    }

    /**
     * Permission ordering does not change
     * the intended service configuration.
     */
    @Test
    void shouldIgnorePermissionInputOrdering() {

        var first = createCommand(
                DISPLAY_NAME,
                PERMISSIONS,
                REASON
        );

        var second = createCommand(
                DISPLAY_NAME,
                List.of(
                        "STATEMENTS.DOWNLOAD",
                        "STATEMENTS.VIEW"
                ),
                REASON
        );

        assertArrayEquals(
                first.bodyDigest(),
                second.bodyDigest()
        );
    }

    /**
     * Display-name normalization must occur before
     * digest generation and eventual persistence.
     */
    @Test
    void shouldNormalizeDisplayNameBeforeHashing() {

        var first = createCommand(
                DISPLAY_NAME,
                PERMISSIONS,
                REASON
        );

        var second = createCommand(
                "  Account Statements  ",
                PERMISSIONS,
                REASON
        );

        assertArrayEquals(
                first.bodyDigest(),
                second.bodyDigest()
        );
    }

    @Test
    void shouldChangeDigestWhenDisplayNameChanges() {

        var first = createCommand(
                DISPLAY_NAME,
                PERMISSIONS,
                REASON
        );

        var second = createCommand(
                "Monthly Statements",
                PERMISSIONS,
                REASON
        );

        assertFalse(
                Arrays.equals(
                        first.bodyDigest(),
                        second.bodyDigest()
                )
        );
    }

    /**
     * Audit justification is a meaningful
     * part of the submitted command.
     */
    @Test
    void shouldChangeDigestWhenReasonChanges() {

        var first = createCommand(
                DISPLAY_NAME,
                PERMISSIONS,
                REASON
        );

        var second = createCommand(
                DISPLAY_NAME,
                PERMISSIONS,
                "Different approved configuration"
        );

        assertFalse(
                Arrays.equals(
                        first.bodyDigest(),
                        second.bodyDigest()
                )
        );
    }

    @Test
    void shouldPreserveReasonFormattingInDigest() {

        var first = createCommand(
                DISPLAY_NAME,
                PERMISSIONS,
                REASON
        );

        var second = createCommand(
                DISPLAY_NAME,
                PERMISSIONS,
                "  " + REASON + "  "
        );

        assertFalse(
                Arrays.equals(
                        first.bodyDigest(),
                        second.bodyDigest()
                )
        );
    }

    /**
     * Different service definitions must not produce
     * the same canonical command representation.
     */
    @Test
    void shouldChangeDigestWhenServiceCodeChanges() {

        var statements = createCommand(
                DISPLAY_NAME,
                PERMISSIONS,
                REASON
        );

        var reporting = new BankServiceCreateCommand(
                BankServiceCode.REPORTING,
                DISPLAY_NAME,
                BankServiceScope.ACCOUNT,
                List.of(
                        "REPORTING.VIEW",
                        "REPORTING.DOWNLOAD"
                ),
                REASON
        );

        assertFalse(
                Arrays.equals(
                        statements.bodyDigest(),
                        reporting.bodyDigest()
                )
        );
    }

    /**
     * Protects the versioned digest format against
     * accidental field-order or schema changes.
     */
    @Test
    void shouldUseExpectedCanonicalDigestFormat() {

        var command = createCommand(
                DISPLAY_NAME,
                PERMISSIONS,
                REASON
        );

        byte[] expected = CommandDigests.bodyDigest(
                "bank-service.create.v1",
                "STATEMENTS",
                DISPLAY_NAME,
                "ACCOUNT",
                "2",
                "STATEMENTS.DOWNLOAD",
                "STATEMENTS.VIEW",
                REASON
        );

        assertArrayEquals(
                expected,
                command.bodyDigest()
        );
    }
}