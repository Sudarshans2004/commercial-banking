package com.commercialbanking.audit.api;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CompanyServiceMaintainedAuditTest {

    private static final UUID BANK_ID = UUID.randomUUID();

    private static final UUID COMPANY_ID = UUID.randomUUID();

    private static final UUID PROVISIONING_ID = UUID.randomUUID();

    private static final UUID SERVICE_ID = UUID.randomUUID();

    private static final UUID CORRELATION_ID = UUID.randomUUID();

    private static final String ACTOR =
            "bank-admin:" + UUID.randomUUID();

    private static final Instant EVENT_AT =
            Instant.parse("2026-12-11T11:00:00Z");

    private static final String REASON =
            "Approved company service maintenance";

    private CompanyServiceMaintainedAudit.ServiceState state(
            String status,
            long version,
            long epoch
    ) {

        return new CompanyServiceMaintainedAudit.ServiceState(
                status,
                version,
                epoch
        );
    }

    private CompanyServiceMaintainedAudit event(
            CompanyServiceMaintainedAudit.ServiceState before,
            CompanyServiceMaintainedAudit.ServiceState after
    ) {

        return new CompanyServiceMaintainedAudit(
                BANK_ID,
                COMPANY_ID,
                ACTOR,
                PROVISIONING_ID,
                SERVICE_ID,
                CORRELATION_ID,
                EVENT_AT,
                REASON,
                before,
                after
        );
    }

    /**
     * Suspension must advance the review generation.
     */
    @Test
    void shouldCreateSuspensionAudit() {

        var audit = event(
                state("ENABLED", 1L, 1L),
                state("SUSPENDED", 2L, 2L)
        );

        assertEquals("COMPANY_SERVICE.SUSPEND", audit.action());

        assertEquals(BANK_ID, audit.bankId());
        assertEquals(COMPANY_ID, audit.companyId());
        assertEquals(PROVISIONING_ID, audit.companyServiceId());
        assertEquals(SERVICE_ID, audit.serviceId());
        assertEquals(CORRELATION_ID, audit.correlationId());
        assertEquals(REASON, audit.reason());

        assertEquals(1L, audit.before().epoch());
        assertEquals(2L, audit.after().epoch());
    }

    /**
     * Restoration must preserve the advanced epoch.
     */
    @Test
    void shouldCreateRestorationAudit() {

        var audit = event(
                state("SUSPENDED", 2L, 2L),
                state("ENABLED", 3L, 2L)
        );

        assertEquals("COMPANY_SERVICE.RESTORE", audit.action());
        assertEquals(3L, audit.after().version());
        assertEquals(2L, audit.after().epoch());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ENABLED", "SUSPENDED"})
    void shouldRejectUnchangedStatus(String status) {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> event(
                        state(status, 1L, 1L),
                        state(status, 2L, 2L)
                )
        );
    }

    @ParameterizedTest
    @ValueSource(longs = {1L, 3L})
    void shouldRejectInvalidVersionAdvancement(long version) {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> event(
                        state("ENABLED", 1L, 1L),
                        state("SUSPENDED", version, 2L)
                )
        );
    }

    @ParameterizedTest
    @ValueSource(longs = {1L, 3L})
    void shouldRejectInvalidSuspensionEpoch(long epoch) {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> event(
                        state("ENABLED", 1L, 1L),
                        state("SUSPENDED", 2L, epoch)
                )
        );
    }

    @ParameterizedTest
    @ValueSource(longs = {1L, 3L})
    void shouldRejectChangedRestorationEpoch(long epoch) {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> event(
                        state("SUSPENDED", 2L, 2L),
                        state("ENABLED", 3L, epoch)
                )
        );
    }

    @Test
    void shouldRejectInvalidStoredStatus() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> state("RETIRED", 1L, 1L)
        );
    }

    @Test
    void shouldRejectInvalidVersion() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> state("ENABLED", 0L, 1L)
        );
    }

    @Test
    void shouldRejectInvalidEpoch() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> state("ENABLED", 1L, 0L)
        );
    }

    @Test
    void shouldRejectMissingPreviousState() {

        assertThrowsExactly(
                NullPointerException.class,
                () -> event(
                        null,
                        state("SUSPENDED", 2L, 2L)
                )
        );
    }

    @Test
    void shouldRejectMissingResultingState() {

        assertThrowsExactly(
                NullPointerException.class,
                () -> event(
                        state("ENABLED", 1L, 1L),
                        null
                )
        );
    }
}