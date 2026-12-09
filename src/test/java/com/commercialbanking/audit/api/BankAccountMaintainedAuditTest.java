package com.commercialbanking.audit.api;

import com.commercialbanking.audit.api.BankAccountMaintainedAudit.AccountState;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BankAccountMaintainedAuditTest {

    private static final UUID BANK_ID = UUID.randomUUID();

    private static final UUID ACCOUNT_ID = UUID.randomUUID();

    private static final UUID CORRELATION_ID = UUID.randomUUID();

    private static final String ACTOR_REF =
            "bank-admin:" + UUID.randomUUID();

    private static final Instant EVENT_TIME =
            Instant.parse("2026-12-08T06:00:00Z");

    private static final String REASON =
            "Authorized account maintenance";

    /**
     * Metadata correction advances the resource version,
     * but must not invalidate existing authorization reviews.
     */
    @Test
    void shouldCreateMetadataMaintenanceAudit() {

        AccountState before = state(
                "ACTIVE", 1, 1
        );

        AccountState after = new AccountState(
                "Updated Business Account",
                "RESERVE",
                "ACTIVE",
                2,
                1
        );

        BankAccountMaintainedAudit event =
                event(before, after);

        assertEquals(
                "BANK_ACCOUNT.UPDATE",
                event.action()
        );

        assertEquals(1, event.after().epoch());
        assertEquals(2, event.after().version());

        // Preserve the previous state independently.
        assertEquals(
                "Business Operating",
                event.before().title()
        );
    }

    /**
     * Suspension must invalidate the previous
     * authorization generation.
     */
    @Test
    void shouldCreateSuspensionAudit() {

        BankAccountMaintainedAudit event = event(

                state("ACTIVE", 1, 1),

                state("SUSPENDED", 2, 2)
        );

        assertEquals(
                "BANK_ACCOUNT.SUSPEND",
                event.action()
        );

        assertEquals(2, event.after().epoch());
    }

    /**
     * Restoration must not reset or advance
     * the existing withdrawal generation.
     */
    @Test
    void shouldCreateRestorationAudit() {

        BankAccountMaintainedAudit event = event(

                state("SUSPENDED", 2, 2),

                state("ACTIVE", 3, 2)
        );

        assertEquals(
                "BANK_ACCOUNT.RESTORE",
                event.action()
        );

        assertEquals(2, event.after().epoch());
    }

    @Test
    void shouldCreateClosureAuditFromActiveAccount() {

        BankAccountMaintainedAudit event = event(

                state("ACTIVE", 1, 1),

                state("CLOSED", 2, 2)
        );

        assertEquals(
                "BANK_ACCOUNT.CLOSE",
                event.action()
        );
    }

    @Test
    void shouldCreateClosureAuditFromSuspendedAccount() {

        BankAccountMaintainedAudit event = event(

                state("SUSPENDED", 2, 2),

                state("CLOSED", 3, 3)
        );

        assertEquals(
                "BANK_ACCOUNT.CLOSE",
                event.action()
        );
    }

    /**
     * CLOSED is terminal and must never be restored.
     */
    @Test
    void shouldRejectRestorationOfClosedAccount() {

        assertThrows(

                IllegalArgumentException.class,

                () -> event(

                        state("CLOSED", 2, 2),

                        state("ACTIVE", 3, 2)
                )
        );
    }

    @Test
    void shouldRejectSuspensionWithoutEpochAdvance() {

        assertThrows(

                IllegalArgumentException.class,

                () -> event(

                        state("ACTIVE", 1, 1),

                        state("SUSPENDED", 2, 1)
                )
        );
    }

    @Test
    void shouldRejectClosureWithoutEpochAdvance() {

        assertThrows(

                IllegalArgumentException.class,

                () -> event(

                        state("ACTIVE", 1, 1),

                        state("CLOSED", 2, 1)
                )
        );
    }

    /**
     * Resetting the epoch during restoration could
     * incorrectly revive previously reviewed access.
     */
    @Test
    void shouldRejectRestorationWithResetEpoch() {

        assertThrows(

                IllegalArgumentException.class,

                () -> event(

                        state("SUSPENDED", 2, 2),

                        state("ACTIVE", 3, 1)
                )
        );
    }

    @Test
    void shouldRejectMetadataChangeWithEpochAdvance() {

        AccountState before =
                state("ACTIVE", 1, 1);

        AccountState after = new AccountState(

                "Updated Account",

                "OPERATING",

                "ACTIVE",

                2,

                2
        );

        assertThrows(

                IllegalArgumentException.class,

                () -> event(before, after)
        );
    }

    @Test
    void shouldRejectUnchangedVersion() {

        assertThrows(

                IllegalArgumentException.class,

                () -> event(

                        state("ACTIVE", 1, 1),

                        state("SUSPENDED", 1, 2)
                )
        );
    }

    @Test
    void shouldRejectSkippedVersion() {

        assertThrows(

                IllegalArgumentException.class,

                () -> event(

                        state("ACTIVE", 1, 1),

                        state("SUSPENDED", 3, 2)
                )
        );
    }

    @Test
    void shouldRejectAuditWithoutBusinessStateChange() {

        assertThrows(

                IllegalArgumentException.class,

                () -> event(

                        state("ACTIVE", 1, 1),

                        state("ACTIVE", 2, 1)
                )
        );
    }

    @Test
    void shouldRejectInvalidAccountPurpose() {

        assertThrows(

                IllegalArgumentException.class,

                () -> new AccountState(

                        "Business Account",

                        "INVALID",

                        "ACTIVE",

                        1,

                        1
                )
        );
    }

    @Test
    void shouldRejectInvalidAccountStatus() {

        assertThrows(

                IllegalArgumentException.class,

                () -> state("INVALID", 1, 1)
        );
    }

    @Test
    void shouldRejectNonPositiveEpoch() {

        assertThrows(

                IllegalArgumentException.class,

                () -> state("ACTIVE", 1, 0)
        );
    }

    @Test
    void shouldRejectMissingReason() {

        assertThrows(

                IllegalArgumentException.class,

                () -> new BankAccountMaintainedAudit(

                        BANK_ID,

                        ACTOR_REF,

                        ACCOUNT_ID,

                        CORRELATION_ID,

                        EVENT_TIME,

                        null,

                        state("ACTIVE", 1, 1),

                        state("SUSPENDED", 2, 2)
                )
        );
    }

    @Test
    void shouldRejectMissingCorrelationId() {

        assertThrows(

                NullPointerException.class,

                () -> new BankAccountMaintainedAudit(

                        BANK_ID,

                        ACTOR_REF,

                        ACCOUNT_ID,

                        null,

                        EVENT_TIME,

                        REASON,

                        state("ACTIVE", 1, 1),

                        state("SUSPENDED", 2, 2)
                )
        );
    }

    @Test
    void shouldRejectCombinedMetadataAndLifecycleChange() {

        AccountState after = new AccountState(

                "Updated Account",

                "PAYROLL",

                "SUSPENDED",

                2,

                2
        );

        assertThrows(

                IllegalArgumentException.class,

                () -> event(

                        state("ACTIVE", 1, 1),

                        after
                )
        );
    }

    /**
     * Creates a synthetic account audit snapshot.
     */
    private AccountState state(

            String status,

            long version,

            long epoch

    ) {

        return new AccountState(

                "Business Operating",

                "OPERATING",

                status,

                version,

                epoch
        );
    }

    /**
     * Creates an event with valid actor, bank,
     * account and correlation information.
     */
    private BankAccountMaintainedAudit event(

            AccountState before,

            AccountState after

    ) {

        return new BankAccountMaintainedAudit(

                BANK_ID,

                ACTOR_REF,

                ACCOUNT_ID,

                CORRELATION_ID,

                EVENT_TIME,

                REASON,

                before,

                after
        );
    }
}