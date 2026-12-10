
package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.BankAccount;
import com.commercialbanking.account.domain.CompanyAccountLink;

import com.commercialbanking.account.infrastructure.persistence.BankAccountRepository;
import com.commercialbanking.account.infrastructure.persistence.CompanyAccountLinkRepository;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.CompanyAccountLinkEndedAudit;
import com.commercialbanking.audit.api.CompanyAccountLinkDeniedAudit.Operation;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.CompanyNotFoundException;

import com.commercialbanking.bank.domain.Company;
import com.commercialbanking.bank.infrastructure.persistence.CompanyRepository;

import jakarta.persistence.OptimisticLockException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Permanently withdraws a company's digital account link.
 *
 * Does not close, suspend or modify the source bank account.
 * Historical assignments and grants remain associated
 * with the original link identity.
 *
 * Requirements: FR-026, FR-036, FR-037 and FR-038.
 * Architecture: A04, Sections 10.2 and 10.3.
 */
@Service
public class CompanyAccountLinkWithdrawalService {

    private final BankScopePolicy bankScopePolicy;
    private final BankActorWriteAuthority writeAuthority;
    private final CompanyRepository companyRepository;
    private final BankAccountRepository accountRepository;
    private final CompanyAccountLinkRepository linkRepository;
    private final AuditPort auditPort;
    private final CompanyAccountLinkDenialAudit denialAudit;

    public CompanyAccountLinkWithdrawalService(
            BankScopePolicy bankScopePolicy,
            BankActorWriteAuthority writeAuthority,
            CompanyRepository companyRepository,
            BankAccountRepository accountRepository,
            CompanyAccountLinkRepository linkRepository,
            AuditPort auditPort,
            CompanyAccountLinkDenialAudit denialAudit
    ) {

        this.bankScopePolicy = bankScopePolicy;
        this.writeAuthority = writeAuthority;
        this.companyRepository = companyRepository;
        this.accountRepository = accountRepository;
        this.linkRepository = linkRepository;
        this.auditPort = auditPort;
        this.denialAudit = denialAudit;
    }

    /**
     * Ends the selected digital association.
     *
     * The lifecycle mutation and mandatory success audit
     * must commit atomically.
     *
     * Authorization denials are registered for independent
     * audit persistence after the business transaction rolls back.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CompanyAccountLinkWithdrawalResult end(
            CompanyAccountLinkEndCommand command,
            UUID correlationId
    ) {

        BankActor actor = null;

        try {

            // Resolve trusted administrator and bank scope.
            actor = bankScopePolicy.resolveActor();

            return endAuthorized(
                    actor,
                    command,
                    correlationId
            );

        } catch (RuntimeException failure) {

            /*
             * Register denial evidence before transaction rollback.
             *
             * The coordinator classifies supported denials and
             * persists their evidence independently after rollback.
             */
            denialAudit.record(
                    actor,
                    correlationId,
                    Operation.END,
                    failure
            );

            // Preserve the original failure and trigger rollback.
            throw failure;
        }
    }

    /**
     * Performs the authorized withdrawal workflow within
     * the transaction established by the public end() method.
     */
    private CompanyAccountLinkWithdrawalResult endAuthorized(
            BankActor actor,
            CompanyAccountLinkEndCommand command,
            UUID correlationId
    ) {

        Objects.requireNonNull(
                command,
                "Withdrawal command is required"
        );

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        // Protect current local administrator authority.
        writeAuthority.requireCurrentAuthority(actor);

        UUID bankId = actor.bankId();

        /*
         * Lock the company first to maintain consistent
         * ordering with account-link creation.
         */
        Company company = companyRepository
                .lockByIdAndBankId(
                        command.companyId(),
                        bankId
                )
                .orElseThrow(() ->
                        new CompanyNotFoundException(
                                command.companyId()
                        )
                );

        /*
         * Resolve the immutable account reference without
         * loading the link entity before its parent locks.
         */
        UUID accountId = linkRepository
                .findAccountIdByLinkScope(
                        command.linkId(),
                        command.companyId(),
                        bankId
                )
                .orElseThrow(
                        CompanyAccountLinkNotFoundException::new
                );

        // Lock the source account within the authenticated bank.
        BankAccount account = accountRepository
                .lockByIdAndBankId(accountId, bankId)
                .orElseThrow(
                        CompanyAccountLinkNotFoundException::new
                );

        /*
         * Same-bank scope alone is insufficient.
         * Verify the source account's legal customer ownership.
         *
         * Conceal ownership mismatches as resource-not-found.
         */
        if (!account.isOwnedBy(company.getCustomerRef())) {

            throw new CompanyAccountLinkNotFoundException();
        }

        /*
         * Load and lock the digital link only after
         * acquiring the required parent resource locks.
         */
        CompanyAccountLink link = linkRepository
                .lockByIdAndCompanyIdAndBankId(
                        command.linkId(),
                        command.companyId(),
                        bankId
                )
                .orElseThrow(
                        CompanyAccountLinkNotFoundException::new
                );

        // Fail closed if the resolved association is inconsistent.
        if (!accountId.equals(link.getAccountId())) {

            throw new CompanyAccountLinkNotFoundException();
        }

        long beforeVersion = link.getVersion();

        /*
         * Compare the link version, not the source account
         * version. A stale If-Match must produce HTTP 412.
         */
        if (beforeVersion != command.expectedVersion()) {

            throw new OptimisticLockException(
                    "Account link version has changed"
            );
        }

        // ENDED is terminal and cannot be withdrawn again.
        if (!link.isLinked()) {

            throw new CompanyAccountLinkLifecycleConflictException(
                    "Account link is already ended"
            );
        }

        /*
         * Match PostgreSQL timestamp precision to avoid
         * unnecessary nanosecond differences in audit evidence.
         */
        Instant now = Instant.now()
                .truncatedTo(ChronoUnit.MICROS);

        /*
         * Reuse the existing domain lifecycle operation.
         * The underlying source account remains unchanged.
         */
        link.end(command.reason(), now);

        /*
         * Hibernate dirty checking persists the updated entity.
         * Flush before constructing versioned audit evidence.
         *
         * Hibernate manages the @Version increment.
         */
        linkRepository.flush();

        CompanyAccountLinkEndedAudit event =
                new CompanyAccountLinkEndedAudit(
                        link.getBankId(),
                        link.getCompanyId(),
                        actor.actorRef(),
                        link.getId(),
                        link.getAccountId(),
                        correlationId,
                        link.getEndedAt(),
                        link.getReason(),
                        beforeVersion,
                        link.getVersion()
                );

        /*
         * Mandatory success audit participates in the
         * same transaction. Never suppress audit failures.
         */
        auditPort.appendCompanyAccountLinkEndSuccess(event);

        return CompanyAccountLinkWithdrawalResult.from(link);
    }
}
