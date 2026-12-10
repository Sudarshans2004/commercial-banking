package com.commercialbanking.account.web;

import com.commercialbanking.account.application.BankAccountMaintenanceCommand;
import com.commercialbanking.account.application.BankAccountMaintenanceResult;
import com.commercialbanking.account.application.InvalidBankAccountMaintenanceException;

import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;

import com.commercialbanking.account.web.dto.BankAccountMaintenanceRequest;
import com.commercialbanking.account.web.dto.BankAccountMaintenanceResponse;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for the source account maintenance
 * request and response contracts.
 *
 * Verifies command conversion, invalid field
 * combinations and sensitive field exclusion.
 *
 * HTTP deserialization, authentication and status
 * mappings are verified separately in controller tests.
 */
class BankAccountMaintenanceDtoTest {

    private static final UUID ACCOUNT_ID =
            UUID.randomUUID();

    private static final UUID ACCOUNT_TYPE_ID =
            UUID.randomUUID();

    private static final String REASON =
            "Authorized account maintenance";

    /**
     * Metadata requests must map to the existing
     * application command with a server-supplied
     * account identity and expected version.
     */
    @Test
    void shouldConvertMetadataRequest() {

        BankAccountMaintenanceRequest request =
                new BankAccountMaintenanceRequest(

                        "  Updated Business Payroll  ",

                        "PAYROLL",

                        null,

                        REASON
                );

        assertFalse(request.isLifecycleChange());

        BankAccountMaintenanceCommand.Metadata command =
                request.toMetadata(ACCOUNT_ID, 1L);

        assertEquals(ACCOUNT_ID, command.accountId());

        assertEquals(1L, command.expectedVersion());

        // Existing command validation normalizes the title.
        assertEquals(
                "Updated Business Payroll",
                command.title()
        );

        assertEquals(
                BankAccountPurpose.PAYROLL,
                command.purpose()
        );

        assertEquals(REASON, command.reason());
    }

    /**
     * Verify conversion of every supported target status.
     *
     * Whether a transition is permitted is determined
     * later using the actual persisted account state.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "ACTIVE",
            "SUSPENDED",
            "CLOSED"
    })
    void shouldConvertLifecycleRequest(String status) {

        BankAccountMaintenanceRequest request =
                new BankAccountMaintenanceRequest(

                        null,

                        null,

                        status,

                        REASON
                );

        assertTrue(request.isLifecycleChange());

        BankAccountMaintenanceCommand.Lifecycle command =
                request.toLifecycle(ACCOUNT_ID, 2L);

        assertEquals(ACCOUNT_ID, command.accountId());

        assertEquals(2L, command.expectedVersion());

        assertEquals(
                BankAccountStatus.valueOf(status),
                command.targetStatus()
        );

        assertEquals(REASON, command.reason());
    }

    /**
     * Prevent ambiguous combinations of metadata
     * and lifecycle operations.
     */
    @Test
    void shouldRejectCombinedMaintenanceRequest() {

        BankAccountMaintenanceRequest request =
                new BankAccountMaintenanceRequest(

                        "Updated Payroll",

                        "PAYROLL",

                        "SUSPENDED",

                        REASON
                );

        assertThrows(

                InvalidBankAccountMaintenanceException.class,

                request::isLifecycleChange
        );
    }

    @Test
    void shouldRejectRequestWithoutMaintenanceFields() {

        BankAccountMaintenanceRequest request =
                new BankAccountMaintenanceRequest(

                        null,

                        null,

                        null,

                        REASON
                );

        assertThrows(

                InvalidBankAccountMaintenanceException.class,

                request::isLifecycleChange
        );
    }

    @Test
    void shouldRejectMetadataWithoutTitle() {

        BankAccountMaintenanceRequest request =
                new BankAccountMaintenanceRequest(

                        null,

                        "PAYROLL",

                        null,

                        REASON
                );

        assertThrows(

                InvalidBankAccountMaintenanceException.class,

                () -> request.toMetadata(ACCOUNT_ID, 1L)
        );
    }

    @Test
    void shouldRejectMetadataWithoutPurpose() {

        BankAccountMaintenanceRequest request =
                new BankAccountMaintenanceRequest(

                        "Business Payroll",

                        null,

                        null,

                        REASON
                );

        assertThrows(

                InvalidBankAccountMaintenanceException.class,

                () -> request.toMetadata(ACCOUNT_ID, 1L)
        );
    }

    /**
     * Unsupported purpose codes must not become
     * valid internal application commands.
     */
    @Test
    void shouldRejectInvalidAccountPurpose() {

        BankAccountMaintenanceRequest request =
                new BankAccountMaintenanceRequest(

                        "Business Payroll",

                        "INVALID",

                        null,

                        REASON
                );

        assertThrows(

                InvalidBankAccountMaintenanceException.class,

                () -> request.toMetadata(ACCOUNT_ID, 1L)
        );
    }

    @Test
    void shouldRejectInvalidAccountStatus() {

        BankAccountMaintenanceRequest request =
                new BankAccountMaintenanceRequest(

                        null,

                        null,

                        "INVALID",

                        REASON
                );

        assertThrows(

                InvalidBankAccountMaintenanceException.class,

                () -> request.toLifecycle(ACCOUNT_ID, 1L)
        );
    }

    /**
     * The existing application command must still
     * enforce mandatory business justification.
     */
    @Test
    void shouldRejectMissingReason() {

        BankAccountMaintenanceRequest request =
                new BankAccountMaintenanceRequest(

                        null,

                        null,

                        "SUSPENDED",

                        null
                );

        assertThrows(

                InvalidBankAccountMaintenanceException.class,

                () -> request.toLifecycle(ACCOUNT_ID, 1L)
        );
    }

    @Test
    void shouldRejectInvalidExpectedVersion() {

        BankAccountMaintenanceRequest request =
                new BankAccountMaintenanceRequest(

                        null,

                        null,

                        "SUSPENDED",

                        REASON
                );

        assertThrows(

                InvalidBankAccountMaintenanceException.class,

                () -> request.toLifecycle(ACCOUNT_ID, 0L)
        );
    }

    @Test
    void shouldRejectMetadataConversionOfLifecycleRequest() {

        BankAccountMaintenanceRequest request =
                new BankAccountMaintenanceRequest(

                        null,

                        null,

                        "SUSPENDED",

                        REASON
                );

        assertThrows(

                InvalidBankAccountMaintenanceException.class,

                () -> request.toMetadata(ACCOUNT_ID, 1L)
        );
    }

    @Test
    void shouldRejectLifecycleConversionOfMetadataRequest() {

        BankAccountMaintenanceRequest request =
                new BankAccountMaintenanceRequest(

                        "Business Payroll",

                        "PAYROLL",

                        null,

                        REASON
                );

        assertThrows(

                InvalidBankAccountMaintenanceException.class,

                () -> request.toLifecycle(ACCOUNT_ID, 1L)
        );
    }

    /**
     * Verify that every permitted application result
     * field is correctly mapped into the response.
     */
    @Test
    void shouldMapMaintenanceResponse() {

        BankAccountMaintenanceResult result =
                new BankAccountMaintenanceResult(

                        ACCOUNT_ID,

                        ACCOUNT_TYPE_ID,

                        "Business Payroll",

                        "7812",

                        BankAccountPurpose.PAYROLL,

                        "USD",

                        BankAccountStatus.SUSPENDED,

                        2L
                );

        BankAccountMaintenanceResponse response =
                BankAccountMaintenanceResponse.from(result);

        assertEquals(ACCOUNT_ID, response.id());

        assertEquals(
                ACCOUNT_TYPE_ID,
                response.accountTypeId()
        );

        assertEquals("Business Payroll", response.title());

        assertEquals("7812", response.lastFour());

        assertEquals(
                BankAccountPurpose.PAYROLL,
                response.purpose()
        );

        assertEquals("USD", response.currency());

        assertEquals(
                BankAccountStatus.SUSPENDED,
                response.status()
        );

        assertEquals(2L, response.version());
    }

    /**
     * Protect the response's explicit field allowlist.
     *
     * Adding restricted source, ownership or security
     * fields to this record must cause the test to fail.
     *
     * Actual serialized JSON is tested at the HTTP layer.
     */
    @Test
    void shouldExposeOnlyPermittedResponseFields() {

        Set<String> actualFields = Arrays.stream(

                        BankAccountMaintenanceResponse.class
                                .getRecordComponents()

                ).map(component -> component.getName())
                .collect(Collectors.toSet());

        assertEquals(

                Set.of(

                        "id",

                        "accountTypeId",

                        "title",

                        "lastFour",

                        "purpose",

                        "currency",

                        "status",

                        "version"
                ),

                actualFields
        );
    }

    /**
     * The request must not accept authority or version
     * information as part of its declared body fields.
     */
    @Test
    void shouldDeclareOnlyPermittedRequestFields() {

        Set<String> actualFields = Arrays.stream(

                        BankAccountMaintenanceRequest.class
                                .getRecordComponents()

                ).map(component -> component.getName())
                .collect(Collectors.toSet());

        assertEquals(

                Set.of(

                        "title",

                        "purpose",

                        "status",

                        "reason"
                ),

                actualFields
        );
    }
}