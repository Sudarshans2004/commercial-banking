package com.commercialbanking.account.domain.policy;

import com.commercialbanking.account.domain.AccountType;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.domain.BankAccount;
import com.commercialbanking.account.domain.BankAccountStatus;
import com.commercialbanking.bank.domain.Company;

import java.util.Objects;
import java.util.UUID;

import static com.commercialbanking.account.domain.policy
        .AccountLinkPolicyException.Failure.*;

/**
 * Enforces eligibility for creating a new digital
 * company account link.
 *
 * Requirements:
 * FR-005 - Existing account linking.
 * FR-036 - Tenant isolation.
 *
 * Business rule:
 * BR-005 - Match bank and verified customer ownership;
 * enforce one live link per source account.
 *
 * This policy does not authenticate callers, query databases
 * or persist entities.
 */
public final class CompanyAccountLinkPolicy {

    private CompanyAccountLinkPolicy() {
    }

    /**
     * Validates whether an existing source account may be
     * linked to the selected company.
     *
     * All arguments must be resolved by the backend.
     * Never trust client-supplied ownership, bank scope,
     * product status or existing-link information.
     *
     * The calling application service must perform these
     * checks inside the link-creation transaction.
     *
     * @param authorizedBankId authenticated administrator's bank
     * @param company selected company resolved from persistence
     * @param account existing source account
     * @param product product associated with the source account
     * @param liveLinkExists whether the account has a LINKED record
     */
    public static void requireLinkable(
            UUID authorizedBankId,
            Company company,
            BankAccount account,
            AccountType product,
            boolean liveLinkExists
    ) {

        Objects.requireNonNull(
                authorizedBankId,
                "Authorized bank scope is required"
        );

        // Check resource visibility before lifecycle validation.
        // Foreign resources must not reveal their actual state.
        validateOwnership(
                authorizedBankId,
                company,
                account
        );

        validateProductIdentity(
                authorizedBankId,
                account,
                product
        );

        validateCompanyStatus(company);

        validateAccountStatus(account);

        validateProductStatus(product);

        // Historical ENDED records do not prevent new links.
        // The repository must check only current LINKED records.
        if (liveLinkExists) {

            throw new AccountLinkPolicyException(
                    LIVE_LINK_EXISTS,
                    "Account already has a live digital link"
            );
        }
    }

    /**
     * Enforces bank isolation and exact customer ownership.
     *
     * A matching bank alone is insufficient because a bank
     * can hold accounts for many independent customers.
     */
    private static void validateOwnership(
            UUID authorizedBankId,
            Company company,
            BankAccount account
    ) {

        if (company == null || account == null) {
            throw resourceNotFound();
        }

        // Both resources must belong to the bank established
        // from the authenticated administrator.
        if (!authorizedBankId.equals(company.getBankId())
                || !authorizedBankId.equals(account.getBankId())) {

            throw resourceNotFound();
        }

        String customerRef = company.getCustomerRef();

        // Customer references are exact source identifiers.
        // Do not normalize case or infer ownership from names.
        if (customerRef == null
                || customerRef.isBlank()
                || !account.isOwnedBy(customerRef)) {

            throw resourceNotFound();
        }
    }

    /**
     * Ensures that the supplied product is the actual
     * same-bank product referenced by the source account.
     *
     * An unrelated active product must not be used to bypass
     * restrictions on a retired product.
     */
    private static void validateProductIdentity(
            UUID authorizedBankId,
            BankAccount account,
            AccountType product
    ) {

        if (product == null
                || account.getAccountTypeId() == null
                || !account.getAccountTypeId().equals(product.getId())
                || !authorizedBankId.equals(product.getBankId())) {

            throw resourceNotFound();
        }
    }

    /**
     * A company may receive new digital account links during
     * onboarding or while its digital profile is active.
     *
     * An ended banking relationship prevents new associations,
     * even if the digital profile has not yet been deactivated.
     */
    private static void validateCompanyStatus(
            Company company
    ) {

        Company.DigitalStatus status =
                company.getDigitalStatus();

        // Only onboarding and active companies are eligible.
        if (status != Company.DigitalStatus.PENDING
                && status != Company.DigitalStatus.ACTIVE) {

            throw new AccountLinkPolicyException(
                    COMPANY_NOT_LINKABLE,
                    "Company is not eligible for account linking"
            );
        }

        // Require a currently approved banking relationship.
        if (company.getRelationshipStatus()
                != Company.RelationshipStatus.APPROVED) {

            throw new AccountLinkPolicyException(
                    COMPANY_NOT_LINKABLE,
                    "Company banking relationship is not approved"
            );
        }
    }
    /**
     * Only an active source account can receive a new link.
     */
    private static void validateAccountStatus(
            BankAccount account
    ) {

        if (account.getStatus() != BankAccountStatus.ACTIVE) {

            throw new AccountLinkPolicyException(
                    ACCOUNT_NOT_ACTIVE,
                    "Source account is not active"
            );
        }
    }

    /**
     * A retired account product is unavailable for new links.
     *
     * This validation applies to new link creation only.
     * Existing links are not terminated by product retirement.
     */
    private static void validateProductStatus(
            AccountType product
    ) {

        if (product.getStatus() != AccountTypeStatus.ACTIVE) {

            throw new AccountLinkPolicyException(
                    PRODUCT_NOT_ACTIVE,
                    "Account product is unavailable for new links"
            );
        }
    }

    /**
     * Use one safe error for missing and foreign resources.
     *
     * Prevent callers from discovering whether another
     * customer's account exists.
     */
    private static AccountLinkPolicyException resourceNotFound() {

        return new AccountLinkPolicyException(
                RESOURCE_NOT_FOUND,
                "Resource not found"
        );
    }
}