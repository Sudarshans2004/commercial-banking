package com.commercialbanking.audit.api;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies immutable and structurally valid
 * bank service creation audit evidence.
 */
class BankServiceCreatedAuditTest {

    private static final UUID BANK_ID = UUID.randomUUID();

    private static final UUID SERVICE_ID = UUID.randomUUID();

    private static final UUID CORRELATION_ID = UUID.randomUUID();

    private static final Instant NOW =
            Instant.parse("2026-12-10T06:00:00Z");

    private static final List<String> PERMISSIONS =
            List.of(
                    "STATEMENTS.VIEW",
                    "STATEMENTS.DOWNLOAD"
            );

    private BankServiceCreatedAudit createEvent(
            List<String> permissions,
            String reason,
            String scope,
            long version,
            long epoch
    ) {

        return new BankServiceCreatedAudit(
                BANK_ID,
                "bank-admin:" + UUID.randomUUID(),
                SERVICE_ID,
                CORRELATION_ID,
                NOW,
                reason,
                "STATEMENTS",
                "Account Statements",
                scope,
                permissions,
                version,
                epoch
        );
    }

    @Test
    void shouldCreateValidAuditEvent() {

        var event = createEvent(
                PERMISSIONS,
                "Approved catalog configuration",
                "ACCOUNT",
                1L,
                1L
        );

        assertEquals(BANK_ID, event.bankId());

        assertEquals(SERVICE_ID, event.serviceId());

        assertEquals(CORRELATION_ID, event.correlationId());

        assertEquals("STATEMENTS", event.serviceCode());

        assertEquals(
                List.of(
                        "STATEMENTS.DOWNLOAD",
                        "STATEMENTS.VIEW"
                ),
                event.permissions()
        );

        assertEquals(1L, event.version());

        assertEquals(1L, event.epoch());
    }

    /**
     * External collections cannot modify retained
     * audit evidence after event construction.
     */
    @Test
    void shouldProtectAuditPermissionSnapshot() {

        var source = new ArrayList<>(PERMISSIONS);

        var event = createEvent(
                source,
                "Approved catalog configuration",
                "ACCOUNT",
                1L,
                1L
        );

        source.clear();

        assertEquals(2, event.permissions().size());

        assertThrows(
                UnsupportedOperationException.class,
                () -> event.permissions()
                        .add("BALANCE.VIEW")
        );
    }

    @Test
    void shouldRejectInvalidReason() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createEvent(
                        PERMISSIONS,
                        "abc",
                        "ACCOUNT",
                        1L,
                        1L
                )
        );
    }

    @Test
    void shouldRejectDuplicatePermissions() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createEvent(
                        List.of(
                                "STATEMENTS.VIEW",
                                "STATEMENTS.VIEW"
                        ),
                        "Approved catalog configuration",
                        "ACCOUNT",
                        1L,
                        1L
                )
        );
    }

    @Test
    void shouldRejectForeignServicePermission() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createEvent(
                        List.of("BALANCE.VIEW"),
                        "Approved catalog configuration",
                        "ACCOUNT",
                        1L,
                        1L
                )
        );
    }

    @Test
    void shouldRejectMalformedPermission() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createEvent(
                        List.of("STATEMENTS.VIEW,INVALID"),
                        "Approved catalog configuration",
                        "ACCOUNT",
                        1L,
                        1L
                )
        );
    }

    @Test
    void shouldRejectInvalidScope() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createEvent(
                        PERMISSIONS,
                        "Approved catalog configuration",
                        "COMPANY",
                        1L,
                        1L
                )
        );
    }

    @Test
    void shouldRejectInvalidCreationVersion() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createEvent(
                        PERMISSIONS,
                        "Approved catalog configuration",
                        "ACCOUNT",
                        2L,
                        1L
                )
        );
    }

    @Test
    void shouldRejectInvalidCreationEpoch() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createEvent(
                        PERMISSIONS,
                        "Approved catalog configuration",
                        "ACCOUNT",
                        1L,
                        2L
                )
        );
    }

    @Test
    void shouldRejectEmptyPermissionSnapshot() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createEvent(
                        List.of(),
                        "Approved catalog configuration",
                        "ACCOUNT",
                        1L,
                        1L
                )
        );
    }
}