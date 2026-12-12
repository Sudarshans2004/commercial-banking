package com.commercialbanking.audit.api;

import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CompanyServiceCreatedAuditTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID PROVISIONING_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final String ACTOR_REF =
            "bank-admin:" + UUID.randomUUID();

    private static final String REASON =
            "Approved company service provisioning";

    private static final Instant EVENT_AT =
            Instant.parse("2026-12-11T09:00:00Z");

    private CompanyServiceCreatedAudit event(
            String actor,
            String reason,
            String status,
            long version,
            long epoch
    ) {

        return new CompanyServiceCreatedAudit(
                BANK_ID,
                COMPANY_ID,
                actor,
                PROVISIONING_ID,
                SERVICE_ID,
                CORRELATION_ID,
                EVENT_AT,
                reason,
                status,
                version,
                epoch
        );
    }

    /**
     * Audit evidence must retain both tenant identity
     * and the exact newly created provisioning target.
     */
    @Test
    void shouldCreateValidProvisioningAudit() {

        var audit = event(
                ACTOR_REF,
                REASON,
                "ENABLED",
                1L,
                1L
        );

        assertEquals(BANK_ID, audit.bankId());
        assertEquals(COMPANY_ID, audit.companyId());
        assertEquals(ACTOR_REF, audit.actorRef());

        assertEquals(
                PROVISIONING_ID,
                audit.companyServiceId()
        );

        assertEquals(SERVICE_ID, audit.serviceId());

        assertEquals(
                CORRELATION_ID,
                audit.correlationId()
        );

        assertEquals(EVENT_AT, audit.eventAt());
        assertEquals(REASON, audit.reason());
        assertEquals("ENABLED", audit.status());
        assertEquals(1L, audit.version());
        assertEquals(1L, audit.epoch());
    }

    /**
     * Creation audit must not represent a suspension
     * or another unsupported initial state.
     */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "SUSPENDED",
            "ACTIVE",
            "RETIRED"
    })
    void shouldRejectInvalidInitialStatus(String status) {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> event(
                        ACTOR_REF,
                        REASON,
                        status,
                        1L,
                        1L
                )
        );
    }

    @ParameterizedTest
    @ValueSource(longs = {-1L, 0L, 2L})
    void shouldRejectInvalidInitialVersion(long version) {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> event(
                        ACTOR_REF,
                        REASON,
                        "ENABLED",
                        version,
                        1L
                )
        );
    }

    @ParameterizedTest
    @ValueSource(longs = {-1L, 0L, 2L})
    void shouldRejectInvalidInitialEpoch(long epoch) {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> event(
                        ACTOR_REF,
                        REASON,
                        "ENABLED",
                        1L,
                        epoch
                )
        );
    }

    @Test
    void shouldRejectMissingCompanyId() {

        assertThrowsExactly(
                NullPointerException.class,
                () -> new CompanyServiceCreatedAudit(
                        BANK_ID,
                        null,
                        ACTOR_REF,
                        PROVISIONING_ID,
                        SERVICE_ID,
                        CORRELATION_ID,
                        EVENT_AT,
                        REASON,
                        "ENABLED",
                        1L,
                        1L
                )
        );
    }

    @Test
    void shouldRejectMissingProvisioningId() {

        assertThrowsExactly(
                NullPointerException.class,
                () -> new CompanyServiceCreatedAudit(
                        BANK_ID,
                        COMPANY_ID,
                        ACTOR_REF,
                        null,
                        SERVICE_ID,
                        CORRELATION_ID,
                        EVENT_AT,
                        REASON,
                        "ENABLED",
                        1L,
                        1L
                )
        );
    }

    @Test
    void shouldRejectInvalidActorReference() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> event(
                        " ",
                        REASON,
                        "ENABLED",
                        1L,
                        1L
                )
        );
    }

    @Test
    void shouldRejectInvalidAuditReason() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> event(
                        ACTOR_REF,
                        "abc",
                        "ENABLED",
                        1L,
                        1L
                )
        );
    }
}