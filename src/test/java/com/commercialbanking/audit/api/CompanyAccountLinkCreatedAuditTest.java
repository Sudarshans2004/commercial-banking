
package com.commercialbanking.audit.api;

import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests immutable audit evidence for successful
 * company account link creation.
 *
 * Verifies mandatory scope, resource identity,
 * actor reference, justification and initial version.
 *
 * Actual audit insertion and transactional rollback
 * are verified separately in PostgreSQL tests.
 */
class CompanyAccountLinkCreatedAuditTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID LINK_ID =
            UUID.randomUUID();

    private static final UUID ACCOUNT_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final String ACTOR_REF =
            "bank-admin:" + UUID.randomUUID();

    private static final Instant EVENT_AT =
            Instant.parse("2026-12-09T09:00:00Z");

    private static final String REASON =
            "Verified company account ownership";

    /**
     * Valid evidence must preserve all mandatory
     * identifiers and derive the correct audit action.
     */
    @Test
    void shouldCreateValidAuditEvent() {

        var event = event(ACTOR_REF, REASON, 1L);

        assertEquals(BANK_ID, event.bankId());
        assertEquals(COMPANY_ID, event.companyId());
        assertEquals(LINK_ID, event.linkId());
        assertEquals(ACCOUNT_ID, event.accountId());
        assertEquals(CORRELATION_ID, event.correlationId());
        assertEquals(EVENT_AT, event.eventAt());
        assertEquals(ACTOR_REF, event.actorRef());
        assertEquals(REASON, event.reason());
        assertEquals(1L, event.version());

        assertEquals(
                "COMPANY_ACCOUNT_LINK.CREATE",
                event.action()
        );

        assertEquals(
                "COMPANY_ACCOUNT_LINK",
                event.targetType()
        );

        assertEquals("LINKED", event.status());
    }

    /**
     * The original justification must remain unchanged.
     */
    @Test
    void shouldPreserveExactAuditReason() {

        String reason =
                "  Verified account ownership  ";

        var event = event(ACTOR_REF, reason, 1L);

        assertEquals(reason, event.reason());
    }

    /**
     * Every successful creation event requires a
     * trusted bank and company scope.
     */
    @Test
    void shouldRejectMissingBankId() {

        assertThrows(

                NullPointerException.class,

                () -> new CompanyAccountLinkCreatedAudit(

                        null,
                        COMPANY_ID,
                        ACTOR_REF,
                        LINK_ID,
                        ACCOUNT_ID,
                        CORRELATION_ID,
                        EVENT_AT,
                        REASON,
                        1L
                )
        );
    }

    @Test
    void shouldRejectMissingCompanyId() {

        assertThrows(

                NullPointerException.class,

                () -> new CompanyAccountLinkCreatedAudit(

                        BANK_ID,
                        null,
                        ACTOR_REF,
                        LINK_ID,
                        ACCOUNT_ID,
                        CORRELATION_ID,
                        EVENT_AT,
                        REASON,
                        1L
                )
        );
    }

    @Test
    void shouldRejectMissingLinkId() {

        assertThrows(

                NullPointerException.class,

                () -> new CompanyAccountLinkCreatedAudit(

                        BANK_ID,
                        COMPANY_ID,
                        ACTOR_REF,
                        null,
                        ACCOUNT_ID,
                        CORRELATION_ID,
                        EVENT_AT,
                        REASON,
                        1L
                )
        );
    }

    @Test
    void shouldRejectMissingAccountId() {

        assertThrows(

                NullPointerException.class,

                () -> new CompanyAccountLinkCreatedAudit(

                        BANK_ID,
                        COMPANY_ID,
                        ACTOR_REF,
                        LINK_ID,
                        null,
                        CORRELATION_ID,
                        EVENT_AT,
                        REASON,
                        1L
                )
        );
    }

    /**
     * Audit evidence must remain traceable to
     * the originating request.
     */
    @Test
    void shouldRejectMissingCorrelationId() {

        assertThrows(

                NullPointerException.class,

                () -> new CompanyAccountLinkCreatedAudit(

                        BANK_ID,
                        COMPANY_ID,
                        ACTOR_REF,
                        LINK_ID,
                        ACCOUNT_ID,
                        null,
                        EVENT_AT,
                        REASON,
                        1L
                )
        );
    }

    @Test
    void shouldRejectMissingEventTime() {

        assertThrows(

                NullPointerException.class,

                () -> new CompanyAccountLinkCreatedAudit(

                        BANK_ID,
                        COMPANY_ID,
                        ACTOR_REF,
                        LINK_ID,
                        ACCOUNT_ID,
                        CORRELATION_ID,
                        null,
                        REASON,
                        1L
                )
        );
    }

    /**
     * Only newly persisted links can generate
     * a successful creation event.
     */
    @ParameterizedTest
    @ValueSource(longs = {-1L, 0L, 2L})
    void shouldRejectInvalidCreationVersion(long version) {

        assertThrows(

                IllegalArgumentException.class,

                () -> event(
                        ACTOR_REF,
                        REASON,
                        version
                )
        );
    }

    @Test
    void shouldRejectMissingActor() {

        assertThrows(

                IllegalArgumentException.class,

                () -> event(null, REASON, 1L)
        );
    }

    @Test
    void shouldRejectBlankActor() {

        assertThrows(

                IllegalArgumentException.class,

                () -> event("   ", REASON, 1L)
        );
    }

    @Test
    void shouldRejectOversizedActor() {

        assertThrows(

                IllegalArgumentException.class,

                () -> event(
                        "A".repeat(161),
                        REASON,
                        1L
                )
        );
    }

    @Test
    void shouldRejectMissingReason() {

        assertThrows(

                IllegalArgumentException.class,

                () -> event(ACTOR_REF, null, 1L)
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "     ", "abcd"})
    void shouldRejectInvalidReason(String reason) {

        assertThrows(

                IllegalArgumentException.class,

                () -> event(ACTOR_REF, reason, 1L)
        );
    }

    @Test
    void shouldRejectOversizedReason() {

        assertThrows(

                IllegalArgumentException.class,

                () -> event(
                        ACTOR_REF,
                        "A".repeat(241),
                        1L
                )
        );
    }

    /**
     * Reject values that cannot safely be stored
     * in PostgreSQL text or JSONB.
     */
    @Test
    void shouldRejectEmbeddedNullCharacter() {

        assertThrows(

                IllegalArgumentException.class,

                () -> event(
                        ACTOR_REF,
                        "Verified\0 ownership",
                        1L
                )
        );
    }

    @Test
    void shouldRejectMalformedUnicode() {

        String malformedReason =
                "Verified ownership " + (char) 0xD800;

        assertThrows(

                IllegalArgumentException.class,

                () -> event(
                        ACTOR_REF,
                        malformedReason,
                        1L
                )
        );
    }

    @Test
    void shouldRejectMalformedActorEncoding() {

        assertThrows(

                IllegalArgumentException.class,

                () -> event(
                        "bank-admin:\0invalid",
                        REASON,
                        1L
                )
        );
    }

    /**
     * Creates synthetic audit evidence without
     * accessing authentication or persistence systems.
     */
    private CompanyAccountLinkCreatedAudit event(

            String actorRef,

            String reason,

            long version

    ) {

        return new CompanyAccountLinkCreatedAudit(

                BANK_ID,

                COMPANY_ID,

                actorRef,

                LINK_ID,

                ACCOUNT_ID,

                CORRELATION_ID,

                EVENT_AT,

                reason,

                version
        );
    }
}
