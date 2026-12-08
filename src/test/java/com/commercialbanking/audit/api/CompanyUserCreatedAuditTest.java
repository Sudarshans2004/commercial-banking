package com.commercialbanking.audit.api;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CompanyUserCreatedAuditTest {

    private final UUID bankId = UUID.randomUUID();

    private final UUID companyId = UUID.randomUUID();

    private final UUID memberId = UUID.randomUUID();

    private final UUID correlationId = UUID.randomUUID();

    private final String actorRef =
            UUID.randomUUID().toString();

    private final Instant eventAt =
            Instant.parse("2026-12-08T06:00:00Z");

    @Test
    void createsValidImmutableAuditEvent() {

        CompanyUserCreatedAudit event =
                new CompanyUserCreatedAudit(
                        bankId,
                        companyId,
                        actorRef,
                        memberId,
                        correlationId,
                        eventAt
                );

        // All trusted event attributes must be
        // preserved exactly as supplied.
        assertAll(
                () -> assertEquals(bankId, event.bankId()),
                () -> assertEquals(companyId, event.companyId()),
                () -> assertEquals(actorRef, event.actorRef()),
                () -> assertEquals(memberId, event.memberId()),
                () -> assertEquals(
                        correlationId, event.correlationId()),
                () -> assertEquals(eventAt, event.eventAt())
        );
    }

    @Test
    void rejectsMissingBankId() {

        assertThrows(
                NullPointerException.class,
                () -> new CompanyUserCreatedAudit(
                        null, companyId, actorRef,
                        memberId, correlationId, eventAt
                )
        );
    }

    @Test
    void rejectsMissingCompanyId() {

        assertThrows(
                NullPointerException.class,
                () -> new CompanyUserCreatedAudit(
                        bankId, null, actorRef,
                        memberId, correlationId, eventAt
                )
        );
    }

    @Test
    void rejectsMissingMemberId() {

        assertThrows(
                NullPointerException.class,
                () -> new CompanyUserCreatedAudit(
                        bankId, companyId, actorRef,
                        null, correlationId, eventAt
                )
        );
    }

    @Test
    void rejectsMissingCorrelationId() {

        assertThrows(
                NullPointerException.class,
                () -> new CompanyUserCreatedAudit(
                        bankId, companyId, actorRef,
                        memberId, null, eventAt
                )
        );
    }

    @Test
    void rejectsMissingEventTimestamp() {

        assertThrows(
                NullPointerException.class,
                () -> new CompanyUserCreatedAudit(
                        bankId, companyId, actorRef,
                        memberId, correlationId, null
                )
        );
    }

    @Test
    void rejectsNullActorReference() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createEvent(null)
        );
    }

    @Test
    void rejectsBlankActorReference() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createEvent("   ")
        );
    }

    @Test
    void rejectsOversizedActorReference() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createEvent("a".repeat(161))
        );
    }

    @Test
    void rejectsActorReferenceContainingNullCharacter() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createEvent("admin\0reference")
        );
    }

    @Test
    void acceptsMaximumLengthActorReference() {

        String maximumLengthActor = "a".repeat(160);

        CompanyUserCreatedAudit event =
                createEvent(maximumLengthActor);

        assertEquals(
                maximumLengthActor, event.actorRef());
    }

    @Test
    void preservesExactActorReference() {

        // Audit identity must not be silently trimmed
        // or normalized before persistence.
        String originalActor = " Company-Admin-ABC ";

        CompanyUserCreatedAudit event =
                createEvent(originalActor);

        assertEquals(originalActor, event.actorRef());
    }

    /**
     * Creates an event with otherwise valid attributes
     * to isolate actor-reference validation.
     */
    private CompanyUserCreatedAudit createEvent(
            String actorReference) {

        return new CompanyUserCreatedAudit(
                bankId,
                companyId,
                actorReference,
                memberId,
                correlationId,
                eventAt
        );
    }
}