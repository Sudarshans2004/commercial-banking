package com.commercialbanking.account.domain.policy;

import com.commercialbanking.account.domain.AccountType;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.domain.BankAccount;
import com.commercialbanking.account.domain.BankAccountStatus;
import com.commercialbanking.bank.domain.Company;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static com.commercialbanking.account.domain.policy
        .AccountLinkPolicyException.Failure.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CompanyAccountLinkPolicyTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID PRODUCT_ID =
            UUID.randomUUID();

    private static final UUID FOREIGN_BANK_ID =
            UUID.randomUUID();

    private static final String CUSTOMER_REF =
            "CUST-ABC";

    private Company company;

    private BankAccount account;

    private AccountType product;

    @BeforeEach
    void setUp() {

        // Simulate server-resolved domain objects.
        // No database or identity provider is needed.
        company = mock(Company.class);
        // Default fixture represents an approved banking relationship.
        when(company.getRelationshipStatus())
                .thenReturn(Company.RelationshipStatus.APPROVED);
        account = mock(BankAccount.class);
        product = mock(AccountType.class);

        when(company.getBankId())
                .thenReturn(BANK_ID);

        when(company.getCustomerRef())
                .thenReturn(CUSTOMER_REF);

        when(company.getDigitalStatus())
                .thenReturn(Company.DigitalStatus.PENDING);

        when(account.getBankId())
                .thenReturn(BANK_ID);

        when(account.isOwnedBy(CUSTOMER_REF))
                .thenReturn(true);

        when(account.getAccountTypeId())
                .thenReturn(PRODUCT_ID);

        when(account.getStatus())
                .thenReturn(BankAccountStatus.ACTIVE);

        when(product.getId())
                .thenReturn(PRODUCT_ID);

        when(product.getBankId())
                .thenReturn(BANK_ID);

        when(product.getStatus())
                .thenReturn(AccountTypeStatus.ACTIVE);
    }

    /**
     * Both onboarding and active companies may receive
     * eligible source account links.
     */
    @ParameterizedTest
    @EnumSource(
            value = Company.DigitalStatus.class,
            names = {"PENDING", "ACTIVE"}
    )
    void shouldAllowEligibleCompany(
            Company.DigitalStatus status
    ) {

        when(company.getDigitalStatus())
                .thenReturn(status);

        assertDoesNotThrow(
                () -> validate(false)
        );
    }

    /**
     * An inactive company cannot receive a new link.
     */
    @ParameterizedTest
    @EnumSource(
            value = Company.DigitalStatus.class,
            names = {
                    "SUSPENDED",
                    "DEACTIVATED",
                    "CLOSED"
            }
    )
    void shouldRejectIneligibleCompany(
            Company.DigitalStatus status
    ) {

        when(company.getDigitalStatus())
                .thenReturn(status);

        assertFailure(
                COMPANY_NOT_LINKABLE,
                () -> validate(false)
        );
    }

    /**
     * Suspended and closed source accounts cannot be linked.
     */
    @ParameterizedTest
    @EnumSource(
            value = BankAccountStatus.class,
            names = {"SUSPENDED", "CLOSED"}
    )
    void shouldRejectInactiveSourceAccount(
            BankAccountStatus status
    ) {

        when(account.getStatus())
                .thenReturn(status);

        assertFailure(
                ACCOUNT_NOT_ACTIVE,
                () -> validate(false)
        );
    }

    /**
     * Reject absent or mismatched customer ownership.
     * Similar-looking references must not grant access.
     */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "CUST-XYZ",
            "cust-abc"
    })
    void shouldRejectInvalidCustomerOwnership(
            String customerRef
    ) {

        when(company.getCustomerRef())
                .thenReturn(customerRef);

        assertFailure(
                RESOURCE_NOT_FOUND,
                () -> validate(false)
        );
    }

    @Test
    void shouldConcealForeignCompany() {

        when(company.getBankId())
                .thenReturn(FOREIGN_BANK_ID);

        assertFailure(
                RESOURCE_NOT_FOUND,
                () -> validate(false)
        );
    }

    @Test
    void shouldConcealForeignAccount() {

        when(account.getBankId())
                .thenReturn(FOREIGN_BANK_ID);

        // Even an inactive foreign account must produce
        // NOT_FOUND rather than disclose its lifecycle.
        when(account.getStatus())
                .thenReturn(BankAccountStatus.CLOSED);

        assertFailure(
                RESOURCE_NOT_FOUND,
                () -> validate(false)
        );
    }

    @Test
    void shouldRejectMissingResources() {

        assertAll(

                () -> assertFailure(
                        RESOURCE_NOT_FOUND,
                        () -> CompanyAccountLinkPolicy
                                .requireLinkable(
                                        BANK_ID,
                                        null,
                                        account,
                                        product,
                                        false
                                )
                ),

                () -> assertFailure(
                        RESOURCE_NOT_FOUND,
                        () -> CompanyAccountLinkPolicy
                                .requireLinkable(
                                        BANK_ID,
                                        company,
                                        null,
                                        product,
                                        false
                                )
                ),

                () -> assertFailure(
                        RESOURCE_NOT_FOUND,
                        () -> CompanyAccountLinkPolicy
                                .requireLinkable(
                                        BANK_ID,
                                        company,
                                        account,
                                        null,
                                        false
                                )
                )
        );
    }

    @Test
    void shouldRejectForeignProduct() {

        when(product.getBankId())
                .thenReturn(FOREIGN_BANK_ID);

        assertFailure(
                RESOURCE_NOT_FOUND,
                () -> validate(false)
        );
    }

    @Test
    void shouldRejectUnrelatedProduct() {

        when(product.getId())
                .thenReturn(UUID.randomUUID());

        // An unrelated ACTIVE product must not satisfy
        // the source account's product validation.
        assertFailure(
                RESOURCE_NOT_FOUND,
                () -> validate(false)
        );
    }

    @Test
    void shouldRejectRetiredProductForNewLink() {

        when(product.getStatus())
                .thenReturn(AccountTypeStatus.RETIRED);

        assertFailure(
                PRODUCT_NOT_ACTIVE,
                () -> validate(false)
        );
    }

    @Test
    void shouldRejectExistingLiveLink() {

        assertFailure(
                LIVE_LINK_EXISTS,
                () -> validate(true)
        );
    }

    @Test
    void shouldRejectMissingAuthorizedBankScope() {

        assertThrows(
                NullPointerException.class,
                () -> CompanyAccountLinkPolicy
                        .requireLinkable(
                                null,
                                company,
                                account,
                                product,
                                false
                        )
        );
    }

    /**
     * Executes the policy with the current test fixture.
     */
    private void validate(boolean liveLinkExists) {

        CompanyAccountLinkPolicy.requireLinkable(
                BANK_ID,
                company,
                account,
                product,
                liveLinkExists
        );
    }

    /**
     * Verifies the structured failure code instead of
     * depending on human-readable exception messages.
     */
    private void assertFailure(
            AccountLinkPolicyException.Failure expected,
            org.junit.jupiter.api.function.Executable operation
    ) {

        AccountLinkPolicyException exception =
                assertThrows(
                        AccountLinkPolicyException.class,
                        operation
                );

        assertEquals(
                expected,
                exception.getFailure()
        );
    }
}