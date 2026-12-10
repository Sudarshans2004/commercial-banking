package com.commercialbanking.user.persistence;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InvitationRepositoryTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Mock
    private EntityManager entityManager;

    private InvitationRepository repository;

    private UUID companyId;

    private UUID memberId;

    private UUID previousInvitationId;

    private UUID newInvitationId;

    private byte[] digest;

    private String actorRef;

    private static final Instant NOW =
            Instant.parse("2026-12-09T10:00:00Z");

    @BeforeEach
    void setUp() {

        repository = new InvitationRepository(
                jdbcTemplate,
                entityManager
        );

        companyId = UUID.randomUUID();

        memberId = UUID.randomUUID();

        previousInvitationId = UUID.randomUUID();

        newInvitationId = UUID.randomUUID();

        digest = new byte[32];

        actorRef = UUID.randomUUID().toString();
    }

    /**
     * Stubs a successful invitation insert with the expected
     * issuance time and exact 24-hour expiration.
     */
    private void stubSuccessfulInsert() {

        when(jdbcTemplate.update(
                contains("INSERT INTO public.invitation"),
                eq(newInvitationId),
                eq(companyId),
                eq(memberId),
                eq(digest),

                eq(Timestamp.from(
                        NOW.plus(Duration.ofHours(24))
                )),

                eq(actorRef),
                eq(Timestamp.from(NOW))

        )).thenReturn(1);
    }

    @Test
    void initialIssuanceInsertsInvitationWithoutRevocation() {

        stubSuccessfulInsert();

        repository.issue(
                companyId,
                memberId,
                null,
                newInvitationId,
                digest,
                actorRef,
                NOW
        );

        // Initial issuance must not execute a revocation.
        verify(jdbcTemplate).update(
                contains("INSERT INTO public.invitation"),
                eq(newInvitationId),
                eq(companyId),
                eq(memberId),
                eq(digest),

                eq(Timestamp.from(
                        NOW.plus(Duration.ofHours(24))
                )),

                eq(actorRef),
                eq(Timestamp.from(NOW))
        );

        verifyNoMoreInteractions(jdbcTemplate);
    }

    @Test
    void replacementRevokesPreviousInvitationBeforeInsert() {

        when(jdbcTemplate.update(
                contains("UPDATE public.invitation"),
                eq(companyId),
                eq(memberId),
                eq(previousInvitationId)

        )).thenReturn(1);

        stubSuccessfulInsert();

        repository.issue(
                companyId,
                memberId,
                previousInvitationId,
                newInvitationId,
                digest,
                actorRef,
                NOW
        );

        // Verify SQL order to protect the partial unique index.
        InOrder order = inOrder(jdbcTemplate);

        order.verify(jdbcTemplate).update(
                contains("UPDATE public.invitation"),
                eq(companyId),
                eq(memberId),
                eq(previousInvitationId)
        );

        order.verify(jdbcTemplate).update(
                contains("INSERT INTO public.invitation"),
                eq(newInvitationId),
                eq(companyId),
                eq(memberId),
                eq(digest),

                eq(Timestamp.from(
                        NOW.plus(Duration.ofHours(24))
                )),

                eq(actorRef),
                eq(Timestamp.from(NOW))
        );

        order.verifyNoMoreInteractions();
    }

    @Test
    void replacementFailsWhenPreviousInvitationCannotBeRevoked() {

        when(jdbcTemplate.update(
                contains("UPDATE public.invitation"),
                eq(companyId),
                eq(memberId),
                eq(previousInvitationId)

        )).thenReturn(0);

        assertThrows(
                IllegalStateException.class,

                () -> repository.issue(
                        companyId,
                        memberId,
                        previousInvitationId,
                        newInvitationId,
                        digest,
                        actorRef,
                        NOW
                )
        );

        // The repository must stop before inserting a replacement.
        verify(jdbcTemplate).update(
                contains("UPDATE public.invitation"),
                eq(companyId),
                eq(memberId),
                eq(previousInvitationId)
        );

        verifyNoMoreInteractions(jdbcTemplate);
    }

    @Test
    void rejectsInvalidDigestBeforeExecutingDatabaseOperations() {

        byte[] invalidDigest = new byte[16];

        assertThrows(
                IllegalArgumentException.class,

                () -> repository.issue(
                        companyId,
                        memberId,
                        previousInvitationId,
                        newInvitationId,
                        invalidDigest,
                        actorRef,
                        NOW
                )
        );

        // Invalid inputs must not revoke an existing invitation.
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void rejectsMissingDigest() {

        assertThrows(
                IllegalArgumentException.class,

                () -> repository.issue(
                        companyId,
                        memberId,
                        null,
                        newInvitationId,
                        null,
                        actorRef,
                        NOW
                )
        );

        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void rejectsBlankActorReference() {

        assertThrows(
                IllegalArgumentException.class,

                () -> repository.issue(
                        companyId,
                        memberId,
                        null,
                        newInvitationId,
                        digest,
                        " ",
                        NOW
                )
        );

        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void replacementMustUseDifferentInvitationId() {

        assertThrows(
                IllegalArgumentException.class,

                () -> repository.issue(
                        companyId,
                        memberId,
                        previousInvitationId,
                        previousInvitationId,
                        digest,
                        actorRef,
                        NOW
                )
        );

        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void insertionMustAffectExactlyOneRow() {

        when(jdbcTemplate.update(
                contains("INSERT INTO public.invitation"),
                eq(newInvitationId),
                eq(companyId),
                eq(memberId),
                eq(digest),

                eq(Timestamp.from(
                        NOW.plus(Duration.ofHours(24))
                )),

                eq(actorRef),
                eq(Timestamp.from(NOW))

        )).thenReturn(0);

        assertThrows(
                IllegalStateException.class,

                () -> repository.issue(
                        companyId,
                        memberId,
                        null,
                        newInvitationId,
                        digest,
                        actorRef,
                        NOW
                )
        );
    }

    @Test
    void currentReturnsExistingIssuedInvitation() {

        when(jdbcTemplate.queryForList(
                contains("FROM public.invitation"),
                eq(UUID.class),
                eq(companyId),
                eq(memberId)

        )).thenReturn(List.of(previousInvitationId));

        assertEquals(
                previousInvitationId,
                repository.current(companyId, memberId)
        );
    }

    @Test
    void currentReturnsNullWhenNoIssuedInvitationExists() {

        when(jdbcTemplate.queryForList(
                contains("FROM public.invitation"),
                eq(UUID.class),
                eq(companyId),
                eq(memberId)

        )).thenReturn(List.of());

        assertNull(
                repository.current(companyId, memberId)
        );
    }

    @Test
    void missingScopedMemberStopsEligibilityLookup() {

        when(jdbcTemplate.queryForList(
                contains("FOR UPDATE OF u"),
                eq(UUID.class),
                eq(companyId),
                eq(memberId)

        )).thenReturn(List.of());

        assertTrue(
                repository.lock(companyId, memberId).isEmpty()
        );

        // Do not perform another query for an unavailable member.
        verify(jdbcTemplate).queryForList(
                contains("FOR UPDATE OF u"),
                eq(UUID.class),
                eq(companyId),
                eq(memberId)
        );

        verifyNoMoreInteractions(jdbcTemplate);
    }

    @Test
    void activeReturnsTrueForEligibleCompany() {

        UUID bankId = UUID.randomUUID();

        when(jdbcTemplate.queryForList(
                contains("FROM public.company"),
                eq(UUID.class),
                eq(bankId),
                eq(companyId)

        )).thenReturn(List.of(companyId));

        assertTrue(
                repository.active(bankId, companyId)
        );
    }

    @Test
    void activeReturnsFalseForUnavailableCompany() {

        UUID bankId = UUID.randomUUID();

        when(jdbcTemplate.queryForList(
                contains("FROM public.company"),
                eq(UUID.class),
                eq(bankId),
                eq(companyId)

        )).thenReturn(List.of());

        assertFalse(
                repository.active(bankId, companyId)
        );
    }
}