package com.commercialbanking.account.web;

import com.commercialbanking.account.application.*;
import com.commercialbanking.account.domain.CompanyAccountLinkStatus;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.common.web.ApiErrorResponseWriter;
import com.commercialbanking.common.web.CorrelationIdFilter;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CompanyAccountLinkWithdrawalControllerTest {

    private static final UUID COMPANY_ID = UUID.randomUUID();
    private static final UUID LINK_ID = UUID.randomUUID();
    private static final UUID ACCOUNT_ID = UUID.randomUUID();
    private static final UUID CORRELATION_ID = UUID.randomUUID();

    private static final String REASON =
            "Company requested account withdrawal";

    private static final String PATH =
            "/api/v1/bank/companies/"
            + COMPANY_ID + "/links/" + LINK_ID;

    private CompanyAccountLinkWithdrawalService service;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {

        service = mock(
                CompanyAccountLinkWithdrawalService.class
        );

        var writer = new ApiErrorResponseWriter(
                JsonMapper.builder().build()
        );

        mockMvc = MockMvcBuilders
                .standaloneSetup(
                        new CompanyAccountLinkWithdrawalController(
                                service
                        )
                )
                .setControllerAdvice(
                        new CompanyAccountLinkWithdrawalErrors(
                                writer
                        )
                )
                .addFilters(new CorrelationIdFilter())
                .build();
    }

    @Test
    void shouldWithdrawLinkAndReturnUpdatedETag()
            throws Exception {

        var result = new CompanyAccountLinkWithdrawalResult(
                LINK_ID,
                COMPANY_ID,
                ACCOUNT_ID,
                CompanyAccountLinkStatus.ENDED,
                Instant.parse("2026-12-09T10:00:00Z"),
                2L
        );

        when(service.end(command(), CORRELATION_ID))
                .thenReturn(result);

        mockMvc.perform(
                        patch(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("If-Match", "\"1\"")
                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(validBody())
                )
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.data.id")
                        .value(LINK_ID.toString()))
                .andExpect(jsonPath("$.data.status").value("ENDED"))
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.endedAt").exists())
                .andExpect(jsonPath("$.data.reason").doesNotExist())
                .andExpect(jsonPath("$.meta.correlationId")
                        .value(CORRELATION_ID.toString()));

        verify(service).end(command(), CORRELATION_ID);
    }

    @Test
    void shouldRejectMissingIfMatch() throws Exception {

        mockMvc.perform(
                        patch(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(validBody())
                )
                .andExpect(status().is(428))
                .andExpect(jsonPath("$.error.code")
                        .value("PRECONDITION_REQUIRED"));

        verifyNoInteractions(service);
    }

    // Reject weak, wildcard and malformed resource versions.
    @ParameterizedTest
    @ValueSource(strings = {
            "1",
            "*",
            "W/\"1\"",
            "\"0\"",
            "\"1\", \"2\""
    })
    void shouldRejectInvalidIfMatch(String value)
            throws Exception {

        mockMvc.perform(
                        patch(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("If-Match", value)
                                .content(validBody())
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void shouldRejectMultipleIfMatchHeaders()
            throws Exception {

        mockMvc.perform(
                        patch(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("If-Match", "\"1\"", "\"2\"")
                                .content(validBody())
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{",
            "[]",
            "{\"status\":true}",
            "{\"reason\":123}",
            "{\"status\":\"ENDED\",\"status\":\"LINKED\"}",
            "{\"bankId\":\"untrusted\"}",
            "{} {}"
    })
    void shouldRejectMalformedBody(String body)
            throws Exception {

        mockMvc.perform(
                        patch(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("If-Match", "\"1\"")
                                .content(body)
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"status\":\"LINKED\",\"reason\":\"Valid reason\"}",
            "{\"status\":\"ENDED\",\"reason\":\"bad\"}",
            "{\"reason\":\"Valid reason\"}",
            "{\"status\":\"ENDED\"}"
    })
    void shouldRejectInvalidWithdrawalCommand(String body)
            throws Exception {

        mockMvc.perform(
                        patch(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("If-Match", "\"1\"")
                                .content(body)
                )
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.error.code")
                        .value("VALIDATION_FAILED"));

        verifyNoInteractions(service);
    }

    @Test
    void shouldReturn412ForStaleVersion() throws Exception {

        assertServiceError(
                new OptimisticLockException("Stale link version"),
                412,
                "PRECONDITION_FAILED"
        );
    }

    @Test
    void shouldReturn409ForAlreadyEndedLink() throws Exception {

        assertServiceError(
                new CompanyAccountLinkLifecycleConflictException(
                        "Already ended"
                ),
                409,
                "STATE_CONFLICT"
        );
    }

    @Test
    void shouldConcealMissingOrForeignLink() throws Exception {

        assertServiceError(
                new CompanyAccountLinkNotFoundException(),
                404,
                "RESOURCE_NOT_FOUND"
        );
    }

    @Test
    void shouldRejectUnauthorizedAdministrator() throws Exception {

        assertServiceError(
                new UnauthorizedBankAdminException(
                        "Current authority required"
                ),
                403,
                "ACTION_FORBIDDEN"
        );
    }

    @Test
    void shouldReturn503ForUnavailableDatabase() throws Exception {

        assertServiceError(
                new DataAccessResourceFailureException(
                        "Simulated database failure"
                ),
                503,
                "DEPENDENCY_UNAVAILABLE"
        );
    }

    private void assertServiceError(
            RuntimeException exception,
            int expectedStatus,
            String expectedCode
    ) throws Exception {

        when(service.end(eq(command()), any(UUID.class)))
                .thenThrow(exception);

        mockMvc.perform(
                        patch(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("If-Match", "\"1\"")
                                .content(validBody())
                )
                .andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.error.code")
                        .value(expectedCode));
    }

    private CompanyAccountLinkEndCommand command() {

        return new CompanyAccountLinkEndCommand(
                COMPANY_ID,
                LINK_ID,
                1L,
                REASON
        );
    }

    private String validBody() {

        return """
                {
                    "status": "ENDED",
                    "reason": "%s"
                }
                """.formatted(REASON);
    }
}