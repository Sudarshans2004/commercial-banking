package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests canonical service creation commands.
 *
 * Verifies input validation, normalization and
 * immutable permission ordering before idempotency
 * and transactional service creation are introduced.
 *
 * No database, Redis, Keycloak or Mockito is required.
 */
class BankServiceCreateCommandTest {

    private static final String REASON =
            "Approved service catalog configuration";

    private static final List<String> PERMISSIONS =
            List.of(
                    "STATEMENTS.VIEW",
                    "STATEMENTS.DOWNLOAD"
            );

    private BankServiceCreateCommand createCommand(
            String displayName,
            List<String> permissions,
            String reason
    ) {

        return new BankServiceCreateCommand(
                BankServiceCode.STATEMENTS,
                displayName,
                BankServiceScope.ACCOUNT,
                permissions,
                reason
        );
    }

    /**
     * Verify valid service creation intent.
     */
    @Test
    void shouldCreateValidCommand() {

        var command = createCommand(
                "Statements",
                PERMISSIONS,
                REASON
        );

        assertEquals(
                BankServiceCode.STATEMENTS,
                command.serviceCode()
        );

        assertEquals(
                BankServiceScope.ACCOUNT,
                command.scope()
        );

        assertEquals(
                "Statements",
                command.displayName()
        );

        assertEquals(
                REASON,
                command.reason()
        );

        assertEquals(
                List.of(
                        "STATEMENTS.DOWNLOAD",
                        "STATEMENTS.VIEW"
                ),
                command.permissions()
        );
    }

    /**
     * Equivalent display-name formatting must
     * normalize to the same business value.
     */
    @Test
    void shouldNormalizeDisplayName() {

        var command = createCommand(
                "  Account Statements  ",
                PERMISSIONS,
                REASON
        );

        assertEquals(
                "Account Statements",
                command.displayName()
        );
    }

    /**
     * Preserve the validated audit justification
     * instead of silently modifying the supplied reason.
     */
    @Test
    void shouldPreserveAuditReason() {

        String reason =
                "  Approved service creation  ";

        var command = createCommand(
                "Statements",
                PERMISSIONS,
                reason
        );

        assertEquals(
                reason,
                command.reason()
        );
    }

    /**
     * Different action ordering must not represent
     * a different normalized command.
     */
    @Test
    void shouldCanonicalizePermissionOrdering() {

        var first = createCommand(
                "Statements",
                List.of(
                        "STATEMENTS.VIEW",
                        "STATEMENTS.DOWNLOAD"
                ),
                REASON
        );

        var second = createCommand(
                "Statements",
                List.of(
                        "STATEMENTS.DOWNLOAD",
                        "STATEMENTS.VIEW"
                ),
                REASON
        );

        assertEquals(first, second);
    }

    /**
     * Prevent caller-owned collections from changing
     * the validated command after construction.
     */
    @Test
    void shouldProtectPermissionsFromModification() {

        List<String> source =
                new ArrayList<>(PERMISSIONS);

        var command = createCommand(
                "Statements",
                source,
                REASON
        );

        source.clear();

        assertEquals(
                2,
                command.permissions().size()
        );

        assertThrows(
                UnsupportedOperationException.class,
                () -> command.permissions()
                        .add("BALANCE.VIEW")
        );
    }

    @Test
    void shouldRejectMissingServiceCode() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new BankServiceCreateCommand(
                        null,
                        "Statements",
                        BankServiceScope.ACCOUNT,
                        PERMISSIONS,
                        REASON
                )
        );
    }

    @Test
    void shouldRejectMissingScope() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new BankServiceCreateCommand(
                        BankServiceCode.STATEMENTS,
                        "Statements",
                        null,
                        PERMISSIONS,
                        REASON
                )
        );
    }

    @Test
    void shouldRejectCompanyScopedLaunchService() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new BankServiceCreateCommand(
                        BankServiceCode.STATEMENTS,
                        "Statements",
                        BankServiceScope.COMPANY,
                        PERMISSIONS,
                        REASON
                )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            " ",
            "Invalid\0Name"
    })
    void shouldRejectInvalidDisplayName(
            String displayName
    ) {

        assertThrows(
                IllegalArgumentException.class,
                () -> createCommand(
                        displayName,
                        PERMISSIONS,
                        REASON
                )
        );
    }

    @Test
    void shouldRejectOversizedDisplayName() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createCommand(
                        "A".repeat(91),
                        PERMISSIONS,
                        REASON
                )
        );
    }

    @Test
    void shouldRejectMissingDisplayName() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createCommand(
                        null,
                        PERMISSIONS,
                        REASON
                )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            " ",
            "abc",
            "  abc  "
    })
    void shouldRejectInvalidReason(
            String reason
    ) {

        assertThrows(
                IllegalArgumentException.class,
                () -> createCommand(
                        "Statements",
                        PERMISSIONS,
                        reason
                )
        );
    }

    @Test
    void shouldRejectOversizedReason() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createCommand(
                        "Statements",
                        PERMISSIONS,
                        "R".repeat(241)
                )
        );
    }

    @Test
    void shouldRejectMissingReason() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createCommand(
                        "Statements",
                        PERMISSIONS,
                        null
                )
        );
    }

    /**
     * Statements must not acquire unrelated
     * permissions from another service.
     */
    @Test
    void shouldRejectIncompatiblePermissions() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createCommand(
                        "Statements",
                        List.of(
                                "STATEMENTS.VIEW",
                                "BALANCE.VIEW"
                        ),
                        REASON
                )
        );
    }

    @Test
    void shouldRejectDuplicatePermissions() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createCommand(
                        "Statements",
                        List.of(
                                "STATEMENTS.VIEW",
                                "STATEMENTS.VIEW",
                                "STATEMENTS.DOWNLOAD"
                        ),
                        REASON
                )
        );
    }

    @Test
    void shouldRejectIncompletePermissionSet() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createCommand(
                        "Statements",
                        List.of("STATEMENTS.VIEW"),
                        REASON
                )
        );
    }

    @Test
    void shouldRejectMissingPermissions() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createCommand(
                        "Statements",
                        null,
                        REASON
                )
        );
    }

    /**
     * Reject malformed Unicode before it reaches
     * PostgreSQL or command digest generation.
     */
    @Test
    void shouldRejectMalformedUnicode() {

        assertThrows(
                IllegalArgumentException.class,
                () -> createCommand(
                        "Invalid\uD800",
                        PERMISSIONS,
                        REASON
                )
        );
    }

    /**
     * Verify valid input at the approved length limits.
     */
    @Test
    void shouldAcceptMaximumSupportedTextLengths() {

        var command = createCommand(
                "A".repeat(90),
                PERMISSIONS,
                "R".repeat(240)
        );

        assertEquals(
                90,
                command.displayName().length()
        );

        assertEquals(
                240,
                command.reason().length()
        );
    }
}