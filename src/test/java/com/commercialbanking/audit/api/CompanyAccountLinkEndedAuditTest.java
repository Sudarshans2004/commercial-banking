package com.commercialbanking.audit.api;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CompanyAccountLinkEndedAuditTest {

    private static final UUID BANK_ID = UUID.randomUUID();
    private static final UUID COMPANY_ID = UUID.randomUUID();
    private static final UUID LINK_ID = UUID.randomUUID();
    private static final UUID ACCOUNT_ID = UUID.randomUUID();
    private static final UUID CORRELATION_ID = UUID.randomUUID();

    private static final String ACTOR =
            "bank-admin:" + UUID.randomUUID();

    private static final Instant NOW =
            Instant.parse("2026-12-09T10:00:00Z");

    private static final String REASON =
            "Company requested account withdrawal";

    @Test
    void shouldCreateValidWithdrawalAudit() {

        var event = event(ACTOR, REASON, 1L, 2L);

        assertEquals(BANK_ID, event.bankId());
        assertEquals(COMPANY_ID, event.companyId());
        assertEquals(LINK_ID, event.linkId());
        assertEquals(ACCOUNT_ID, event.accountId());
        assertEquals(CORRELATION_ID, event.correlationId());
        assertEquals(ACTOR, event.actorRef());
        assertEquals(NOW, event.eventAt());
        assertEquals(REASON, event.reason());

        assertEquals("COMPANY_ACCOUNT_LINK.END", event.action());
        assertEquals("COMPANY_ACCOUNT_LINK", event.targetType());

        assertEquals("LINKED", event.beforeStatus());
        assertEquals("ENDED", event.afterStatus());

        assertEquals(1L, event.beforeVersion());
        assertEquals(2L, event.afterVersion());
    }

    // Withdrawal must advance the resource version exactly once.
    @ParameterizedTest
    @CsvSource({
            "0,1",
            "1,1",
            "1,3",
            "2,1"
    })
    void shouldRejectInvalidVersionTransition(
            long before,
            long after
    ) {

        assertThrows(
                IllegalArgumentException.class,
                () -> event(ACTOR, REASON, before, after)
        );
    }

    @Test
    void shouldRejectInvalidActor() {

        assertThrows(
                IllegalArgumentException.class,
                () -> event(null, REASON, 1L, 2L)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> event(" ", REASON, 1L, 2L)
        );
    }

    @Test
    void shouldRejectInvalidReason() {

        assertThrows(
                IllegalArgumentException.class,
                () -> event(ACTOR, "abcd", 1L, 2L)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> event(ACTOR, "Invalid\0 reason", 1L, 2L)
        );
    }

    @Test
    void shouldPreserveExactReason() {

        String reason = "  " + REASON + "  ";

        assertEquals(
                reason,
                event(ACTOR, reason, 1L, 2L).reason()
        );
    }

    private CompanyAccountLinkEndedAudit event(
            String actor,
            String reason,
            long beforeVersion,
            long afterVersion
    ) {

        return new CompanyAccountLinkEndedAudit(
                BANK_ID,
                COMPANY_ID,
                actor,
                LINK_ID,
                ACCOUNT_ID,
                CORRELATION_ID,
                NOW,
                reason,
                beforeVersion,
                afterVersion
        );
    }
}