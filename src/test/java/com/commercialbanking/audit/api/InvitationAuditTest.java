package com.commercialbanking.audit.api;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class InvitationAuditTest {

    private final UUID bankId = UUID.randomUUID();

    private final UUID companyId = UUID.randomUUID();

    private final UUID memberId = UUID.randomUUID();

    private final UUID invitationId = UUID.randomUUID();

    private final UUID correlationId = UUID.randomUUID();

    private final String actorRef =
            UUID.randomUUID().toString();

    private final Instant eventAt =
            Instant.parse("2026-12-09T10:00:00Z");

    @Test
    void createsValidInitialIssuanceEvent() {

        InvitationAudit event = createEvent(
                actorRef,
                null
        );

        assertAll(
                () -> assertEquals(
                        bankId, event.bankId()
                ),
                () -> assertEquals(
                        companyId, event.companyId()
                ),
                () -> assertEquals(
                        actorRef, event.actorRef()
                ),
                () -> assertEquals(
                        memberId, event.memberId()
                ),
                () -> assertEquals(
                        invitationId, event.invitationId()
                ),
                () -> assertEquals(
                        eventAt, event.eventAt()
                ),
                () -> assertEquals(
                        correlationId, event.correlationId()
                ),
                () -> assertNull(
                        event.previousInvitationId()
                ),
                () -> assertFalse(
                        event.replacement()
                )
        );
    }

    @Test
    void identifiesIntentionalReplacement() {

        UUID previousInvitationId = UUID.randomUUID();

        InvitationAudit event = createEvent(
                actorRef,
                previousInvitationId
        );

        assertTrue(event.replacement());

        assertEquals(
                previousInvitationId,
                event.previousInvitationId()
        );
    }

    @Test
    void invitationCannotReplaceItself() {

        assertThrows(
                IllegalArgumentException.class,

                () -> createEvent(
                        actorRef,
                        invitationId
                )
        );
    }

    @Test
    void rejectsMissingBankId() {

        assertThrows(
                NullPointerException.class,

                () -> new InvitationAudit(
                        null,
                        companyId,
                        actorRef,
                        memberId,
                        invitationId,
                        null,
                        eventAt,
                        correlationId
                )
        );
    }

    @Test
    void rejectsMissingCompanyId() {

        assertThrows(
                NullPointerException.class,

                () -> new InvitationAudit(
                        bankId,
                        null,
                        actorRef,
                        memberId,
                        invitationId,
                        null,
                        eventAt,
                        correlationId
                )
        );
    }

    @Test
    void rejectsMissingMemberId() {

        assertThrows(
                NullPointerException.class,

                () -> new InvitationAudit(
                        bankId,
                        companyId,
                        actorRef,
                        null,
                        invitationId,
                        null,
                        eventAt,
                        correlationId
                )
        );
    }

    @Test
    void rejectsMissingInvitationId() {

        assertThrows(
                NullPointerException.class,

                () -> new InvitationAudit(
                        bankId,
                        companyId,
                        actorRef,
                        memberId,
                        null,
                        null,
                        eventAt,
                        correlationId
                )
        );
    }

    @Test
    void rejectsMissingTimestamp() {

        assertThrows(
                NullPointerException.class,

                () -> new InvitationAudit(
                        bankId,
                        companyId,
                        actorRef,
                        memberId,
                        invitationId,
                        null,
                        null,
                        correlationId
                )
        );
    }

    @Test
    void rejectsMissingCorrelationId() {

        assertThrows(
                NullPointerException.class,

                () -> new InvitationAudit(
                        bankId,
                        companyId,
                        actorRef,
                        memberId,
                        invitationId,
                        null,
                        eventAt,
                        null
                )
        );
    }

    @Test
    void rejectsNullActorReference() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createEvent(null, null)
        );
    }

    @Test
    void rejectsBlankActorReference() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createEvent("   ", null)
        );
    }

    @Test
    void rejectsOversizedActorReference() {

        assertThrows(
                IllegalArgumentException.class,

                () -> createEvent(
                        "a".repeat(161),
                        null
                )
        );
    }

    @Test
    void rejectsPostgresIncompatibleNullCharacter() {

        assertThrows(
                IllegalArgumentException.class,

                () -> createEvent(
                        "admin\0reference",
                        null
                )
        );
    }

    @Test
    void acceptsMaximumLengthActorReference() {

        String maximumLengthActor = "a".repeat(160);

        InvitationAudit event = createEvent(
                maximumLengthActor,
                null
        );

        assertEquals(
                maximumLengthActor,
                event.actorRef()
        );
    }

    @Test
    void preservesExactActorIdentity() {

        String originalActor = " Company-Admin-ABC ";

        InvitationAudit event = createEvent(
                originalActor,
                null
        );

        // Audit identity must not be silently normalized.
        assertEquals(
                originalActor,
                event.actorRef()
        );
    }

    private InvitationAudit createEvent(
            String actor,
            UUID previousInvitationId) {

        return new InvitationAudit(
                bankId,
                companyId,
                actor,
                memberId,
                invitationId,
                previousInvitationId,
                eventAt,
                correlationId
        );
    }
}