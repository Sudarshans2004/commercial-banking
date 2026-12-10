package com.commercialbanking.account.web;

import com.commercialbanking.account.application.CompanyAccountLinkCreateCommand;
import com.commercialbanking.account.application.CompanyAccountLinkCreationService;
import com.commercialbanking.account.application.BankAccountNotFoundException;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.common.idempotency.CommandResult;

import com.commercialbanking.common.web.ApiErrorResponseWriter;
import com.commercialbanking.common.web.CorrelationIdFilter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CompanyAccountLinkCreationControllerTest {

    private static final UUID COMPANY_ID = UUID.randomUUID();
    private static final UUID ACCOUNT_ID = UUID.randomUUID();
    private static final UUID LINK_ID = UUID.randomUUID();
    private static final UUID CORRELATION_ID = UUID.randomUUID();

    private static final String KEY = "LINK-CREATE-001";

    private static final String REASON =
            "Verified company account ownership";

    private static final String PATH =
            "/api/v1/bank/companies/" + COMPANY_ID + "/links";

    private CompanyAccountLinkCreationService service;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {

        service = mock(CompanyAccountLinkCreationService.class);

        var controller =
                new CompanyAccountLinkCreationController(service);

        var writer = new ApiErrorResponseWriter(
                JsonMapper.builder().build()
        );

        mockMvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(
                        new CompanyAccountLinkCreationErrors(writer)
                )
                .addFilters(new CorrelationIdFilter())
                .build();
    }

    // Verify successful creation and safe response mapping.
    @Test
    void shouldCreateCompanyAccountLink() throws Exception {

        when(service.create(command(), KEY, CORRELATION_ID))
                .thenReturn(new CommandResult(
                        LINK_ID.toString(), 201
                ));

        mockMvc.perform(
                        post(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("Idempotency-Key", KEY)
                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(validBody())
                )
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.data.id")
                        .value(LINK_ID.toString()))
                .andExpect(jsonPath("$.data.status").value("LINKED"))
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.meta.correlationId")
                        .value(CORRELATION_ID.toString()))
                .andExpect(jsonPath("$.data.actorRef").doesNotExist())
                .andExpect(jsonPath("$.data.reason").doesNotExist());

        verify(service).create(command(), KEY, CORRELATION_ID);
    }

    @Test
    void shouldRejectMissingIdempotencyKey() throws Exception {

        mockMvc.perform(
                        post(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(validBody())
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));

        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "invalid key", "   "})
    void shouldRejectInvalidIdempotencyKey(
            String key
    ) throws Exception {

        mockMvc.perform(
                        post(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("Idempotency-Key", key)
                                .content(validBody())
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void shouldRejectMultipleIdempotencyKeys() throws Exception {

        mockMvc.perform(
                        post(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("Idempotency-Key", KEY, "OTHER-KEY")
                                .content(validBody())
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{",
            "[]",
            "{\"accountId\":12}",
            "{\"accountId\":\"invalid\"}",
            "{\"reason\":true}",
            "{\"reason\":\"first\",\"reason\":\"second\"}",
            "{\"bankId\":\"untrusted\"}",
            "{} {}"
    })
    void shouldRejectMalformedRequest(
            String body
    ) throws Exception {

        mockMvc.perform(
                        post(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("Idempotency-Key", KEY)
                                .content(body)
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));

        verifyNoInteractions(service);
    }

    @Test
    void shouldRejectMissingAccountId() throws Exception {

        mockMvc.perform(
                        post(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("Idempotency-Key", KEY)
                                .content("""
                                        {"reason":"Verified ownership"}
                                        """)
                )
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.error.code")
                        .value("VALIDATION_FAILED"));

        verifyNoInteractions(service);
    }

    @Test
    void shouldRejectInvalidReason() throws Exception {

        mockMvc.perform(
                        post(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("Idempotency-Key", KEY)
                                .content("""
                                        {
                                          "accountId":"%s",
                                          "reason":"bad"
                                        }
                                        """.formatted(ACCOUNT_ID))
                )
                .andExpect(status().is(422));

        verifyNoInteractions(service);
    }

    @Test
    void shouldConcealUnauthorizedResource() throws Exception {

        when(service.create(any(), eq(KEY), any()))
                .thenThrow(new BankAccountNotFoundException(
                        "Internal ownership mismatch"
                ));

        mockMvc.perform(
                        post(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("Idempotency-Key", KEY)
                                .content(validBody())
                )
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code")
                        .value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void shouldRejectUnauthorizedAdministrator() throws Exception {

        when(service.create(any(), eq(KEY), any()))
                .thenThrow(new UnauthorizedBankAdminException(
                        "Current authority required"
                ));

        mockMvc.perform(
                        post(PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("Idempotency-Key", KEY)
                                .content(validBody())
                )
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"));
    }

    private CompanyAccountLinkCreateCommand command() {

        return new CompanyAccountLinkCreateCommand(
                COMPANY_ID, ACCOUNT_ID, REASON
        );
    }

    private String validBody() {

        return """
                {
                    "accountId":"%s",
                    "reason":"%s"
                }
                """.formatted(ACCOUNT_ID, REASON);
    }
}