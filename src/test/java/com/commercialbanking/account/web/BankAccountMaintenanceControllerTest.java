package com.commercialbanking.account.web;

import com.commercialbanking.account.application.BankAccountMaintenanceCommand;
import com.commercialbanking.account.application.BankAccountMaintenanceResult;
import com.commercialbanking.account.application.BankAccountMaintenanceService;
import com.commercialbanking.account.application.InvalidBankAccountMaintenanceException;

import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;

import com.commercialbanking.common.web.CorrelationIdFilter;
import com.commercialbanking.common.web.ResourceVersionHeaders;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.patch;

import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.*;

/**
 * Controller tests for source bank account maintenance.
 *
 * Verifies:
 * - HTTP request routing.
 * - DTO-to-command conversion.
 * - If-Match validation.
 * - Strict JSON request validation.
 * - Safe response serialization.
 * - ETag and correlation ID consistency.
 *
 * Authentication and centralized error status mappings
 * are tested separately in P5.7.6.
 */
class BankAccountMaintenanceControllerTest {

    private static final UUID ACCOUNT_ID =
            UUID.randomUUID();

    private static final UUID ACCOUNT_TYPE_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final String ENDPOINT =
            "/api/v1/bank/accounts/" + ACCOUNT_ID;

    private static final String REASON =
            "Authorized account maintenance";

    private static final String LIFECYCLE_BODY = """
            {
                "status": "SUSPENDED",
                "reason": "Authorized account maintenance"
            }
            """;

    private BankAccountMaintenanceService service;

    private BankAccountMaintenanceController controller;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {

        service = mock(
                BankAccountMaintenanceService.class
        );

        controller =
                new BankAccountMaintenanceController(

                        service,

                        JsonMapper.builder().build()
                );

        /*
         * Reuse the real correlation filter to verify
         * HTTP header and response metadata consistency.
         *
         * This is a standalone MVC test, not a test of
         * the complete Spring Security filter chain.
         */
        mockMvc = MockMvcBuilders

                .standaloneSetup(controller)

                .addFilters(new CorrelationIdFilter())

                .build();
    }

    /**
     * Verifies metadata correction through the actual
     * HTTP route and checks safe response serialization.
     */
    @Test
    void shouldMaintainAccountMetadata() throws Exception {

        BankAccountMaintenanceCommand.Metadata expectedCommand =
                new BankAccountMaintenanceCommand.Metadata(

                        ACCOUNT_ID,

                        1L,

                        "Updated Business Payroll",

                        BankAccountPurpose.PAYROLL,

                        REASON
                );

        when(service.maintainMetadata(

                eq(expectedCommand),

                eq(CORRELATION_ID)

        )).thenReturn(

                result(
                        "Updated Business Payroll",
                        BankAccountStatus.ACTIVE
                )
        );

        mockMvc.perform(

                        patch(ENDPOINT)

                                .contentType(
                                        MediaType.APPLICATION_JSON
                                )

                                .header(
                                        HttpHeaders.IF_MATCH,
                                        "\"1\""
                                )

                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID.toString()
                                )

                                .content("""
                                {
                                    "title": "Updated Business Payroll",
                                    "purpose": "PAYROLL",
                                    "reason": "Authorized account maintenance"
                                }
                                """)
                )

                .andExpect(status().isOk())

                .andExpect(
                        header().string(
                                HttpHeaders.ETAG,
                                "\"2\""
                        )
                )

                .andExpect(
                        header().string(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID.toString()
                        )
                )

                .andExpect(
                        jsonPath("$.data.id")
                                .value(ACCOUNT_ID.toString())
                )

                .andExpect(
                        jsonPath("$.data.accountTypeId")
                                .value(
                                        ACCOUNT_TYPE_ID.toString()
                                )
                )

                .andExpect(
                        jsonPath("$.data.title")
                                .value("Updated Business Payroll")
                )

                .andExpect(
                        jsonPath("$.data.purpose")
                                .value("PAYROLL")
                )

                .andExpect(
                        jsonPath("$.data.status")
                                .value("ACTIVE")
                )

                .andExpect(
                        jsonPath("$.data.version")
                                .value(2)
                )

                .andExpect(
                        jsonPath("$.data.lastFour")
                                .value("7812")
                )

                .andExpect(
                        jsonPath("$.meta.correlationId")
                                .value(CORRELATION_ID.toString())
                )

                // Restricted account information must
                // never appear in the serialized response.
                .andExpect(
                        jsonPath("$.data.sourceAccountRef")
                                .doesNotExist()
                )

                .andExpect(
                        jsonPath("$.data.ownerCustomerRef")
                                .doesNotExist()
                )

                .andExpect(
                        jsonPath("$.data.epoch")
                                .doesNotExist()
                )

                .andExpect(
                        jsonPath("$.data.reason")
                                .doesNotExist()
                )

                .andExpect(
                        jsonPath("$.data.bankId")
                                .doesNotExist()
                );

        verify(service).maintainMetadata(

                expectedCommand,

                CORRELATION_ID
        );

        verifyNoMoreInteractions(service);
    }

    /**
     * Verifies lifecycle command delegation and the
     * returned persisted account status and version.
     */
    @Test
    void shouldMaintainAccountLifecycle() throws Exception {

        BankAccountMaintenanceCommand.Lifecycle expectedCommand =
                new BankAccountMaintenanceCommand.Lifecycle(

                        ACCOUNT_ID,

                        1L,

                        BankAccountStatus.SUSPENDED,

                        REASON
                );

        when(service.maintainLifecycle(

                eq(expectedCommand),

                eq(CORRELATION_ID)

        )).thenReturn(

                result(
                        "Business Payroll",
                        BankAccountStatus.SUSPENDED
                )
        );

        mockMvc.perform(

                        patch(ENDPOINT)

                                .contentType(
                                        MediaType.APPLICATION_JSON
                                )

                                .header(
                                        HttpHeaders.IF_MATCH,
                                        "\"1\""
                                )

                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID.toString()
                                )

                                .content(LIFECYCLE_BODY)
                )

                .andExpect(status().isOk())

                .andExpect(
                        header().string(
                                HttpHeaders.ETAG,
                                "\"2\""
                        )
                )

                .andExpect(
                        jsonPath("$.data.status")
                                .value("SUSPENDED")
                )

                .andExpect(
                        jsonPath("$.data.version")
                                .value(2)
                )

                .andExpect(
                        jsonPath("$.meta.correlationId")
                                .value(
                                        CORRELATION_ID.toString()
                                )
                );

        verify(service).maintainLifecycle(

                expectedCommand,

                CORRELATION_ID
        );

        verifyNoMoreInteractions(service);
    }

    /**
     * Missing If-Match must be rejected before
     * invoking any maintenance operation.
     *
     * Expected HTTP mapping in P5.7.6: 428.
     */
    @Test
    void shouldRejectMissingIfMatch() {

        MockHttpServletRequest request =
                new MockHttpServletRequest();

        assertThrows(

                ResourceVersionHeaders
                        .MissingIfMatchException.class,

                () -> controller.maintainAccount(

                        ACCOUNT_ID,

                        LIFECYCLE_BODY,

                        CORRELATION_ID.toString(),

                        request
                )
        );

        verifyNoInteractions(service);
    }

    /**
     * Require exactly one strong, quoted,
     * positive resource version.
     */
    @ParameterizedTest
    @ValueSource(strings = {

            "1",

            "W/\"1\"",

            "*",

            "\"0\"",

            "\"1\", \"2\""
    })
    void shouldRejectMalformedIfMatch(String header) {

        MockHttpServletRequest request =
                requestWithVersion(header);

        assertThrows(

                ResourceVersionHeaders
                        .InvalidIfMatchException.class,

                () -> controller.maintainAccount(

                        ACCOUNT_ID,

                        LIFECYCLE_BODY,

                        CORRELATION_ID.toString(),

                        request
                )
        );

        verifyNoInteractions(service);
    }

    /**
     * Multiple If-Match headers must not be collapsed
     * into an ambiguous maintenance precondition.
     */
    @Test
    void shouldRejectMultipleIfMatchHeaders() {

        MockHttpServletRequest request =
                requestWithVersion("\"1\"");

        request.addHeader(
                HttpHeaders.IF_MATCH,
                "\"2\""
        );

        assertThrows(

                ResourceVersionHeaders
                        .InvalidIfMatchException.class,

                () -> controller.maintainAccount(

                        ACCOUNT_ID,

                        LIFECYCLE_BODY,

                        CORRELATION_ID.toString(),

                        request
                )
        );

        verifyNoInteractions(service);
    }

    /**
     * Reject malformed JSON, unsupported fields,
     * duplicate properties and incorrect JSON types.
     *
     * None of these requests may reach the service.
     */
    @ParameterizedTest
    @ValueSource(strings = {

            // Request body must be a JSON object.
            "[]",

            // Malformed JSON syntax.
            "{\"status\":",

            // Client-controlled bank scope is prohibited.
            "{\"status\":\"SUSPENDED\",\"bankId\":\"foreign\"}",

            // Version belongs in If-Match, not the body.
            "{\"status\":\"SUSPENDED\",\"version\":1}",

            // Implicit numeric-to-string coercion is prohibited.
            "{\"status\":123}",

            // Explicit null is not a valid supplied value.
            "{\"status\":null}",

            // Duplicate lifecycle instructions are ambiguous.
            "{\"status\":\"ACTIVE\",\"status\":\"SUSPENDED\"}",

            // Additional JSON content must be rejected.
            "{\"status\":\"SUSPENDED\"} {}"
    })
    void shouldRejectMalformedRequestBody(String body) {

        assertThrows(

                BankAccountMaintenanceController
                        .MalformedBodyException.class,

                () -> controller.maintainAccount(

                        ACCOUNT_ID,

                        body,

                        CORRELATION_ID.toString(),

                        requestWithVersion("\"1\"")
                )
        );

        verifyNoInteractions(service);
    }

    /**
     * Syntactically correct JSON may still violate
     * the existing maintenance command contract.
     *
     * Expected HTTP mapping in P5.7.6: 422.
     */
    @ParameterizedTest
    @ValueSource(strings = {

            // Invalid lifecycle status.
            "{\"status\":\"INVALID\",\"reason\":\"Authorized change\"}",

            // Missing mandatory maintenance reason.
            "{\"status\":\"SUSPENDED\"}",

            // Metadata and lifecycle changes cannot be combined.
            "{\"title\":\"Updated\",\"purpose\":\"PAYROLL\","
                    + "\"status\":\"SUSPENDED\","
                    + "\"reason\":\"Authorized change\"}",

            // Unsupported account purpose.
            "{\"title\":\"Updated\",\"purpose\":\"INVALID\","
                    + "\"reason\":\"Authorized change\"}"
    })
    void shouldRejectSemanticallyInvalidRequest(String body) {

        assertThrows(

                InvalidBankAccountMaintenanceException.class,

                () -> controller.maintainAccount(

                        ACCOUNT_ID,

                        body,

                        CORRELATION_ID.toString(),

                        requestWithVersion("\"1\"")
                )
        );

        verifyNoInteractions(service);
    }

    /**
     * The controller must not swallow a stale-version
     * rejection from the application service.
     *
     * Centralized exception handling will convert
     * this exception into HTTP 412.
     */
    @Test
    void shouldPropagateStaleVersionFailure() {

        OptimisticLockException failure =
                new OptimisticLockException(
                        "Bank account version has changed"
                );

        when(service.maintainLifecycle(

                any(
                        BankAccountMaintenanceCommand
                                .Lifecycle.class
                ),

                eq(CORRELATION_ID)

        )).thenThrow(failure);

        OptimisticLockException exception =
                assertThrows(

                        OptimisticLockException.class,

                        () -> controller.maintainAccount(

                                ACCOUNT_ID,

                                LIFECYCLE_BODY,

                                CORRELATION_ID.toString(),

                                requestWithVersion("\"1\"")
                        )
                );

        assertSame(failure, exception);
    }

    /**
     * Creates a synthetic HTTP request with the
     * specified conditional-update header.
     */
    private MockHttpServletRequest requestWithVersion(
            String version
    ) {

        MockHttpServletRequest request =
                new MockHttpServletRequest();

        request.addHeader(

                HttpHeaders.IF_MATCH,

                version
        );

        return request;
    }

    /**
     * Simulates a successfully persisted application
     * result with an incremented resource version.
     */
    private BankAccountMaintenanceResult result(

            String title,

            BankAccountStatus status

    ) {

        return new BankAccountMaintenanceResult(

                ACCOUNT_ID,

                ACCOUNT_TYPE_ID,

                title,

                "7812",

                BankAccountPurpose.PAYROLL,

                "USD",

                status,

                2L
        );
    }
}