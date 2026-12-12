package com.commercialbanking.bankingservice.domain.policy;

import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ServiceActionPolicyTest {

    private static final BankServiceScope ACCOUNT =
            BankServiceScope.ACCOUNT;

    @ParameterizedTest
    @CsvSource({
            "BALANCE, BALANCE.VIEW",
            "STATEMENTS, STATEMENTS.VIEW",
            "STATEMENTS, STATEMENTS.DOWNLOAD",
            "REPORTING, REPORTING.VIEW",
            "REPORTING, REPORTING.DOWNLOAD",
            "HISTORY, HISTORY.VIEW",
            "ALERTS, ALERTS.VIEW"
    })
    void shouldAcceptApprovedPermissions(
            BankServiceCode serviceCode,
            String permissionCode
    ) {

        assertDoesNotThrow(
                () -> ServiceActionPolicy.validatePermission(
                        serviceCode,
                        ACCOUNT,
                        permissionCode,
                        "ACCOUNT"
                )
        );
    }

    @ParameterizedTest
    @CsvSource({
            "BALANCE, BALANCE.DOWNLOAD",
            "HISTORY, HISTORY.DOWNLOAD",
            "ALERTS, ALERTS.DOWNLOAD",
            "STATEMENTS, REPORTING.VIEW",
            "BALANCE, USER.MANAGE",
            "BALANCE, BALANCE.*",
            "BALANCE, ACH.TRANSFER"
    })
    void shouldRejectUnsupportedPermissions(
            BankServiceCode serviceCode,
            String permissionCode
    ) {

        assertThrows(
                IllegalArgumentException.class,
                () -> ServiceActionPolicy.validatePermission(
                        serviceCode,
                        ACCOUNT,
                        permissionCode,
                        "ACCOUNT"
                )
        );
    }

    @Test
    void shouldRejectCompanyScopedLaunchService() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ServiceActionPolicy.approvedPermissions(
                        BankServiceCode.BALANCE,
                        BankServiceScope.COMPANY
                )
        );
    }

    @Test
    void shouldRejectPermissionScopeMismatch() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ServiceActionPolicy.validatePermission(
                        BankServiceCode.STATEMENTS,
                        ACCOUNT,
                        "STATEMENTS.VIEW",
                        "COMPANY"
                )
        );
    }

    @Test
    void shouldAcceptCompleteStatementsActionSet() {

        assertDoesNotThrow(
                () -> ServiceActionPolicy.validateActionSet(
                        BankServiceCode.STATEMENTS,
                        ACCOUNT,
                        List.of(
                                "STATEMENTS.VIEW",
                                "STATEMENTS.DOWNLOAD"
                        )
                )
        );
    }

    @Test
    void shouldAcceptCompleteBalanceActionSet() {

        assertDoesNotThrow(
                () -> ServiceActionPolicy.validateActionSet(
                        BankServiceCode.BALANCE,
                        ACCOUNT,
                        List.of("BALANCE.VIEW")
                )
        );
    }

    @Test
    void shouldRejectIncompleteActionSet() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ServiceActionPolicy.validateActionSet(
                        BankServiceCode.STATEMENTS,
                        ACCOUNT,
                        List.of("STATEMENTS.VIEW")
                )
        );
    }

    @Test
    void shouldRejectDuplicatePermissions() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ServiceActionPolicy.validateActionSet(
                        BankServiceCode.BALANCE,
                        ACCOUNT,
                        List.of(
                                "BALANCE.VIEW",
                                "BALANCE.VIEW"
                        )
                )
        );
    }

    @Test
    void shouldRejectEmptyActionSet() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ServiceActionPolicy.validateActionSet(
                        BankServiceCode.BALANCE,
                        ACCOUNT,
                        List.of()
                )
        );
    }

    @Test
    void shouldRejectNullActionSet() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ServiceActionPolicy.validateActionSet(
                        BankServiceCode.BALANCE,
                        ACCOUNT,
                        null
                )
        );
    }

    @Test
    void shouldRejectNullPermissionCode() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ServiceActionPolicy.validateActionSet(
                        BankServiceCode.STATEMENTS,
                        ACCOUNT,
                        Arrays.asList(
                                "STATEMENTS.VIEW",
                                null
                        )
                )
        );
    }

    @Test
    void shouldRejectUnapprovedAdditionalAction() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ServiceActionPolicy.validateActionSet(
                        BankServiceCode.BALANCE,
                        ACCOUNT,
                        List.of(
                                "BALANCE.VIEW",
                                "BALANCE.DOWNLOAD"
                        )
                )
        );
    }

    @Test
    void shouldProtectApprovedPermissionSetFromModification() {

        Set<String> permissions =
                ServiceActionPolicy.approvedPermissions(
                        BankServiceCode.BALANCE,
                        ACCOUNT
                );

        // Callers must not be able to extend
        // the approved security policy.
        assertThrows(
                UnsupportedOperationException.class,
                () -> permissions.add("BALANCE.DOWNLOAD")
        );
    }
}