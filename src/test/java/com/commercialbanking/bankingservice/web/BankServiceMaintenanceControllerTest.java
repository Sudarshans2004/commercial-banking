package com.commercialbanking.bankingservice.web;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.application.BankServiceCatalogService;
import com.commercialbanking.bankingservice.application.BankServiceCreationService;
import com.commercialbanking.bankingservice.application.BankServiceMaintenanceCommand;
import com.commercialbanking.bankingservice.application.BankServiceMaintenanceService;
import com.commercialbanking.bankingservice.application.BankServiceNotFoundException;

import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import com.commercialbanking.bankingservice.domain.policy.BankServiceNoChangeException;
import com.commercialbanking.bankingservice.domain.policy.BankServiceTransitionException;

import com.commercialbanking.bankingservice.web.dto.BankServiceResponse;

import com.commercialbanking.common.web.CorrelationIdFilter;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.mockito.Mockito.*;

import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.patch;

import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.*;

/**
 * Isolated MVC verification for service maintenance.
 *
 * Exercises HTTP mapping, request conversion,
 * precondition handling and standardized errors.
 *
 * Authentication filters and real security authorization
 * are covered separately in BankServiceCatalogSecurityTest.
 */
class BankServiceMaintenanceControllerTest {

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final String URL =
            "/api/v1/bank/services/" + SERVICE_ID;

    private static final String REASON =
            "Approved service maintenance";

    private static final String BODY = """
            {
                "displayName": "Monthly Statements",
                "reason": "Approved service maintenance"
            }
            """;

    private final BankServiceCatalogService catalogService =
            mock(BankServiceCatalogService.class);

    private final BankServiceCreationService creationService =
            mock(BankServiceCreationService.class);

    private final BankServiceMaintenanceService maintenanceService =
            mock(BankServiceMaintenanceService.class);

    private MockMvc mvc;

    @BeforeEach
    void setUp() {

        var controller = new BankServiceCatalogController(
                catalogService,
                creationService,
                maintenanceService
        );

        // Exercise the MVC controller and its actual
        // advice without enabling an unfinished route.
        mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(
                        new BankServiceCatalogErrors()
                )
                .build();
    }

    private BankServiceMaintenanceCommand expectedCommand() {

        return new BankServiceMaintenanceCommand(
                "Monthly Statements",
                null,
                REASON
        );
    }

    /**
     * Successful maintenance returns the actual
     * persisted version and standardized response.
     */
    @Test
    void shouldReturnUpdatedServiceAndETag()
            throws Exception {

        var response = new BankServiceResponse(
                SERVICE_ID,
                BankServiceCode.STATEMENTS,
                "Monthly Statements",
                BankServiceScope.ACCOUNT,
                BankServiceStatus.ACTIVE,
                List.of(
                        "STATEMENTS.DOWNLOAD",
                        "STATEMENTS.VIEW"
                ),
                2L
        );

        when(maintenanceService.maintain(
                SERVICE_ID,
                expectedCommand(),
                1L,
                CORRELATION_ID
        )).thenReturn(response);

        mvc.perform(
                        patch(URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header(HttpHeaders.IF_MATCH, "\"1\"")
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(BODY)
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
                                HttpHeaders.CACHE_CONTROL,
                                "no-store"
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
                                .value(SERVICE_ID.toString())
                )

                .andExpect(
                        jsonPath("$.data.displayName")
                                .value("Monthly Statements")
                )

                .andExpect(
                        jsonPath("$.data.status")
                                .value("ACTIVE")
                )

                .andExpect(
                        jsonPath("$.data.version")
                                .value(2)
                );

        verify(maintenanceService).maintain(
                SERVICE_ID,
                expectedCommand(),
                1L,
                CORRELATION_ID
        );

        verifyNoInteractions(
                catalogService,
                creationService
        );
    }

    /**
     * Missing preconditions must not reach
     * the business mutation layer.
     */
    @Test
    void shouldRejectMissingIfMatch()
            throws Exception {

        mvc.perform(
                        patch(URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(BODY)
                )
                .andExpect(status().is(428))

                .andExpect(
                        jsonPath("$.error.code")
                                .value("PRECONDITION_REQUIRED")
                );

        verifyNoInteractions(maintenanceService);
    }

    /**
     * Weak, wildcard, unquoted and invalid
     * resource versions must be rejected.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "W/\"1\"",
            "*",
            "1",
            "\"0\""
    })
    void shouldRejectInvalidIfMatch(String value)
            throws Exception {

        mvc.perform(
                        patch(URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header(HttpHeaders.IF_MATCH, value)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(BODY)
                )
                .andExpect(status().isBadRequest())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("REQUEST_MALFORMED")
                );

        verifyNoInteractions(maintenanceService);
    }

    @Test
    void shouldRejectRepeatedIfMatch()
            throws Exception {

        mvc.perform(
                        patch(URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header(
                                        HttpHeaders.IF_MATCH,
                                        "\"1\"",
                                        "\"2\""
                                )
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(BODY)
                )
                .andExpect(status().isBadRequest())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("REQUEST_MALFORMED")
                );

        verifyNoInteractions(maintenanceService);
    }

    /**
     * Valid JSON with an unsupported service status
     * is a semantic validation failure.
     */
    @Test
    void shouldRejectUnsupportedStatus()
            throws Exception {

        mvc.perform(
                        patch(URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header(HttpHeaders.IF_MATCH, "\"1\"")
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content("""
                                {
                                    "status": "DELETED",
                                    "reason": "Approved maintenance"
                                }
                                """)
                )
                .andExpect(status().is(422))

                .andExpect(
                        jsonPath("$.error.code")
                                .value("VALIDATION_FAILED")
                );

        verifyNoInteractions(maintenanceService);
    }

    /**
     * Verifies the shared HTTP contract for
     * application-level maintenance failures.
     */
    static Stream<Arguments> maintenanceErrors() {

        return Stream.of(

                Arguments.of(
                        new BankServiceNotFoundException(
                                "Resource not found"
                        ),
                        404,
                        "RESOURCE_NOT_FOUND"
                ),

                Arguments.of(
                        new BankServiceTransitionException(
                                "Invalid transition"
                        ),
                        409,
                        "STATE_CONFLICT"
                ),

                Arguments.of(
                        new OptimisticLockException(
                                "Stale version"
                        ),
                        412,
                        "PRECONDITION_FAILED"
                ),

                Arguments.of(
                        new OptimisticLockingFailureException(
                                "Concurrent modification"
                        ),
                        412,
                        "PRECONDITION_FAILED"
                ),

                Arguments.of(
                        new BankServiceNoChangeException(
                                "No change detected"
                        ),
                        422,
                        "VALIDATION_FAILED"
                ),

                Arguments.of(
                        new UnauthorizedBankAdminException(
                                "Bank Admin access required"
                        ),
                        403,
                        "ACTION_FORBIDDEN"
                ),

                Arguments.of(
                        new DataAccessResourceFailureException(
                                "Simulated dependency failure"
                        ),
                        503,
                        "DEPENDENCY_UNAVAILABLE"
                )
        );
    }

    @ParameterizedTest
    @MethodSource("maintenanceErrors")
    void shouldMapMaintenanceErrors(
            RuntimeException failure,
            int expectedStatus,
            String expectedCode
    ) throws Exception {

        when(maintenanceService.maintain(
                SERVICE_ID,
                expectedCommand(),
                1L,
                CORRELATION_ID
        )).thenThrow(failure);

        mvc.perform(
                        patch(URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header(HttpHeaders.IF_MATCH, "\"1\"")
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(BODY)
                )
                .andExpect(status().is(expectedStatus))

                .andExpect(
                        jsonPath("$.error.code")
                                .value(expectedCode)
                )

                .andExpect(
                        jsonPath("$.error.correlationId")
                                .value(CORRELATION_ID.toString())
                )

                .andExpect(
                        header().string(
                                HttpHeaders.CACHE_CONTROL,
                                "no-store"
                        )
                );
    }
}