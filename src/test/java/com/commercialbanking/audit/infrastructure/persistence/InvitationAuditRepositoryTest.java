package com.commercialbanking.audit.infrastructure.persistence;

import com.commercialbanking.audit.api.InvitationAudit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InvitationAuditRepositoryTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    private AuditLogRepository repository;

    private final UUID auditId = UUID.randomUUID();

    private final UUID bankId = UUID.randomUUID();

    private final UUID companyId = UUID.randomUUID();

    private final UUID memberId = UUID.randomUUID();

    private final UUID invitationId = UUID.randomUUID();

    private final UUID correlationId = UUID.randomUUID();

    private final String actorRef = "company-admin-test";

    private final Instant eventAt =
            Instant.parse("2026-12-09T10:00:00Z");

    @BeforeEach
    void setUp() {

        repository = new AuditLogRepository(
                jdbcTemplate
        );
    }

    @Test
    void initialIssuanceUsesCorrectAuditAction() {

        InvitationAudit event = createEvent(null);

        when(jdbcTemplate.update(
                contains("INSERT INTO public.audit_log"),
                eq(auditId),
                eq(bankId),
                eq(companyId),
                eq(actorRef),
                eq(eventAt.atOffset(ZoneOffset.UTC)),
                eq("INVITATION_ISSUED"),
                eq(invitationId.toString()),
                eq("Company member invitation issued"),
                eq(correlationId),
                isNull(),
                isNull(),
                eq(memberId)
        )).thenReturn(1);

        repository.insertInvitation(auditId, event);

        // Initial issuance must not contain a predecessor.
        verify(jdbcTemplate).update(
                contains("INSERT INTO public.audit_log"),
                eq(auditId),
                eq(bankId),
                eq(companyId),
                eq(actorRef),
                eq(eventAt.atOffset(ZoneOffset.UTC)),
                eq("INVITATION_ISSUED"),
                eq(invitationId.toString()),
                eq("Company member invitation issued"),
                eq(correlationId),
                isNull(),
                isNull(),
                eq(memberId)
        );

        verifyNoMoreInteractions(jdbcTemplate);
    }

    @Test
    void replacementPreservesPreviousInvitationReference() {

        UUID previousInvitationId = UUID.randomUUID();

        InvitationAudit event = createEvent(
                previousInvitationId
        );

        when(jdbcTemplate.update(
                contains("INSERT INTO public.audit_log"),
                eq(auditId),
                eq(bankId),
                eq(companyId),
                eq(actorRef),
                eq(eventAt.atOffset(ZoneOffset.UTC)),
                eq("INVITATION_REPLACED"),
                eq(invitationId.toString()),
                eq("Company member invitation replaced"),
                eq(correlationId),
                eq(previousInvitationId),
                eq(previousInvitationId),
                eq(memberId)
        )).thenReturn(1);

        repository.insertInvitation(auditId, event);

        verify(jdbcTemplate).update(
                contains("INSERT INTO public.audit_log"),
                eq(auditId),
                eq(bankId),
                eq(companyId),
                eq(actorRef),
                eq(eventAt.atOffset(ZoneOffset.UTC)),
                eq("INVITATION_REPLACED"),
                eq(invitationId.toString()),
                eq("Company member invitation replaced"),
                eq(correlationId),
                eq(previousInvitationId),
                eq(previousInvitationId),
                eq(memberId)
        );

        verifyNoMoreInteractions(jdbcTemplate);
    }

    @Test
    void unexpectedInsertCountFailsAuditOperation() {

        InvitationAudit event = createEvent(null);

        when(jdbcTemplate.update(
                contains("INSERT INTO public.audit_log"),
                eq(auditId),
                eq(bankId),
                eq(companyId),
                eq(actorRef),
                eq(eventAt.atOffset(ZoneOffset.UTC)),
                eq("INVITATION_ISSUED"),
                eq(invitationId.toString()),
                eq("Company member invitation issued"),
                eq(correlationId),
                isNull(),
                isNull(),
                eq(memberId)
        )).thenReturn(0);

        // A missing audit record must not be treated as success.
        assertThrows(
                IllegalStateException.class,

                () -> repository.insertInvitation(
                        auditId,
                        event
                )
        );
    }

    private InvitationAudit createEvent(
            UUID previousInvitationId) {

        return new InvitationAudit(
                bankId,
                companyId,
                actorRef,
                memberId,
                invitationId,
                previousInvitationId,
                eventAt,
                correlationId
        );
    }
}