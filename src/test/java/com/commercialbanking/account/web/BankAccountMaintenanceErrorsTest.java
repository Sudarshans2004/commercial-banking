package com.commercialbanking.account.web;

import com.commercialbanking.account.application.BankAccountLifecycleConflictException;
import com.commercialbanking.account.application.BankAccountMaintenanceCommand;
import com.commercialbanking.account.application.BankAccountMaintenanceService;
import com.commercialbanking.account.application.BankAccountNotFoundException;
import com.commercialbanking.account.application.InvalidBankAccountMaintenanceException;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.ApiErrorResponseWriter;
import com.commercialbanking.common.web.CorrelationIdFilter;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.patch;

import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.*;

/**
 * Verifies source account maintenance HTTP error mappings.
 *
 * Uses the real controller and shared error writer to
 * verify the public response rather than testing only
 * individual exception handler methods.
 *
 * Production authentication and transaction enforcement
 * are verified separately.
 */
class BankAccountMaintenanceErrorsTest {

    private static final UUID ACCOUNT_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final String ENDPOINT =
            "/api/v1/bank/accounts/" + ACCOUNT_ID;

    private static final String VALID_BODY = """
            {
                "status": "SUSPENDED",
                "reason": "Authorized account suspension"
            }
            """;

    /*
     * Deliberately sensitive-looking synthetic text.
     *
     * Public responses must use shared safe messages,
     * not the exception's original internal message.
     */
    private static final String INTERNAL_MESSAGE =
            "INTERNAL_TEST_DETAIL_NOT_FOR_CLIENT";

    private BankAccountMaintenanceService service;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {

        service = mock(
                BankAccountMaintenanceService.class
        );

        JsonMapper jsonMapper =
                JsonMapper.builder().build();

        BankAccountMaintenanceController controller =
                new BankAccountMaintenanceController(
                        service,
                        jsonMapper
                );

        ApiErrorResponseWriter responseWriter =
                new ApiErrorResponseWriter(jsonMapper);

        BankAccountMaintenanceErrors errorHandler =
                new BankAccountMaintenanceErrors(
                        responseWriter
                );

        /*
         * Register the actual exception advice and
         * correlation filter for this standalone MVC test.
         */
        mockMvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(errorHandler)
                .addFilters(new CorrelationIdFilter())
                .build();
    }

    /**
     * Verifies application-service exception mappings
     * using actual HTTP requests.
     */
    @ParameterizedTest
    @MethodSource("serviceFailures")
    void shouldMapApplicationServiceFailure(

            RuntimeException failure,

            ApiErrorCode expectedCode

    ) throws Exception {

        when(service.maintainLifecycle(

                any(BankAccountMaintenanceCommand.Lifecycle.class),

                eq(CORRELATION_ID)

        )).thenThrow(failure);

        ResultActions response = mockMvc.perform(

                patch(ENDPOINT)

                        .contentType(MediaType.APPLICATION_JSON)

                        .header(
                                HttpHeaders.IF_MATCH,
                                "\"1\""
                        )

                        .header(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID.toString()
                        )

                        .content(VALID_BODY)
        );

        assertError(response, expectedCode);

        verify(service).maintainLifecycle(

                any(BankAccountMaintenanceCommand.Lifecycle.class),

                eq(CORRELATION_ID)
        );

        verifyNoMoreInteractions(service);
    }

    /**
     * Every known application failure must map to
     * its corresponding safe shared API error code.
     */
    private static Stream<Arguments> serviceFailures() {

        return Stream.of(

                Arguments.of(

                        new UnauthorizedBankAdminException(
                                INTERNAL_MESSAGE
                        ),

                        ApiErrorCode.ACTION_FORBIDDEN
                ),

                Arguments.of(

                        new BankAccountNotFoundException(
                                INTERNAL_MESSAGE
                        ),

                        ApiErrorCode.RESOURCE_NOT_FOUND
                ),

                Arguments.of(

                        new BankAccountLifecycleConflictException(
                                INTERNAL_MESSAGE
                        ),

                        ApiErrorCode.STATE_CONFLICT
                ),

                Arguments.of(

                        new OptimisticLockException(
                                INTERNAL_MESSAGE
                        ),

                        ApiErrorCode.PRECONDITION_FAILED
                ),

                Arguments.of(

                        new OptimisticLockingFailureException(
                                INTERNAL_MESSAGE
                        ),

                        ApiErrorCode.PRECONDITION_FAILED
                ),

                Arguments.of(

                        new InvalidBankAccountMaintenanceException(
                                INTERNAL_MESSAGE
                        ),

                        ApiErrorCode.VALIDATION_FAILED
                ),

                Arguments.of(

                        new DataAccessResourceFailureException(
                                INTERNAL_MESSAGE
                        ),

                        ApiErrorCode.DEPENDENCY_UNAVAILABLE
                )
        );
    }

    /**
     * An absent If-Match header must return 428.
     *
     * No business operation may be invoked.
     */
    @Test
    void shouldReturn428ForMissingIfMatch()
            throws Exception {

        ResultActions response = mockMvc.perform(

                patch(ENDPOINT)

                        .contentType(MediaType.APPLICATION_JSON)

                        .header(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID.toString()
                        )

                        .content(VALID_BODY)
        );

        assertError(

                response,

                ApiErrorCode.PRECONDITION_REQUIRED
        );

        verifyNoInteractions(service);
    }

    /**
     * Reject invalid conditional-update headers
     * through the shared malformed-request contract.
     */
    @Test
    void shouldReturn400ForMalformedIfMatch()
            throws Exception {

        ResultActions response = mockMvc.perform(

                patch(ENDPOINT)

                        .contentType(MediaType.APPLICATION_JSON)

                        .header(
                                HttpHeaders.IF_MATCH,
                                "W/\"1\""
                        )

                        .header(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID.toString()
                        )

                        .content(VALID_BODY)
        );

        assertError(

                response,

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(service);
    }

    /**
     * Malformed JSON must be rejected without exposing
     * the underlying Jackson parsing exception.
     */
    @Test
    void shouldReturn400ForMalformedJson()
            throws Exception {

        ResultActions response = mockMvc.perform(

                patch(ENDPOINT)

                        .contentType(MediaType.APPLICATION_JSON)

                        .header(
                                HttpHeaders.IF_MATCH,
                                "\"1\""
                        )

                        .header(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID.toString()
                        )

                        .content("{\"status\":")
        );

        assertError(

                response,

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(service);
    }

    /**
     * Reject a request with no required JSON body.
     *
     * Spring MVC detects this before entering the
     * maintenance controller method.
     */
    @Test
    void shouldReturn400ForMissingRequestBody()
            throws Exception {

        ResultActions response = mockMvc.perform(

                patch(ENDPOINT)

                        .contentType(MediaType.APPLICATION_JSON)

                        .header(
                                HttpHeaders.IF_MATCH,
                                "\"1\""
                        )

                        .header(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID.toString()
                        )
        );

        assertError(

                response,

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(service);
    }

    /**
     * The account path identifier must be a valid UUID.
     */
    @Test
    void shouldReturn400ForInvalidAccountId()
            throws Exception {

        ResultActions response = mockMvc.perform(

                patch("/api/v1/bank/accounts/invalid-uuid")

                        .contentType(MediaType.APPLICATION_JSON)

                        .header(
                                HttpHeaders.IF_MATCH,
                                "\"1\""
                        )

                        .header(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID.toString()
                        )

                        .content(VALID_BODY)
        );

        assertError(

                response,

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(service);
    }

    /**
     * A syntactically valid JSON request containing
     * an unsupported purpose must return HTTP 422.
     */
    @Test
    void shouldReturn422ForInvalidPurpose()
            throws Exception {

        ResultActions response = mockMvc.perform(

                patch(ENDPOINT)

                        .contentType(MediaType.APPLICATION_JSON)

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
                                    "title": "Updated Account",
                                    "purpose": "INVALID",
                                    "reason": "Authorized correction"
                                }
                                """)
        );

        assertError(

                response,

                ApiErrorCode.VALIDATION_FAILED
        );

        verifyNoInteractions(service);
    }

    /**
     * Prevent clients from submitting bank scope
     * or other restricted authority information.
     */
    @Test
    void shouldReturn400ForUnauthorizedRequestField()
            throws Exception {

        ResultActions response = mockMvc.perform(

                patch(ENDPOINT)

                        .contentType(MediaType.APPLICATION_JSON)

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
                                    "status": "SUSPENDED",
                                    "reason": "Authorized suspension",
                                    "bankId": "foreign-bank"
                                }
                                """)
        );

        assertError(

                response,

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(service);
    }

    /**
     * Common assertions for the public error contract.
     *
     * Verifies HTTP status, safe error message,
     * correlation ID and non-cacheable error responses.
     */
    private void assertError(

            ResultActions response,

            ApiErrorCode expectedCode

    ) throws Exception {

        response

                .andExpect(
                        status().is(
                                expectedCode.getStatus().value()
                        )
                )

                .andExpect(
                        content().contentTypeCompatibleWith(
                                MediaType.APPLICATION_JSON
                        )
                )

                .andExpect(
                        header().string(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID.toString()
                        )
                )

                .andExpect(
                        header().string(
                                HttpHeaders.CACHE_CONTROL,
                                "no-store"
                        )
                )

                .andExpect(
                        jsonPath("$.error.code")
                                .value(expectedCode.name())
                )

                .andExpect(
                        jsonPath("$.error.message")
                                .value(expectedCode.getMessage())
                )

                .andExpect(
                        jsonPath("$.error.correlationId")
                                .value(CORRELATION_ID.toString())
                )

                // Internal exception details must not leak.
                .andExpect(
                        content().string(
                                org.hamcrest.Matchers.not(
                                        org.hamcrest.Matchers.containsString(
                                                INTERNAL_MESSAGE
                                        )
                                )
                        )
                )

                .andExpect(
                        jsonPath("$.data").doesNotExist()
                )

                .andExpect(
                        jsonPath("$.error.stackTrace").doesNotExist()
                );
    }
}