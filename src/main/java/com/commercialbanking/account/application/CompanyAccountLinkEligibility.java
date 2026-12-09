
package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.AccountType;
import com.commercialbanking.account.domain.BankAccount;
import com.commercialbanking.account.domain.policy.CompanyAccountLinkPolicy;

import com.commercialbanking.account.infrastructure.persistence.AccountTypeRepository;
import com.commercialbanking.account.infrastructure.persistence.BankAccountRepository;
import com.commercialbanking.account.infrastructure.persistence.CompanyAccountLinkRepository;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.CompanyNotFoundException;

import com.commercialbanking.bank.domain.Company;
import com.commercialbanking.bank.infrastructure.persistence.CompanyRepository;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

/**
 * Transactional authorization and eligibility checks
 * for company account link creation and authorized replay.
 *
 * Requirements:
 * FR-005, FR-006, FR-036, FR-037 and FR-041.
 *
 * Architecture: A04 and Section 5.5.
 */
@Component
public class CompanyAccountLinkEligibility {

    private final BankActorWriteAuthority writeAuthority;

    private final CompanyRepository companyRepository;

    private final BankAccountRepository accountRepository;

    private final AccountTypeRepository productRepository;

    private final CompanyAccountLinkRepository linkRepository;

    public CompanyAccountLinkEligibility(
            BankActorWriteAuthority writeAuthority,
            CompanyRepository companyRepository,
            BankAccountRepository accountRepository,
            AccountTypeRepository productRepository,
            CompanyAccountLinkRepository linkRepository
    ) {

        this.writeAuthority = writeAuthority;
        this.companyRepository = companyRepository;
        this.accountRepository = accountRepository;
        this.productRepository = productRepository;
        this.linkRepository = linkRepository;
    }

    /**
     * Authorizes access to the company and source account.
     *
     * Called before receipt lookup and again after acquiring
     * the scoped idempotency lock.
     *
     * Does not apply new-creation lifecycle or duplicate
     * link restrictions because an authorized replay must
     * not attempt to recreate the original association.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireVisible(
            BankActor actor,
            CompanyAccountLinkCreateCommand command
    ) {

        loadOwnedResources(actor, command);
    }

    /**
     * Validates eligibility for a genuinely new link.
     *
     * All parent locks remain active until the enclosing
     * creation transaction commits or rolls back.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireLinkable(
            BankActor actor,
            CompanyAccountLinkCreateCommand command
    ) {

        OwnedResources resources =
                loadOwnedResources(actor, command);

        Company company = resources.company();

        BankAccount account = resources.account();

        UUID bankId = actor.bankId();

        /*
         * Resolve the product using the locked account.
         *
         * Never accept a product identifier supplied
         * directly by the external caller.
         */
        AccountType product = productRepository
                .lockForLinkByIdAndBankId(
                        account.getAccountTypeId(),
                        bankId
                )
                .orElse(null);

        /*
         * Only a current LINKED association blocks
         * new creation. Historical ENDED records
         * must remain available for audit and history.
         */
        boolean liveLinkExists = linkRepository
                .findLiveByAccountIdAndBankId(
                        account.getId(),
                        bankId
                )
                .isPresent();

        /*
         * Reuse existing domain business rules rather
         * than implementing another eligibility policy.
         */
        CompanyAccountLinkPolicy.requireLinkable(
                bankId,
                company,
                account,
                product,
                liveLinkExists
        );
    }

    /**
     * Shared resource-level authorization.
     *
     * Lock ordering:
     * 1. Administrator authority.
     * 2. Company.
     * 3. Source account.
     *
     * New-creation validation subsequently locks
     * the source account's product.
     */
    private OwnedResources loadOwnedResources(
            BankActor actor,
            CompanyAccountLinkCreateCommand command
    ) {

        Objects.requireNonNull(
                actor,
                "Bank actor is required"
        );

        Objects.requireNonNull(
                command,
                "Link creation command is required"
        );

        // Protect current authenticated local authority.
        writeAuthority.requireCurrentAuthority(actor);

        UUID bankId = actor.bankId();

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

        BankAccount account = accountRepository
                .lockByIdAndBankId(
                        command.accountId(),
                        bankId
                )
                .orElseThrow(() ->
                        new BankAccountNotFoundException(
                                "Resource not found"
                        )
                );

        /*
         * Same-bank access alone is insufficient.
         *
         * The account must belong to the company's
         * verified legal customer reference.
         *
         * Conceal ownership mismatch as not-found.
         */
        if (!account.isOwnedBy(company.getCustomerRef())) {

            throw new BankAccountNotFoundException(
                    "Resource not found"
            );
        }

        return new OwnedResources(
                company,
                account
        );
    }

    /**
     * Internal transaction-local resource representation.
     *
     * Never returned through an external API.
     */
    private record OwnedResources(
            Company company,
            BankAccount account
    ) {
    }
}
