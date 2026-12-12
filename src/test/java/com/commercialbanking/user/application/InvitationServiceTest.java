package com.commercialbanking.user.application;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.InvitationAudit;

import com.commercialbanking.common.idempotency.CommandResult;
import com.commercialbanking.common.idempotency.CommandScope;
import com.commercialbanking.common.idempotency.IdempotencyConflictException;
import com.commercialbanking.common.idempotency.IdempotencyService;

import com.commercialbanking.user.application.port.CompanyUserCreationAuthority;
import com.commercialbanking.user.application.port.CompanyUserCreationAuthority.CreationScope;
import com.commercialbanking.user.application.port.CompanyUserSessionActivity;
import com.commercialbanking.user.application.port.InvitationDispatch;

import com.commercialbanking.user.domain.InvitationDeliveryState;
import com.commercialbanking.user.domain.InvitationStatus;

import com.commercialbanking.user.persistence.Invitation;
import com.commercialbanking.user.persistence.InvitationRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InvitationServiceTest {

    private static final Instant NOW =
            Instant.parse("2026-12-09T10:00:00Z");

    private static final Instant EXPIRES_AT =
            NOW.plus(Duration.ofHours(24));

    private static final String KEY =
            "invitation-command-test";

    private static final String EMAIL =
            "member@example.test";

    @Mock
    private CompanyUserCreationAuthority authority;

    @Mock
    private CompanyUserSessionActivity sessionActivity;

    @Mock
    private InvitationRepository invitations;

    @Mock
    private IdempotencyService receipts;

    @Mock
    private AuditPort audit;

    @Mock
    private ObjectProvider<InvitationDispatch> dispatchers;

    @Mock
    private ObjectProvider<Clock> clocks;

    @Mock
    private InvitationDispatch dispatcher;

    private InvitationService service;

    private UUID bankId;

    private UUID companyId;

    private UUID memberId;

    private UUID correlationId;

    private CreationScope scope;

    @BeforeEach
    void setUp() {

        bankId = UUID.randomUUID();

        companyId = UUID.randomUUID();

        memberId = UUID.randomUUID();

        correlationId = UUID.randomUUID();

        scope = new CreationScope(
                bankId,
                companyId,
                UUID.randomUUID().toString()
        );

        when(clocks.getIfAvailable(any()))
                .thenReturn(
                        Clock.fixed(NOW, ZoneOffset.UTC)
                );

        service = new InvitationService(
                authority,
                sessionActivity,
                invitations,
                receipts,
                audit,
                dispatchers,
                clocks
        );

        // Simulate Spring transaction synchronization.
        //
        // This does not create a real database transaction.
        // Actual commit and rollback behavior will be
        // verified using PostgreSQL integration tests.
        TransactionSynchronizationManager
                .initSynchronization();

        TransactionSynchronizationManager
                .setActualTransactionActive(true);
    }

    @AfterEach
    void tearDown() {

        // Prevent transaction synchronization state from
        // leaking into other tests in the shared UIT suite.
        TransactionSynchronizationManager.clear();
    }

    @Test
    void unauthorizedAdministratorCannotIssueInvitation() {

        when(authority.requireCreationScope())
                .thenThrow(
                        new AccessDeniedException(
                                "Authority denied"
                        )
                );

        assertThrows(
                AccessDeniedException.class,
                () -> issue(null, currentTags())
        );

        verifyNoInteractions(
                invitations,
                receipts,
                audit,
                dispatcher,
                sessionActivity
        );
    }

    @Test
    void missingOrForeignMemberReturnsNotFound() {

        when(authority.requireCreationScope())
                .thenReturn(scope);

        when(invitations.lock(companyId, memberId))
                .thenReturn(Optional.empty());

        MemberCommandException failure =
                assertThrows(
                        MemberCommandException.class,
                        () -> issue(null, currentTags())
                );

        assertEquals(404, failure.getStatus());

        verifyNoInteractions(
                receipts,
                audit,
                dispatcher,
                sessionActivity
        );
    }

    @Test
    void ineligibleMemberCannotReceiveInvitation() {

        when(authority.requireCreationScope())
                .thenReturn(scope);

        when(invitations.lock(companyId, memberId))
                .thenReturn(
                        Optional.of(
                                new InvitationRepository.Target(
                                        EMAIL,
                                        1L,
                                        false
                                )
                        )
                );

        MemberCommandException failure =
                assertThrows(
                        MemberCommandException.class,
                        () -> issue(null, currentTags())
                );

        assertEquals(409, failure.getStatus());

        verifyNoInteractions(
                receipts,
                audit,
                dispatcher
        );
    }

    @Test
    void missingIfMatchRejectsFreshCommand() {

        stubEligibleMember();
        stubFreshCommand();

        MemberCommandException failure =
                assertThrows(
                        MemberCommandException.class,
                        () -> issue(null, List.of())
                );

        assertEquals(428, failure.getStatus());

        verifyNoInteractions(audit, dispatcher);
    }

    @Test
    void staleMemberVersionRejectsFreshCommand() {

        stubEligibleMember();
        stubFreshCommand();

        MemberCommandException failure =
                assertThrows(
                        MemberCommandException.class,

                        () -> issue(
                                null,
                                List.of(
                                        MemberVersionTag.format(
                                                memberId,
                                                2L
                                        )
                                )
                        )
                );

        assertEquals(412, failure.getStatus());

        verifyNoInteractions(audit, dispatcher);
    }

    @Test
    void initialIssuanceCannotSilentlyReplaceExistingIssue() {

        stubEligibleMember();
        stubFreshCommand();

        when(invitations.current(companyId, memberId))
                .thenReturn(UUID.randomUUID());

        MemberCommandException failure =
                assertThrows(
                        MemberCommandException.class,
                        () -> issue(null, currentTags())
                );

        assertEquals(409, failure.getStatus());

        verifyNoInteractions(audit, dispatcher);
    }

    @Test
    void missingDispatcherPreventsInvitationCreation() {

        stubEligibleMember();
        stubFreshCommand();

        when(dispatchers.getIfUnique())
                .thenReturn(null);

        MemberCommandException failure =
                assertThrows(
                        MemberCommandException.class,
                        () -> issue(null, currentTags())
                );

        assertEquals(503, failure.getStatus());

        verifyNoInteractions(
                audit,
                dispatcher,
                sessionActivity
        );
    }

    @Test
    void freshIssuancePersistsDigestAndDispatchesAfterCommit() {

        stubEligibleMember();
        stubFreshCommand();
        stubAvailableDispatcher();
        stubInvitationMetadata();

        Invitation.Metadata result =
                issue(null, currentTags());

        // Capture the digest sent to persistence.
        ArgumentCaptor<byte[]> digestCaptor =
                ArgumentCaptor.forClass(byte[].class);

        verify(invitations).issue(
                eq(companyId),
                eq(memberId),
                isNull(),
                eq(result.id()),
                digestCaptor.capture(),
                eq(scope.actorRef()),
                eq(NOW)
        );

        assertEquals(
                32,
                digestCaptor.getValue().length
        );

        ArgumentCaptor<InvitationAudit> auditCaptor =
                ArgumentCaptor.forClass(
                        InvitationAudit.class
                );

        verify(audit).appendInvitationSuccess(
                auditCaptor.capture()
        );

        assertEquals(
                result.id(),
                auditCaptor.getValue().invitationId()
        );

        assertNull(
                auditCaptor.getValue().previousInvitationId()
        );

        verify(sessionActivity).recordCreationActivity();

        assertEquals(
                InvitationDeliveryState.PENDING,
                result.deliveryState()
        );

        // No provider dispatch before successful commit.
        verify(dispatcher, never()).dispatch(
                any(),
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );

        assertEquals(
                1,
                TransactionSynchronizationManager
                        .getSynchronizations().size()
        );

        // Simulate the successful commit callback.
        triggerAfterCommit();

        ArgumentCaptor<String> tokenCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(dispatcher).dispatch(
                eq(bankId),
                eq(companyId),
                eq(memberId),
                eq(result.id()),
                eq(EMAIL),
                tokenCaptor.capture(),
                eq(EXPIRES_AT)
        );

        // The credential handed to the dispatcher must
        // match the digest previously sent to PostgreSQL.
        assertArrayEquals(
                digestCaptor.getValue(),
                InvitationTokenGenerator.digest(
                        tokenCaptor.getValue()
                )
        );
    }

    @Test
    void replacementPreservesExpectedPreviousIssue() {

        stubEligibleMember();
        stubFreshCommand();
        stubAvailableDispatcher();
        stubInvitationMetadata();

        UUID previousInvitationId =
                UUID.randomUUID();

        when(invitations.current(companyId, memberId))
                .thenReturn(previousInvitationId);

        Invitation.Metadata result = issue(
                previousInvitationId,
                currentTags()
        );

        assertNotEquals(
                previousInvitationId,
                result.id()
        );

        verify(invitations).issue(
                eq(companyId),
                eq(memberId),
                eq(previousInvitationId),
                eq(result.id()),
                any(byte[].class),
                eq(scope.actorRef()),
                eq(NOW)
        );

        ArgumentCaptor<InvitationAudit> captor =
                ArgumentCaptor.forClass(
                        InvitationAudit.class
                );

        verify(audit).appendInvitationSuccess(
                captor.capture()
        );

        assertEquals(
                previousInvitationId,
                captor.getValue().previousInvitationId()
        );

        assertTrue(captor.getValue().replacement());
    }

    @Test
    void idempotentReplayDoesNotGenerateAnotherInvitation() {

        stubEligibleMember();
        stubInvitationMetadata();

        UUID retainedId = UUID.randomUUID();

        when(receipts.executeOnce(
                any(CommandScope.class),
                eq(KEY),
                any(byte[].class),
                any(Runnable.class),
                any(),
                any()
        )).thenAnswer(invocation -> {

            Runnable authorize =
                    invocation.getArgument(3);

            Consumer<CommandResult> authorizeReplay =
                    invocation.getArgument(4);

            authorize.run();

            CommandResult retained =
                    new CommandResult(
                            retainedId.toString(),
                            201
                    );

            authorizeReplay.accept(retained);

            // Simulate the existing receipt branch.
            // Do not execute the fresh-command callback.
            return retained;
        });

        Invitation.Metadata result =
                issue(null, List.of());

        assertEquals(retainedId, result.id());

        verify(invitations, never()).issue(
                any(),
                any(),
                any(),
                any(),
                any(byte[].class),
                anyString(),
                any()
        );

        verifyNoInteractions(
                audit,
                dispatchers,
                dispatcher
        );

        assertTrue(
                TransactionSynchronizationManager
                        .getSynchronizations().isEmpty()
        );

        verify(sessionActivity).recordCreationActivity();
    }

    @Test
    void conflictingReceiptReturnsStateConflict() {

        stubEligibleMember();

        when(receipts.executeOnce(
                any(CommandScope.class),
                eq(KEY),
                any(byte[].class),
                any(Runnable.class),
                any(),
                any()
        )).thenThrow(
                new IdempotencyConflictException(
                        "Conflicting command"
                )
        );

        MemberCommandException failure =
                assertThrows(
                        MemberCommandException.class,
                        () -> issue(null, currentTags())
                );

        assertEquals(409, failure.getStatus());

        verifyNoInteractions(audit, dispatcher);
    }

    @Test
    void auditFailurePreventsDeliveryRegistration() {

        stubEligibleMember();
        stubFreshCommand();
        stubAvailableDispatcher();

        doThrow(
                new IllegalStateException(
                        "Simulated audit failure"
                )
        ).when(audit).appendInvitationSuccess(any());

        MemberCommandException failure =
                assertThrows(
                        MemberCommandException.class,
                        () -> issue(null, currentTags())
                );

        assertEquals(503, failure.getStatus());

        assertTrue(
                TransactionSynchronizationManager
                        .getSynchronizations().isEmpty()
        );

        verify(dispatcher, never()).dispatch(
                any(),
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );
    }

    @Test
    void rolledBackSessionRejectionDoesNotDispatchInvitation() {

        stubEligibleMember();
        stubFreshCommand();
        stubAvailableDispatcher();
        stubInvitationMetadata();

        doThrow(
                new AccessDeniedException(
                        "Session revoked"
                )
        ).when(sessionActivity).recordCreationActivity();

        assertThrows(
                AccessDeniedException.class,
                () -> issue(null, currentTags())
        );

        // Simulate transaction rollback, rather than
        // invoking the successful afterCommit callback.
        TransactionSynchronizationManager
                .getSynchronizations()
                .forEach(
                        synchronization ->
                                synchronization.afterCompletion(
                                        TransactionSynchronization
                                                .STATUS_ROLLED_BACK
                                )
                );

        verify(dispatcher, never()).dispatch(
                any(),
                any(),
                any(),
                any(),
                anyString(),
                anyString(),
                any()
        );
    }

    @Test
    void invalidIdempotencyKeyIsRejectedBeforePersistence() {

        when(authority.requireCreationScope())
                .thenReturn(scope);

        MemberCommandException failure =
                assertThrows(
                        MemberCommandException.class,

                        () -> service.issue(
                                memberId,
                                null,
                                "invalid,key",
                                currentTags(),
                                correlationId
                        )
                );

        assertEquals(400, failure.getStatus());

        verifyNoInteractions(
                invitations,
                receipts,
                audit,
                dispatcher
        );
    }

    // ---------- Shared test helpers ----------

    private Invitation.Metadata issue(
            UUID previousInvitationId,
            List<String> tags) {

        return service.issue(
                memberId,
                previousInvitationId,
                KEY,
                tags,
                correlationId
        );
    }

    private List<String> currentTags() {

        return List.of(
                MemberVersionTag.format(memberId, 1L)
        );
    }

    private void stubEligibleMember() {

        when(authority.requireCreationScope())
                .thenReturn(scope);

        when(invitations.lock(companyId, memberId))
                .thenReturn(
                        Optional.of(
                                new InvitationRepository.Target(
                                        EMAIL,
                                        1L,
                                        true
                                )
                        )
                );
    }

    private void stubFreshCommand() {

        when(receipts.executeOnce(
                any(CommandScope.class),
                eq(KEY),
                any(byte[].class),
                any(Runnable.class),
                any(),
                any()
        )).thenAnswer(invocation -> {

            Runnable authorize =
                    invocation.getArgument(3);

            Supplier<CommandResult> execute =
                    invocation.getArgument(5);

            authorize.run();

            // Simulate execution of the fresh business command.
            return execute.get();
        });
    }

    private void stubAvailableDispatcher() {

        when(dispatchers.getIfUnique())
                .thenReturn(dispatcher);

        when(dispatcher.available())
                .thenReturn(true);
    }

    private void stubInvitationMetadata() {

        when(invitations.get(
                eq(companyId),
                eq(memberId),
                any(UUID.class)
        )).thenAnswer(invocation -> {

            UUID id = invocation.getArgument(2);

            Invitation entity =
                    mock(Invitation.class);

            lenient().when(entity.metadata())
                    .thenReturn(
                            new Invitation.Metadata(
                                    id,
                                    InvitationStatus.ISSUED,
                                    InvitationDeliveryState.PENDING,
                                    EXPIRES_AT
                            )
                    );
            return entity;
        });
    }

    private void triggerAfterCommit() {

        TransactionSynchronizationManager
                .getSynchronizations()
                .forEach(
                        TransactionSynchronization::afterCommit
                );
    }
}