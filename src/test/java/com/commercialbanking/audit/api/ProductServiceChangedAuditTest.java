package com.commercialbanking.audit.api;

import com.commercialbanking.audit.api.ProductServiceChangedAudit.CompatibilityState;
import com.commercialbanking.audit.api.ProductServiceChangedAudit.EligibilityChange;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies immutable compatibility audit evidence
 * before persistence.
 *
 * Invalid or inconsistent transitions must not
 * produce successful mutation audit records.
 */
class ProductServiceChangedAuditTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID COMPATIBILITY_ID =
            UUID.randomUUID();

    private static final UUID PRODUCT_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final String ACTOR =
            "bank-admin:" + UUID.randomUUID();

    private static final Instant EVENT_AT =
            Instant.parse("2026-12-10T13:45:00Z");

    private static final String REASON =
            "Approved compatibility decision";

    /**
     * Creates consistent audit metadata for each test.
     */
    private ProductServiceChangedAudit createEvent(

            CompatibilityState before,

            CompatibilityState after,

            List<EligibilityChange> changes

    ) {

        return new ProductServiceChangedAudit(

                BANK_ID,

                ACTOR,

                COMPATIBILITY_ID,

                PRODUCT_ID,

                SERVICE_ID,

                CORRELATION_ID,

                EVENT_AT,

                REASON,

                before,

                after,

                changes
        );
    }

    /**
     * Creates valid evidence for an affected company's
     * account eligibility withdrawal.
     */
    private EligibilityChange createEligibilityChange() {

        return new EligibilityChange(

                UUID.randomUUID(),

                UUID.randomUUID(),

                1L,

                2L,

                1L,

                2L
        );
    }

    /**
     * Initial supported and unsupported compatibility
     * decisions both produce creation audit evidence.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCreateCompatibilityAudit(
            boolean supported
    ) {

        var event = createEvent(

                null,

                new CompatibilityState(
                        supported,
                        1L
                ),

                List.of()
        );

        assertEquals(
                "PRODUCT_SERVICE.CREATE",
                event.action()
        );

        assertNull(event.before());

        assertEquals(
                supported,
                event.after().supported()
        );

        assertEquals(
                1L,
                event.after().version()
        );

        assertEquals(BANK_ID, event.bankId());

        assertEquals(ACTOR, event.actorRef());

        assertEquals(
                COMPATIBILITY_ID,
                event.compatibilityId()
        );

        assertEquals(
                CORRELATION_ID,
                event.correlationId()
        );

        assertEquals(REASON, event.reason());

        assertTrue(
                event.affectedEligibility().isEmpty()
        );
    }

    /**
     * Withdrawal may affect multiple companies.
     *
     * Every affected eligibility record must remain
     * individually identifiable for auditing.
     */
    @Test
    void shouldCaptureWithdrawalAcrossCompanies() {

        var first = createEligibilityChange();

        var second = createEligibilityChange();

        var event = createEvent(

                new CompatibilityState(true, 1L),

                new CompatibilityState(false, 2L),

                List.of(first, second)
        );

        assertEquals(
                "PRODUCT_SERVICE.WITHDRAW",
                event.action()
        );

        assertTrue(event.before().supported());

        assertFalse(event.after().supported());

        assertEquals(
                List.of(first, second),
                event.affectedEligibility()
        );

        assertEquals(
                2L,
                first.currentEpoch()
        );

        assertNotEquals(
                first.companyId(),
                second.companyId()
        );
    }

    /**
     * Withdrawal is valid even when no company
     * currently depends on the mapping.
     */
    @Test
    void shouldAllowWithdrawalWithoutAffectedEligibility() {

        var event = createEvent(

                new CompatibilityState(true, 1L),

                new CompatibilityState(false, 2L),

                List.of()
        );

        assertEquals(
                "PRODUCT_SERVICE.WITHDRAW",
                event.action()
        );

        assertTrue(
                event.affectedEligibility().isEmpty()
        );
    }

    /**
     * FR-028:
     * Compatibility restoration must not contain
     * automatic downstream eligibility changes.
     */
    @Test
    void shouldCaptureRestorationWithoutGrantChanges() {

        var event = createEvent(

                new CompatibilityState(false, 2L),

                new CompatibilityState(true, 3L),

                List.of()
        );

        assertEquals(
                "PRODUCT_SERVICE.RESTORE",
                event.action()
        );

        assertFalse(event.before().supported());

        assertTrue(event.after().supported());

        assertTrue(
                event.affectedEligibility().isEmpty()
        );
    }

    /**
     * Unchanged compatibility is not a mutation.
     */
    @Test
    void shouldRejectUnchangedCompatibilityAudit() {

        assertThrowsExactly(

                IllegalArgumentException.class,

                () -> createEvent(

                        new CompatibilityState(true, 1L),

                        new CompatibilityState(true, 2L),

                        List.of()
                )
        );
    }

    /**
     * The audit version must correspond to exactly
     * one persisted compatibility mutation.
     */
    @ParameterizedTest
    @ValueSource(longs = {1L, 3L})
    void shouldRejectIncorrectCompatibilityVersion(
            long resultingVersion
    ) {

        assertThrowsExactly(

                IllegalArgumentException.class,

                () -> createEvent(

                        new CompatibilityState(true, 1L),

                        new CompatibilityState(
                                false,
                                resultingVersion
                        ),

                        List.of()
                )
        );
    }

    /**
     * New compatibility must begin at version 1.
     */
    @Test
    void shouldRejectIncorrectCreationVersion() {

        assertThrowsExactly(

                IllegalArgumentException.class,

                () -> createEvent(

                        null,

                        new CompatibilityState(true, 2L),

                        List.of()
                )
        );
    }

    /**
     * Creation must not contain downstream
     * withdrawal evidence.
     */
    @Test
    void shouldRejectEligibilityChangesDuringCreation() {

        assertThrowsExactly(

                IllegalArgumentException.class,

                () -> createEvent(

                        null,

                        new CompatibilityState(false, 1L),

                        List.of(
                                createEligibilityChange()
                        )
                )
        );
    }

    /**
     * Restoration cannot silently modify
     * affected eligibility records.
     */
    @Test
    void shouldRejectEligibilityChangesDuringRestoration() {

        assertThrowsExactly(

                IllegalArgumentException.class,

                () -> createEvent(

                        new CompatibilityState(false, 2L),

                        new CompatibilityState(true, 3L),

                        List.of(
                                createEligibilityChange()
                        )
                )
        );
    }

    /**
     * Duplicate evidence could generate multiple
     * audit records for one actual transition.
     */
    @Test
    void shouldRejectDuplicateEligibilityChanges() {

        var change = createEligibilityChange();

        assertThrowsExactly(

                IllegalArgumentException.class,

                () -> createEvent(

                        new CompatibilityState(true, 1L),

                        new CompatibilityState(false, 2L),

                        List.of(change, change)
                )
        );
    }

    /**
     * Downstream eligibility version must advance
     * exactly once during withdrawal.
     */
    @Test
    void shouldRejectInvalidEligibilityVersion() {

        assertThrowsExactly(

                IllegalArgumentException.class,

                () -> new EligibilityChange(

                        UUID.randomUUID(),

                        UUID.randomUUID(),

                        1L,

                        1L,

                        1L,

                        2L
                )
        );
    }

    /**
     * FR-028:
     * Withdrawal must advance the review epoch.
     *
     * An unchanged epoch could allow stale grant
     * reviews to become effective after restoration.
     */
    @Test
    void shouldRejectUnchangedEligibilityEpoch() {

        assertThrowsExactly(

                IllegalArgumentException.class,

                () -> new EligibilityChange(

                        UUID.randomUUID(),

                        UUID.randomUUID(),

                        1L,

                        2L,

                        1L,

                        1L
                )
        );
    }

    /**
     * Audit evidence must remain immutable even if
     * the original collection is modified afterward.
     */
    @Test
    void shouldPreserveImmutableEligibilityEvidence() {

        var change = createEligibilityChange();

        List<EligibilityChange> changes =
                new ArrayList<>();

        changes.add(change);

        var event = createEvent(

                new CompatibilityState(true, 1L),

                new CompatibilityState(false, 2L),

                changes
        );

        // Modify the original caller-owned collection.
        changes.clear();

        assertEquals(
                List.of(change),
                event.affectedEligibility()
        );

        // The exposed audit collection is immutable.
        assertThrows(

                UnsupportedOperationException.class,

                () -> event.affectedEligibility().clear()
        );
    }

    @Test
    void shouldRejectInvalidCompatibilityStateVersion() {

        assertThrowsExactly(

                IllegalArgumentException.class,

                () -> new CompatibilityState(
                        true,
                        0L
                )
        );
    }

    /**
     * Privileged compatibility mutations require
     * a meaningful audit justification.
     */
    @Test
    void shouldRejectInvalidAuditReason() {

        assertThrowsExactly(

                IllegalArgumentException.class,

                () -> new ProductServiceChangedAudit(

                        BANK_ID,

                        ACTOR,

                        COMPATIBILITY_ID,

                        PRODUCT_ID,

                        SERVICE_ID,

                        CORRELATION_ID,

                        EVENT_AT,

                        "abc",

                        null,

                        new CompatibilityState(true, 1L),

                        List.of()
                )
        );
    }
}