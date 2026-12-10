
package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.BankAccount;
import com.commercialbanking.account.domain.CompanyAccountLink;
import com.commercialbanking.account.domain.CompanyAccountLinkStatus;

import com.commercialbanking.account.infrastructure.persistence.BankAccountRepository;
import com.commercialbanking.account.infrastructure.persistence.CompanyAccountLinkRepository;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.CompanyAccountLinkEndedAudit;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.CompanyNotFoundException;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bank.domain.Company;
import com.commercialbanking.bank.infrastructure.persistence.CompanyRepository;

import jakarta.persistence.OptimisticLockException;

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
 * Unit tests for withdrawal authorization, locking order,
 * optimistic concurrency and mandatory auditing.
 *
 * Actual Hibernate version increments and transaction
 * rollback are verified in PostgreSQL integration tests.
 */
class CompanyAccountLinkWithdrawalServiceTest {

    private static final UUID BANK_ID = UUID.randomUUID();
    private static final UUID ADMIN_ID = UUID.randomUUID();
    private static final UUID COMPANY_ID = UUID.randomUUID();
    private static final UUID ACCOUNT_ID = UUID.randomUUID();
    private static final UUID LINK_ID = UUID.randomUUID();
    private static final UUID CORRELATION_ID = UUID.randomUUID();
    private CompanyAccountLinkDenialAudit denialAudit;
    private static final String CUSTOMER_REF = "IT-ABC";

    private static final String REASON =
            "Company requested digital account withdrawal";

    private static final BankActor ACTOR =
            new BankActor(BANK_ID, ADMIN_ID);

    private BankScopePolicy bankScopePolicy;
    private BankActorWriteAuthority writeAuthority;
    private CompanyRepository companyRepository;
    private BankAccountRepository accountRepository;
    private CompanyAccountLinkRepository linkRepository;
    private AuditPort auditPort;

    private Company company;
    private BankAccount account;
    private CompanyAccountLink link;

    private CompanyAccountLinkWithdrawalService service;

    @BeforeEach
    void setUp() {

        bankScopePolicy = mock(BankScopePolicy.class);
        writeAuthority = mock(BankActorWriteAuthority.class);
        companyRepository = mock(CompanyRepository.class);
        accountRepository = mock(BankAccountRepository.class);
        linkRepository = mock(CompanyAccountLinkRepository.class);
        auditPort = mock(AuditPort.class);

        denialAudit = mock(CompanyAccountLinkDenialAudit.class);
        company = mock(Company.class);
        account = mock(BankAccount.class);

        // Use the actual domain entity for lifecycle testing.
        link = CompanyAccountLink.link(
                LINK_ID,
                BANK_ID,
                COMPANY_ID,
                ACCOUNT_ID,
                ACTOR.actorRef(),
                "Verified original account ownership",
                Instant.now().minusSeconds(60)
        );

        ReflectionTestUtils.setField(link, "version", 1L);

        service = new CompanyAccountLinkWithdrawalService(
                bankScopePolicy,
                writeAuthority,
                companyRepository,
                accountRepository,
                linkRepository,
                auditPort,
                denialAudit
        );

        when(bankScopePolicy.resolveActor())
                .thenReturn(ACTOR);

        when(companyRepository.lockByIdAndBankId(
                COMPANY_ID, BANK_ID
        )).thenReturn(Optional.of(company));

        when(company.getCustomerRef())
                .thenReturn(CUSTOMER_REF);

        when(linkRepository.findAccountIdByLinkScope(
                LINK_ID, COMPANY_ID, BANK_ID
        )).thenReturn(Optional.of(ACCOUNT_ID));

        when(accountRepository.lockByIdAndBankId(
                ACCOUNT_ID, BANK_ID
        )).thenReturn(Optional.of(account));

        when(account.isOwnedBy(CUSTOMER_REF))
                .thenReturn(true);

        when(linkRepository.lockByIdAndCompanyIdAndBankId(
                LINK_ID, COMPANY_ID, BANK_ID
        )).thenReturn(Optional.of(link));
    }

    @Test
    void shouldEndLinkAndAppendSuccessAudit() {

        simulateVersionIncrement();

        var result = service.end(command(1L), CORRELATION_ID);

        assertEquals(LINK_ID, result.id());
        assertEquals(COMPANY_ID, result.companyId());
        assertEquals(ACCOUNT_ID, result.accountId());
        assertEquals(CompanyAccountLinkStatus.ENDED, result.status());
        assertEquals(2L, result.version());
        assertNotNull(result.endedAt());

        ArgumentCaptor<CompanyAccountLinkEndedAudit> captor =
                ArgumentCaptor.forClass(
                        CompanyAccountLinkEndedAudit.class
                );

        // Verify authorization and parent locks precede mutation.
        InOrder order = inOrder(
                bankScopePolicy,
                writeAuthority,
                companyRepository,
                linkRepository,
                accountRepository,
                auditPort
        );

        order.verify(bankScopePolicy).resolveActor();

        order.verify(writeAuthority)
                .requireCurrentAuthority(ACTOR);

        order.verify(companyRepository)
                .lockByIdAndBankId(COMPANY_ID, BANK_ID);

        order.verify(linkRepository)
                .findAccountIdByLinkScope(
                        LINK_ID, COMPANY_ID, BANK_ID
                );

        order.verify(accountRepository)
                .lockByIdAndBankId(ACCOUNT_ID, BANK_ID);

        order.verify(linkRepository)
                .lockByIdAndCompanyIdAndBankId(
                        LINK_ID, COMPANY_ID, BANK_ID
                );

        order.verify(linkRepository).flush();

        order.verify(auditPort)
                .appendCompanyAccountLinkEndSuccess(
                        captor.capture()
                );

        var event = captor.getValue();

        assertEquals(BANK_ID, event.bankId());
        assertEquals(COMPANY_ID, event.companyId());
        assertEquals(LINK_ID, event.linkId());
        assertEquals(ACCOUNT_ID, event.accountId());
        assertEquals(ACTOR.actorRef(), event.actorRef());
        assertEquals(CORRELATION_ID, event.correlationId());
        assertEquals(REASON, event.reason());
        assertEquals(1L, event.beforeVersion());
        assertEquals(2L, event.afterVersion());
        assertEquals(result.endedAt(), event.eventAt());

        // Ownership is the only operation on the source account.
        verify(account).isOwnedBy(CUSTOMER_REF);
        verifyNoMoreInteractions(account);

        verify(linkRepository, never()).insert(any());
    }

    @Test
    void shouldRejectStaleLinkVersion() {

        assertThrows(
                OptimisticLockException.class,
                () -> service.end(command(2L), CORRELATION_ID)
        );

        assertNoMutation();
    }

    @Test
    void shouldRejectAlreadyEndedLink() {

        link.end(
                "Previously withdrawn digital association",
                Instant.now()
        );

        ReflectionTestUtils.setField(link, "version", 2L);

        assertThrows(
                CompanyAccountLinkLifecycleConflictException.class,
                () -> service.end(command(2L), CORRELATION_ID)
        );

        verify(linkRepository, never()).flush();
        verifyNoInteractions(auditPort);
    }

    @Test
    void shouldRejectMissingOrForeignCompany() {

        when(companyRepository.lockByIdAndBankId(
                COMPANY_ID, BANK_ID
        )).thenReturn(Optional.empty());

        assertThrows(
                CompanyNotFoundException.class,
                () -> service.end(command(1L), CORRELATION_ID)
        );

        verifyNoInteractions(
                accountRepository,
                linkRepository,
                auditPort
        );
    }

    @Test
    void shouldRejectMissingOrForeignLink() {

        when(linkRepository.findAccountIdByLinkScope(
                LINK_ID, COMPANY_ID, BANK_ID
        )).thenReturn(Optional.empty());

        assertThrows(
                CompanyAccountLinkNotFoundException.class,
                () -> service.end(command(1L), CORRELATION_ID)
        );

        verifyNoInteractions(accountRepository);
        assertNoMutation();
    }

    @Test
    void shouldRejectMissingSourceAccount() {

        when(accountRepository.lockByIdAndBankId(
                ACCOUNT_ID, BANK_ID
        )).thenReturn(Optional.empty());

        assertThrows(
                CompanyAccountLinkNotFoundException.class,
                () -> service.end(command(1L), CORRELATION_ID)
        );

        assertNoMutation();
    }

    @Test
    void shouldRejectOwnershipMismatch() {

        when(account.isOwnedBy(CUSTOMER_REF))
                .thenReturn(false);

        assertThrows(
                CompanyAccountLinkNotFoundException.class,
                () -> service.end(command(1L), CORRELATION_ID)
        );

        verify(linkRepository, never())
                .lockByIdAndCompanyIdAndBankId(
                        any(), any(), any()
                );

        assertNoMutation();
    }

    @Test
    void shouldRejectWithdrawnAdministratorAuthority() {

        doThrow(new UnauthorizedBankAdminException(
                "Current authority required"
        )).when(writeAuthority)
                .requireCurrentAuthority(ACTOR);

        assertThrows(
                UnauthorizedBankAdminException.class,
                () -> service.end(command(1L), CORRELATION_ID)
        );

        verifyNoInteractions(
                companyRepository,
                accountRepository,
                linkRepository,
                auditPort
        );
    }

    @Test
    void shouldPropagateAuditFailure() {

        simulateVersionIncrement();

        var failure = new DataAccessResourceFailureException(
                "Simulated mandatory audit failure"
        );

        doThrow(failure).when(auditPort)
                .appendCompanyAccountLinkEndSuccess(any());

        assertSame(
                failure,
                assertThrows(
                        DataAccessResourceFailureException.class,
                        () -> service.end(
                                command(1L), CORRELATION_ID
                        )
                )
        );

        verify(linkRepository).flush();

        // Real database rollback is tested separately.
    }

    @Test
    void shouldNotAuditFailedFlush() {

        var failure = new DataAccessResourceFailureException(
                "Simulated link persistence failure"
        );

        doThrow(failure).when(linkRepository).flush();

        assertSame(
                failure,
                assertThrows(
                        DataAccessResourceFailureException.class,
                        () -> service.end(
                                command(1L), CORRELATION_ID
                        )
                )
        );

        verifyNoInteractions(auditPort);
    }

    private CompanyAccountLinkEndCommand command(long version) {

        return new CompanyAccountLinkEndCommand(
                COMPANY_ID,
                LINK_ID,
                version,
                REASON
        );
    }

    /**
     * Simulates Hibernate's version increment.
     * Used only because repository operations are mocked.
     */
    private void simulateVersionIncrement() {

        doAnswer(invocation -> {

            ReflectionTestUtils.setField(link, "version", 2L);

            return null;

        }).when(linkRepository).flush();
    }

    private void assertNoMutation() {

        assertTrue(link.isLinked());

        assertEquals(1L, link.getVersion().longValue());

        verify(linkRepository, never()).flush();

        verifyNoInteractions(auditPort);
    }
}
