package com.commercialbanking.audit.api;

import com.commercialbanking.audit.api
        .BankServiceMaintainedAudit.ServiceState;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies that successful service maintenance audit
 * evidence represents a valid persisted state transition.
 */
class BankServiceMaintainedAuditTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final String ACTOR =
            "bank-admin:" + UUID.randomUUID();

    private static final Instant NOW =
            Instant.parse("2026-12-10T08:00:00Z");

    private static final String REASON =
            "Approved service maintenance";

    private BankServiceMaintainedAudit event(
            ServiceState before,
            ServiceState after
    ) {

        return new BankServiceMaintainedAudit(
                BANK_ID,
                ACTOR,
                SERVICE_ID,
                CORRELATION_ID,
                NOW,
                REASON,
                before,
                after
        );
    }

    private ServiceState activeState() {

        return new ServiceState(
                "Account Statements",
                "ACTIVE",
                1L,
                1L
        );
    }

    /**
     * Metadata maintenance advances the version
     * without changing the authorization epoch.
     */
    @Test
    void shouldAcceptValidRenameAudit() {

        var before = activeState();

        var after = new ServiceState(
                "Monthly Statements",
                "ACTIVE",
                2L,
                1L
        );

        var audit = event(before, after);

        assertEquals(
                "BANK_SERVICE.UPDATE",
                audit.action()
        );

        assertEquals(before, audit.before());

        assertEquals(after, audit.after());

        assertEquals(BANK_ID, audit.bankId());

        assertEquals(SERVICE_ID, audit.serviceId());

        assertEquals(REASON, audit.reason());
    }

    /**
     * Retirement must advance both persisted generations.
     */
    @Test
    void shouldAcceptValidRetirementAudit() {

        var after = new ServiceState(
                "Account Statements",
                "RETIRED",
                2L,
                2L
        );

        var audit = event(activeState(), after);

        assertEquals(
                "BANK_SERVICE.RETIRE",
                audit.action()
        );

        assertEquals("ACTIVE", audit.before().status());

        assertEquals("RETIRED", audit.after().status());

        assertEquals(2L, audit.after().epoch());
    }

    @Test
    void shouldAcceptCombinedRenameAndRetirement() {

        var after = new ServiceState(
                "Legacy Statements",
                "RETIRED",
                2L,
                2L
        );

        var audit = event(activeState(), after);

        assertEquals(
                "BANK_SERVICE.RETIRE",
                audit.action()
        );

        assertEquals(
                "Legacy Statements",
                audit.after().displayName()
        );
    }

    @Test
    void shouldRejectUnchangedVersion() {

        var after = new ServiceState(
                "Monthly Statements",
                "ACTIVE",
                1L,
                1L
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> event(activeState(), after)
        );
    }

    @Test
    void shouldRejectUnexpectedVersionJump() {

        var after = new ServiceState(
                "Monthly Statements",
                "ACTIVE",
                3L,
                1L
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> event(activeState(), after)
        );
    }

    @Test
    void shouldRejectRetirementWithoutEpochAdvancement() {

        var after = new ServiceState(
                "Account Statements",
                "RETIRED",
                2L,
                1L
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> event(activeState(), after)
        );
    }

    @Test
    void shouldRejectMetadataChangeThatAdvancesEpoch() {

        var after = new ServiceState(
                "Monthly Statements",
                "ACTIVE",
                2L,
                2L
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> event(activeState(), after)
        );
    }

    @Test
    void shouldRejectRetiredServiceReactivation() {

        var before = new ServiceState(
                "Account Statements",
                "RETIRED",
                2L,
                2L
        );

        var after = new ServiceState(
                "Account Statements",
                "ACTIVE",
                3L,
                2L
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> event(before, after)
        );
    }

    @Test
    void shouldRejectNoOpMaintenanceAudit() {

        var after = new ServiceState(
                "Account Statements",
                "ACTIVE",
                2L,
                1L
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> event(activeState(), after)
        );
    }

    @Test
    void shouldRejectInvalidAuditReason() {

        var after = new ServiceState(
                "Monthly Statements",
                "ACTIVE",
                2L,
                1L
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new BankServiceMaintainedAudit(
                        BANK_ID,
                        ACTOR,
                        SERVICE_ID,
                        CORRELATION_ID,
                        NOW,
                        "abc",
                        activeState(),
                        after
                )
        );
    }

    @Test
    void shouldRejectUnsupportedSnapshotStatus() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new ServiceState(
                        "Account Statements",
                        "DELETED",
                        1L,
                        1L
                )
        );
    }

    @Test
    void shouldRejectInvalidSnapshotGeneration() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new ServiceState(
                        "Account Statements",
                        "ACTIVE",
                        0L,
                        1L
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new ServiceState(
                        "Account Statements",
                        "ACTIVE",
                        1L,
                        0L
                )
        );
    }
}