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

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CompanyAccountLinkRelationshipPolicyTest {

    private static final UUID BANK_ID = UUID.randomUUID();

    private static final UUID PRODUCT_ID = UUID.randomUUID();

    private static final String CUSTOMER_REF = "CUST-ABC";

    private Company company;

    private BankAccount account;

    private AccountType product;

    @BeforeEach
    void setUp() {

        company = mock(Company.class);

        account = mock(BankAccount.class);

        product = mock(AccountType.class);

        // Establish otherwise valid ownership and product scope.
        when(company.getBankId()).thenReturn(BANK_ID);

        when(company.getCustomerRef())
                .thenReturn(CUSTOMER_REF);

        when(account.getBankId()).thenReturn(BANK_ID);

        when(account.isOwnedBy(CUSTOMER_REF))
                .thenReturn(true);

        when(account.getAccountTypeId())
                .thenReturn(PRODUCT_ID);

        when(account.getStatus())
                .thenReturn(BankAccountStatus.ACTIVE);

        when(product.getId()).thenReturn(PRODUCT_ID);

        when(product.getBankId()).thenReturn(BANK_ID);

        when(product.getStatus())
                .thenReturn(AccountTypeStatus.ACTIVE);
    }

    /**
     * Linking must remain available during onboarding
     * and after digital activation.
     */
    @ParameterizedTest
    @EnumSource(
            value = Company.DigitalStatus.class,
            names = {"PENDING", "ACTIVE"}
    )
    void shouldAllowApprovedRelationship(
            Company.DigitalStatus status
    ) {

        when(company.getDigitalStatus()).thenReturn(status);

        when(company.getRelationshipStatus())
                .thenReturn(
                        Company.RelationshipStatus.APPROVED
                );

        assertDoesNotThrow(this::validateLink);
    }

    /**
     * Digital status alone must not permit new links
     * after the underlying banking relationship ends.
     */
    @ParameterizedTest
    @EnumSource(
            value = Company.DigitalStatus.class,
            names = {"PENDING", "ACTIVE"}
    )
    void shouldRejectEndedRelationship(
            Company.DigitalStatus status
    ) {

        when(company.getDigitalStatus()).thenReturn(status);

        when(company.getRelationshipStatus())
                .thenReturn(
                        Company.RelationshipStatus.ENDED
                );

        var exception = assertThrows(
                AccountLinkPolicyException.class,
                this::validateLink
        );

        assertEquals(
                AccountLinkPolicyException.Failure
                        .COMPANY_NOT_LINKABLE,
                exception.getFailure()
        );
    }

    /**
     * Missing relationship evidence must fail closed.
     */
    @Test
    void shouldRejectUnknownRelationshipStatus() {

        when(company.getDigitalStatus())
                .thenReturn(Company.DigitalStatus.ACTIVE);

        when(company.getRelationshipStatus())
                .thenReturn(null);

        var exception = assertThrows(
                AccountLinkPolicyException.class,
                this::validateLink
        );

        assertEquals(
                AccountLinkPolicyException.Failure
                        .COMPANY_NOT_LINKABLE,
                exception.getFailure()
        );
    }

    private void validateLink() {

        CompanyAccountLinkPolicy.requireLinkable(
                BANK_ID,
                company,
                account,
                product,
                false
        );
    }
}