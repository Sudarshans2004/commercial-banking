
package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.CompanyAccountLink;

import com.commercialbanking.account.infrastructure.persistence.CompanyAccountLinkRepository;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.CompanyAccountLinkCreatedAudit;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.common.idempotency.CommandDigests;
import com.commercialbanking.common.idempotency.CommandReceipt;
import com.commercialbanking.common.idempotency.CommandReceiptRepository;
import com.commercialbanking.common.idempotency.CommandResult;
import com.commercialbanking.common.idempotency.CommandScope;
import com.commercialbanking.common.idempotency.CommandTransactionLock;
import com.commercialbanking.common.idempotency.IdempotencyConflictException;
import com.commercialbanking.common.idempotency.IdempotencyService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Application-service tests for company account linking.
 *
 * Uses the actual shared IdempotencyService to exercise
 * its execution and replay branches.
 *
 * Persistence, resource authorization and database
 * synchronization are mocked in this unit test.
 *
 * Actual transactions and rollback are verified
 * separately in PostgreSQL integration tests.
 */
class CompanyAccountLinkCreationServiceTest {

    private static final UUID BANK_ID = UUID.randomUUID();

    private CompanyAccountLinkDenialAudit denialAudit;

    private static final UUID ADMIN_ID = UUID.randomUUID();

    private static final UUID COMPANY_ID = UUID.randomUUID();

    private static final UUID ACCOUNT_ID = UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final UUID ORIGINAL_LINK_ID =
            UUID.randomUUID();

    private static final String KEY = "LINK-CREATE-001";

    private static final String REASON =
            "Verified company account ownership";

    private static final Instant NOW =
            Instant.parse("2026-12-09T10:00:00Z");

    private static final BankActor ACTOR =
            new BankActor(BANK_ID, ADMIN_ID);

    private BankScopePolicy bankScopePolicy;

    private CompanyAccountLinkEligibility eligibility;

    private CompanyAccountLinkRepository linkRepository;

    private CommandReceiptRepository receiptRepository;

    private CommandTransactionLock transactionLock;

    private AuditPort auditPort;

    private CompanyAccountLinkCreationService service;

    @BeforeEach
    void setUp() {

        bankScopePolicy = mock(BankScopePolicy.class);

        eligibility = mock(
                CompanyAccountLinkEligibility.class
        );

        linkRepository = mock(
                CompanyAccountLinkRepository.class
        );

        receiptRepository = mock(
                CommandReceiptRepository.class
        );

        transactionLock = mock(
                CommandTransactionLock.class
        );

        auditPort = mock(AuditPort.class);

        denialAudit = mock(CompanyAccountLinkDenialAudit.class);
        IdempotencyService idempotencyService =
                new IdempotencyService(
                        receiptRepository,
                        transactionLock
                );

        service = new CompanyAccountLinkCreationService(
                bankScopePolicy,
                eligibility,
                linkRepository,
                idempotencyService,
                auditPort,
                denialAudit
        );

        when(bankScopePolicy.resolveActor())
                .thenReturn(ACTOR);

        when(transactionLock.currentTime())
                .thenReturn(NOW);

        when(receiptRepository.findByScopeAndKey(
                any(CommandScope.class),
                any(byte[].class)
        )).thenReturn(Optional.empty());
    }

    /**
     * A new command must insert a digital link,
     * append mandatory audit evidence and retain
     * the successful command receipt.
     */
    @Test
    void shouldCreateLinkAuditAndReceiptInOrder() {

        simulatePersistedVersion();

        CommandResult result = service.create(
                command(),
                KEY,
                CORRELATION_ID
        );

        ArgumentCaptor<CompanyAccountLink> linkCaptor =
                ArgumentCaptor.forClass(
                        CompanyAccountLink.class
                );

        ArgumentCaptor<CompanyAccountLinkCreatedAudit>
                auditCaptor =
                ArgumentCaptor.forClass(
                        CompanyAccountLinkCreatedAudit.class
                );

        ArgumentCaptor<CommandReceipt> receiptCaptor =
                ArgumentCaptor.forClass(CommandReceipt.class);

        /*
         * The business mutation and mandatory audit
         * must finish before receipt insertion.
         */
        InOrder order = inOrder(
                eligibility,
                linkRepository,
                auditPort,
                receiptRepository
        );

        order.verify(eligibility)
                .requireLinkable(ACTOR, command());

        order.verify(linkRepository)
                .insert(linkCaptor.capture());

        order.verify(linkRepository).flush();

        order.verify(auditPort)
                .appendCompanyAccountLinkCreationSuccess(
                        auditCaptor.capture()
                );

        order.verify(receiptRepository)
                .insert(receiptCaptor.capture());

        CompanyAccountLink link = linkCaptor.getValue();

        CompanyAccountLinkCreatedAudit event =
                auditCaptor.getValue();

        CommandReceipt receipt =
                receiptCaptor.getValue();

        assertTrue(link.isLinked());

        assertEquals(BANK_ID, link.getBankId());
        assertEquals(COMPANY_ID, link.getCompanyId());
        assertEquals(ACCOUNT_ID, link.getAccountId());
        assertEquals(ACTOR.actorRef(), link.getCreatedBy());
        assertEquals(REASON, link.getReason());
        assertEquals(1L, link.getVersion().longValue());

        assertEquals(link.getId(), event.linkId());
        assertEquals(BANK_ID, event.bankId());
        assertEquals(COMPANY_ID, event.companyId());
        assertEquals(ACCOUNT_ID, event.accountId());
        assertEquals(CORRELATION_ID, event.correlationId());
        assertEquals(REASON, event.reason());
        assertEquals(1L, event.version());

        assertEquals(
                link.getId().toString(),
                result.resultRef()
        );

        assertEquals(201, result.responseStatus());

        // Verify complete retained command scope.
        assertEquals(BANK_ID, receipt.getBankId());
        assertEquals(COMPANY_ID, receipt.getCompanyId());
        assertEquals(ACTOR.actorRef(), receipt.getActorRef());
        assertEquals(scope().route(), receipt.getRoute());

        assertArrayEquals(
                CommandDigests.keyDigest(KEY),
                receipt.getKeyDigest()
        );

        assertArrayEquals(
                CompanyAccountLinkDigest.compute(command()),
                receipt.getBodyDigest()
        );

        assertEquals(
                result.resultRef(),
                receipt.getResultRef()
        );

        assertEquals(201, receipt.getResponseStatus());
    }

    /**
     * A valid retry returns the original result
     * without applying new-creation restrictions.
     */
    @Test
    void shouldReplayWithoutCreatingAnotherLink() {

        retainReceipt(
                command(),
                ORIGINAL_LINK_ID.toString(),
                201,
                NOW.minusSeconds(60)
        );

        when(linkRepository.findByIdAndCompanyIdAndBankId(
                ORIGINAL_LINK_ID,
                COMPANY_ID,
                BANK_ID
        )).thenReturn(Optional.of(originalLink(ACCOUNT_ID)));

        CommandResult result = service.create(
                command(),
                KEY,
                CORRELATION_ID
        );

        assertEquals(
                ORIGINAL_LINK_ID.toString(),
                result.resultRef()
        );

        assertEquals(201, result.responseStatus());

        /*
         * Initial scope authorization and the shared
         * service's two authorization callbacks.
         */
        verify(eligibility, times(3))
                .requireVisible(ACTOR, command());

        verify(eligibility, never())
                .requireLinkable(any(), any());

        verifyNoMutation();
    }

    /**
     * Changing the canonical request with the same
     * scoped retry key must not execute a new mutation.
     */
    @Test
    void shouldRejectChangedRequestWithSameKey() {

        retainReceipt(
                command(),
                ORIGINAL_LINK_ID.toString(),
                201,
                NOW.minusSeconds(60)
        );

        var changedCommand =
                new CompanyAccountLinkCreateCommand(
                        COMPANY_ID,
                        ACCOUNT_ID,
                        "Different approved justification"
                );

        assertThrows(
                IdempotencyConflictException.class,
                () -> service.create(
                        changedCommand,
                        KEY,
                        CORRELATION_ID
                )
        );

        verify(eligibility, never())
                .requireLinkable(any(), any());

        verifyNoMutation();
    }

    /**
     * At the exact 24-hour boundary, the previous
     * receipt is outside its permitted replay window.
     */
    @Test
    void shouldRejectExpiredReceipt() {

        retainReceipt(
                command(),
                ORIGINAL_LINK_ID.toString(),
                201,
                NOW.minusSeconds(86400)
        );

        assertThrows(
                IdempotencyConflictException.class,
                () -> service.create(
                        command(),
                        KEY,
                        CORRELATION_ID
                )
        );

        verifyNoMutation();
    }

    /**
     * A caller without current authority must not
     * obtain retained receipt information.
     */
    @Test
    void shouldRejectUnauthorizedCommandBeforeReceiptLookup() {

        doThrow(new UnauthorizedBankAdminException(
                "Current authority required"
        )).when(eligibility)
                .requireVisible(ACTOR, command());

        assertThrows(
                UnauthorizedBankAdminException.class,
                () -> service.create(
                        command(),
                        KEY,
                        CORRELATION_ID
                )
        );

        verifyNoInteractions(
                receiptRepository,
                transactionLock,
                linkRepository,
                auditPort
        );
    }

    /**
     * A receipt is not itself sufficient authorization.
     *
     * The retained result must resolve within the
     * authenticated bank and requested company.
     */
    @Test
    void shouldRejectMissingOriginalLinkOnReplay() {

        retainReceipt(
                command(),
                ORIGINAL_LINK_ID.toString(),
                201,
                NOW.minusSeconds(60)
        );

        when(linkRepository.findByIdAndCompanyIdAndBankId(
                ORIGINAL_LINK_ID,
                COMPANY_ID,
                BANK_ID
        )).thenReturn(Optional.empty());

        assertThrows(
                BankAccountNotFoundException.class,
                () -> service.create(
                        command(),
                        KEY,
                        CORRELATION_ID
                )
        );

        verifyNoMutation();
    }

    /**
     * The retained result must refer to the same
     * source account represented by the command.
     */
    @Test
    void shouldRejectMismatchedOriginalAccount() {

        retainReceipt(
                command(),
                ORIGINAL_LINK_ID.toString(),
                201,
                NOW.minusSeconds(60)
        );

        when(linkRepository.findByIdAndCompanyIdAndBankId(
                ORIGINAL_LINK_ID,
                COMPANY_ID,
                BANK_ID
        )).thenReturn(Optional.of(
                originalLink(UUID.randomUUID())
        ));

        assertThrows(
                BankAccountNotFoundException.class,
                () -> service.create(
                        command(),
                        KEY,
                        CORRELATION_ID
                )
        );

        verifyNoMutation();
    }

    /**
     * A malformed retained resource reference
     * represents an internal integrity failure.
     */
    @Test
    void shouldRejectInvalidReceiptReference() {

        retainReceipt(
                command(),
                "invalid-link-reference",
                201,
                NOW.minusSeconds(60)
        );

        assertThrows(
                IllegalStateException.class,
                () -> service.create(
                        command(),
                        KEY,
                        CORRELATION_ID
                )
        );

        verifyNoInteractions(linkRepository);

        verifyNoMutation();
    }

    /**
     * Creation receipts must retain the original
     * successful HTTP 201 response status.
     */
    @Test
    void shouldRejectInvalidCreationReceiptStatus() {

        retainReceipt(
                command(),
                ORIGINAL_LINK_ID.toString(),
                200,
                NOW.minusSeconds(60)
        );

        assertThrows(
                IllegalStateException.class,
                () -> service.create(
                        command(),
                        KEY,
                        CORRELATION_ID
                )
        );

        verifyNoMutation();
    }

    /**
     * Mandatory audit failure must prevent successful
     * receipt insertion.
     *
     * Actual rollback of the flushed link is verified
     * separately through PostgreSQL integration testing.
     */
    @Test
    void shouldPropagateAuditFailureWithoutReceipt() {

        simulatePersistedVersion();

        var failure =
                new DataAccessResourceFailureException(
                        "Simulated audit failure"
                );

        doThrow(failure).when(auditPort)
                .appendCompanyAccountLinkCreationSuccess(
                        any(CompanyAccountLinkCreatedAudit.class)
                );

        var exception = assertThrows(
                DataAccessResourceFailureException.class,
                () -> service.create(
                        command(),
                        KEY,
                        CORRELATION_ID
                )
        );

        assertSame(failure, exception);

        verify(linkRepository).flush();

        verify(receiptRepository, never())
                .insert(any(CommandReceipt.class));
    }

    /**
     * A failed link INSERT or flush must not produce
     * success audit evidence or a successful receipt.
     */
    @Test
    void shouldPropagateFlushFailureWithoutAuditOrReceipt() {

        var failure =
                new DataAccessResourceFailureException(
                        "Simulated link persistence failure"
                );

        doThrow(failure).when(linkRepository).flush();

        assertSame(
                failure,
                assertThrows(
                        DataAccessResourceFailureException.class,
                        () -> service.create(
                                command(),
                                KEY,
                                CORRELATION_ID
                        )
                )
        );

        verifyNoInteractions(auditPort);

        verify(receiptRepository, never())
                .insert(any(CommandReceipt.class));
    }

    /**
     * Reject an invalid retry key before acquiring
     * ownership locks or querying command receipts.
     */
    @Test
    void shouldRejectInvalidIdempotencyKey() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.create(
                        command(),
                        "invalid key",
                        CORRELATION_ID
                )
        );

        verifyNoInteractions(
                eligibility,
                receiptRepository,
                transactionLock,
                linkRepository,
                auditPort
        );
    }

    /**
     * Simulates Hibernate's initial persisted version.
     *
     * This is test-only behavior because the mocked
     * repository does not execute JPA lifecycle callbacks.
     */
    private void simulatePersistedVersion() {

        doAnswer(invocation -> {

            CompanyAccountLink link =
                    invocation.getArgument(0);

            ReflectionTestUtils.setField(
                    link,
                    "version",
                    1L
            );

            return null;

        }).when(linkRepository)
                .insert(any(CompanyAccountLink.class));
    }

    private void retainReceipt(
            CompanyAccountLinkCreateCommand originalCommand,
            String resultRef,
            int responseStatus,
            Instant createdAt
    ) {

        CommandReceipt receipt = CommandReceipt.success(
                UUID.randomUUID(),
                scope(),
                CommandDigests.keyDigest(KEY),
                CompanyAccountLinkDigest.compute(
                        originalCommand
                ),
                resultRef,
                responseStatus,
                createdAt
        );

        when(receiptRepository.findByScopeAndKey(
                eq(scope()),
                any(byte[].class)
        )).thenReturn(Optional.of(receipt));
    }

    private CompanyAccountLink originalLink(
            UUID accountId
    ) {

        return CompanyAccountLink.link(
                ORIGINAL_LINK_ID,
                BANK_ID,
                COMPANY_ID,
                accountId,
                ACTOR.actorRef(),
                REASON,
                NOW.minusSeconds(60)
        );
    }

    private CommandScope scope() {

        return new CommandScope(
                BANK_ID,
                COMPANY_ID,
                ACTOR.actorRef(),
                "POST /api/v1/bank/companies/{companyId}/links"
        );
    }

    private CompanyAccountLinkCreateCommand command() {

        return new CompanyAccountLinkCreateCommand(
                COMPANY_ID,
                ACCOUNT_ID,
                REASON
        );
    }

    /**
     * Verifies that rejected commands and authorized
     * replays cannot repeat the original mutation.
     */
    private void verifyNoMutation() {

        verify(linkRepository, never())
                .insert(any(CompanyAccountLink.class));

        verify(linkRepository, never()).flush();

        verifyNoInteractions(auditPort);

        verify(receiptRepository, never())
                .insert(any(CommandReceipt.class));
    }
}
