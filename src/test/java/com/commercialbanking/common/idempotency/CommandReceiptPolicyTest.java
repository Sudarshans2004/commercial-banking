package com.commercialbanking.common.idempotency;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for command receipt construction,
 * scope validation, digest protection and replay expiry.
 *
 * These tests do not require PostgreSQL or a Spring context.
 *
 * Related requirements: FR-041 and BR-041.
 */
class CommandReceiptPolicyTest {

    private static final Logger log =
            LoggerFactory.getLogger(
                    CommandReceiptPolicyTest.class
            );

    private static final Instant CREATED_AT =
            Instant.parse("2026-12-03T10:00:00Z");

    private final CommandScope scope =
            new CommandScope(
                    UUID.randomUUID(),
                    null,
                    "bank-admin:" + UUID.randomUUID(),
                    "POST /api/v1/bank/account-types"
            );

    /**
     * Verifies successful receipt construction.
     */
    @Test
    void createsSuccessfulReceipt() {

        CommandReceipt receipt = createReceipt(
                new byte[32],
                new byte[32],
                201
        );

        assertEquals(scope.bankId(), receipt.getBankId());
        assertNull(receipt.getCompanyId());
        assertEquals(scope.actorRef(), receipt.getActorRef());
        assertEquals(scope.route(), receipt.getRoute());
        assertEquals(201, receipt.getResponseStatus());
        assertEquals(CREATED_AT, receipt.getCreatedAt());

        log.info("Successful command receipt verified");
    }

    /**
     * Verifies that unsuccessful outcomes cannot be
     * retained as successful command receipts.
     */
    @Test
    void rejectsUnsuccessfulResponseStatus() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createReceipt(
                        new byte[32],
                        new byte[32],
                        409
                )
        );

        log.info("Unsuccessful response status rejected");
    }

    /**
     * Verifies that both digests must contain exactly
     * 32 bytes, matching the database constraint.
     */
    @Test
    void rejectsInvalidDigestLength() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createReceipt(
                        new byte[31],
                        new byte[32],
                        201
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> createReceipt(
                        new byte[32],
                        new byte[33],
                        201
                )
        );

        log.info("Invalid command digest lengths rejected");
    }

    /**
     * Verifies comparison of the original canonical
     * command digest against an incoming digest.
     */
    @Test
    void detectsMatchingAndChangedBody() {

        byte[] originalBody = new byte[32];

        CommandReceipt receipt = createReceipt(
                new byte[32],
                originalBody,
                201
        );

        assertTrue(receipt.matchesBody(new byte[32]));

        byte[] changedBody = new byte[32];
        changedBody[0] = 1;

        assertFalse(receipt.matchesBody(changedBody));
        assertFalse(receipt.matchesBody(null));
        assertFalse(receipt.matchesBody(new byte[31]));

        log.info("Command body digest comparison verified");
    }

    /**
     * Verifies that modifying caller-owned digest arrays
     * cannot modify the stored receipt.
     */
    @Test
    void protectsStoredDigestsFromModification() {

        byte[] keyDigest = new byte[32];
        byte[] bodyDigest = new byte[32];

        CommandReceipt receipt = createReceipt(
                keyDigest,
                bodyDigest,
                201
        );

        // Attempt to modify the original input arrays.
        keyDigest[0] = 1;
        bodyDigest[0] = 1;

        // Attempt to modify arrays returned by getters.
        receipt.getKeyDigest()[1] = 1;
        receipt.getBodyDigest()[1] = 1;

        assertArrayEquals(
                new byte[32],
                receipt.getKeyDigest()
        );

        assertArrayEquals(
                new byte[32],
                receipt.getBodyDigest()
        );

        log.info("Defensive digest copying verified");
    }

    /**
     * Verifies the exact 24-hour receipt expiry boundary.
     */
    @Test
    void expiresAtTwentyFourHourBoundary() {

        CommandReceipt receipt = createReceipt(
                new byte[32],
                new byte[32],
                201
        );

        Instant expiry =
                CREATED_AT.plus(Duration.ofHours(24));

        assertEquals(expiry, receipt.getExpiresAt());

        assertFalse(
                receipt.isExpiredAt(expiry.minusSeconds(1))
        );

        assertTrue(receipt.isExpiredAt(expiry));

        assertTrue(
                receipt.isExpiredAt(expiry.plusSeconds(1))
        );

        log.info("Receipt expiry boundary verified");
    }

    /**
     * Verifies that bank and company commands are
     * represented using different tenant scopes.
     */
    @Test
    void distinguishesBankAndCompanyScope() {

        UUID companyId = UUID.randomUUID();

        CommandScope companyScope = new CommandScope(
                scope.bankId(),
                companyId,
                "company-user:" + UUID.randomUUID(),
                "POST /api/v1/company/users"
        );

        assertTrue(scope.isBankScoped());
        assertFalse(companyScope.isBankScoped());
        assertEquals(companyId, companyScope.companyId());

        log.info("Bank and company command scopes verified");
    }

    /**
     * Verifies rejection of incomplete scope attributes.
     */
    @Test
    void rejectsInvalidCommandScope() {

        assertThrows(
                NullPointerException.class,
                () -> new CommandScope(
                        null,
                        null,
                        scope.actorRef(),
                        scope.route()
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new CommandScope(
                        scope.bankId(),
                        null,
                        "   ",
                        scope.route()
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new CommandScope(
                        scope.bankId(),
                        null,
                        scope.actorRef(),
                        ""
                )
        );

        log.info("Invalid command scope correctly rejected");
    }

    /**
     * Creates a synthetic successful command receipt.
     *
     * @param keyDigest test key digest
     * @param bodyDigest test body digest
     * @param status test HTTP status
     * @return command receipt fixture
     */
    private CommandReceipt createReceipt(
            byte[] keyDigest,
            byte[] bodyDigest,
            int status
    ) {

        return CommandReceipt.success(
                UUID.randomUUID(),
                scope,
                keyDigest,
                bodyDigest,
                UUID.randomUUID().toString(),
                status,
                CREATED_AT
        );
    }
}