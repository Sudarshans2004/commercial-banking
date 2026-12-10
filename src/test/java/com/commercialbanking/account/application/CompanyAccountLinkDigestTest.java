
package com.commercialbanking.account.application;

import com.commercialbanking.common.idempotency.CommandDigests;

import org.junit.jupiter.api.Test;

import java.security.MessageDigest;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the canonical request representation used
 * for retry-safe company account link creation.
 *
 * Every business-relevant field must participate
 * in the digest so a changed request cannot be
 * mistaken for an identical retry.
 */
class CompanyAccountLinkDigestTest {

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID ACCOUNT_ID =
            UUID.randomUUID();

    private static final String REASON =
            "Verified account ownership";

    /**
     * SHA-256 must produce a 32-byte binary digest.
     */
    @Test
    void shouldGenerateSha256Digest() {

        byte[] digest = CompanyAccountLinkDigest.compute(
                command()
        );

        assertEquals(32, digest.length);
    }

    /**
     * Independently constructed identical commands
     * must generate identical digests.
     */
    @Test
    void shouldGenerateSameDigestForIdenticalCommands() {

        byte[] first = CompanyAccountLinkDigest.compute(
                command()
        );

        byte[] second = CompanyAccountLinkDigest.compute(
                command()
        );

        assertArrayEquals(first, second);
    }

    /**
     * The company identifier originates from the URL.
     *
     * Changing the requested company must change
     * the canonical command digest.
     */
    @Test
    void shouldChangeDigestWhenCompanyChanges() {

        var changedCommand =
                new CompanyAccountLinkCreateCommand(

                        UUID.randomUUID(),

                        ACCOUNT_ID,

                        REASON
                );

        assertDifferentDigest(changedCommand);
    }

    /**
     * The same retry key must not silently authorize
     * linking a different source account.
     */
    @Test
    void shouldChangeDigestWhenAccountChanges() {

        var changedCommand =
                new CompanyAccountLinkCreateCommand(

                        COMPANY_ID,

                        UUID.randomUUID(),

                        REASON
                );

        assertDifferentDigest(changedCommand);
    }

    /**
     * The business justification is part of the
     * original authorized mutation and audit evidence.
     */
    @Test
    void shouldChangeDigestWhenReasonChanges() {

        var changedCommand =
                new CompanyAccountLinkCreateCommand(

                        COMPANY_ID,

                        ACCOUNT_ID,

                        "Approved revised ownership verification"
                );

        assertDifferentDigest(changedCommand);
    }

    /**
     * Preserve the exact validated audit justification.
     *
     * Whitespace changes must not be silently removed
     * during digest generation.
     */
    @Test
    void shouldPreserveExactReasonInDigest() {

        var changedCommand =
                new CompanyAccountLinkCreateCommand(

                        COMPANY_ID,

                        ACCOUNT_ID,

                        "  " + REASON + "  "
                );

        assertDifferentDigest(changedCommand);
    }

    /**
     * Bind the digest to the documented command type,
     * format version and canonical field order.
     */
    @Test
    void shouldUseExpectedCanonicalRepresentation() {

        byte[] expected = CommandDigests.bodyDigest(

                "company-account-link-create:v1",

                COMPANY_ID.toString(),

                ACCOUNT_ID.toString(),

                REASON
        );

        byte[] actual =
                CompanyAccountLinkDigest.compute(command());

        assertArrayEquals(expected, actual);
    }

    /**
     * A digest generated for another operation must
     * not match this account-link creation command.
     */
    @Test
    void shouldSeparateDifferentCommandSchemas() {

        byte[] differentSchema =
                CommandDigests.bodyDigest(

                        "different-command:v1",

                        COMPANY_ID.toString(),

                        ACCOUNT_ID.toString(),

                        REASON
                );

        byte[] actual =
                CompanyAccountLinkDigest.compute(command());

        assertFalse(
                MessageDigest.isEqual(
                        actual,
                        differentSchema
                )
        );
    }

    @Test
    void shouldRejectMissingCommand() {

        assertThrows(

                NullPointerException.class,

                () -> CompanyAccountLinkDigest.compute(null)
        );
    }

    /**
     * Modifying a returned digest must not affect
     * future independent digest computations.
     */
    @Test
    void shouldReturnIndependentDigestArrays() {

        byte[] first =
                CompanyAccountLinkDigest.compute(command());

        byte[] expected = first.clone();

        first[0] ^= 1;

        byte[] second =
                CompanyAccountLinkDigest.compute(command());

        assertArrayEquals(expected, second);

        assertNotSame(first, second);
    }

    private void assertDifferentDigest(
            CompanyAccountLinkCreateCommand changedCommand
    ) {

        byte[] original =
                CompanyAccountLinkDigest.compute(command());

        byte[] changed =
                CompanyAccountLinkDigest.compute(changedCommand);

        assertFalse(
                MessageDigest.isEqual(
                        original,
                        changed
                )
        );
    }

    private CompanyAccountLinkCreateCommand command() {

        return new CompanyAccountLinkCreateCommand(

                COMPANY_ID,

                ACCOUNT_ID,

                REASON
        );
    }
}
