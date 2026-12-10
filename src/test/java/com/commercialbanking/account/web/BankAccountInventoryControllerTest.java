package com.commercialbanking.account.web;

import com.commercialbanking.account.application.BankAccountInventoryItem;
import com.commercialbanking.account.application.BankAccountInventoryPage;
import com.commercialbanking.account.application.BankAccountInventoryQuery;
import com.commercialbanking.account.application.BankAccountInventoryService;
import com.commercialbanking.account.application.InvalidBankAccountQueryException;
import com.commercialbanking.account.domain.AccountTypeFamily;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;
import com.commercialbanking.common.web.CorrelationIdFilter;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;
import com.commercialbanking.common.web.ApiErrorResponseWriter;

import org.springframework.dao.DataAccessResourceFailureException;

import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.*;

class BankAccountInventoryControllerTest {

    private static final String PATH =
            "/api/v1/bank/accounts";

    private static final UUID ACCOUNT_ID =
            UUID.randomUUID();

    private static final UUID PRODUCT_ID =
            UUID.randomUUID();

    private static final String CORRELATION_ID =
            UUID.randomUUID().toString();

    private BankAccountInventoryService service;

    private BankAccountInventoryController controller;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {

        service = mock(
                BankAccountInventoryService.class
        );

        controller =
                new BankAccountInventoryController(service);

        // Reuse the existing shared error response writer.
        ApiErrorResponseWriter responseWriter =
                new ApiErrorResponseWriter(
                        JsonMapper.builder().build()
                );

// Register the controller-scoped exception advice.
        mockMvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(
                        new BankAccountInventoryErrors(
                                responseWriter
                        )
                )
                .addFilters(new CorrelationIdFilter())
                .build();
    }

    /**
     * Verify HTTP 200 and the approved shared
     * paginated response envelope.
     */
    @Test
    void shouldReturnInventoryUsingStandardEnvelope()
            throws Exception {

        when(service.listAccounts(any(
                BankAccountInventoryQuery.class
        ))).thenReturn(
                new BankAccountInventoryPage(
                        List.of(inventoryItem()),
                        null,
                        25
                )
        );

        mockMvc.perform(
                        get(PATH)
                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isOk())

                .andExpect(
                        jsonPath("$.data").isArray()
                )

                .andExpect(
                        jsonPath("$.data.length()").value(1)
                )

                .andExpect(
                        jsonPath("$.data[0].id")
                                .value(ACCOUNT_ID.toString())
                )

                .andExpect(
                        jsonPath("$.data[0].accountTypeId")
                                .value(PRODUCT_ID.toString())
                )

                .andExpect(
                        jsonPath("$.data[0].title")
                                .value("Business Operating")
                )

                .andExpect(
                        jsonPath("$.data[0].lastFour")
                                .value("4521")
                )

                .andExpect(
                        jsonPath("$.data[0].productCode")
                                .value("COMM_DDA")
                )

                .andExpect(
                        jsonPath("$.data[0].family")
                                .value("DDA")
                )

                .andExpect(
                        jsonPath("$.data[0].status")
                                .value("ACTIVE")
                )

                .andExpect(
                        jsonPath("$.data[0].version")
                                .value(1)
                )

                .andExpect(
                        jsonPath("$.page.pageSize")
                                .value(25)
                )

                .andExpect(
                        jsonPath("$.meta.correlationId")
                                .value(CORRELATION_ID)
                )

                .andExpect(
                        header().string(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID
                        )
                );
    }

    /**
     * Every supported request filter must reach
     * the application service in validated form.
     */
    @Test
    void shouldBindAndForwardInventoryFilters()
            throws Exception {

        when(service.listAccounts(any(
                BankAccountInventoryQuery.class
        ))).thenReturn(
                new BankAccountInventoryPage(
                        List.of(),
                        null,
                        10
                )
        );

        mockMvc.perform(
                        get(PATH)
                                .param("status", "ACTIVE")
                                .param("purpose", "PAYROLL")
                                .param(
                                        "accountTypeId",
                                        PRODUCT_ID.toString()
                                )
                                .param("search", "  Payroll  ")
                                .param("pageSize", "10")
                )
                .andExpect(status().isOk());

        ArgumentCaptor<BankAccountInventoryQuery> captor =
                ArgumentCaptor.forClass(
                        BankAccountInventoryQuery.class
                );

        verify(service).listAccounts(captor.capture());

        BankAccountInventoryQuery query =
                captor.getValue();

        assertEquals(
                BankAccountStatus.ACTIVE,
                query.status()
        );

        assertEquals(
                BankAccountPurpose.PAYROLL,
                query.purpose()
        );

        assertEquals(
                PRODUCT_ID,
                query.accountTypeId()
        );

        // Normalization is handled by the query record.
        assertEquals("Payroll", query.search());

        assertEquals(10, query.pageSize());

        assertNull(query.cursor());
    }

    /**
     * Omitting page size must apply the architecture's
     * default page size of 25.
     */
    @Test
    void shouldApplyDefaultPageSize()
            throws Exception {

        when(service.listAccounts(any(
                BankAccountInventoryQuery.class
        ))).thenReturn(
                new BankAccountInventoryPage(
                        List.of(),
                        null,
                        25
                )
        );

        mockMvc.perform(get(PATH))
                .andExpect(status().isOk())

                .andExpect(
                        jsonPath("$.page.pageSize")
                                .value(25)
                );

        ArgumentCaptor<BankAccountInventoryQuery> captor =
                ArgumentCaptor.forClass(
                        BankAccountInventoryQuery.class
                );

        verify(service).listAccounts(captor.capture());

        assertEquals(
                25,
                captor.getValue().pageSize()
        );
    }

    /**
     * The controller must preserve the continuation cursor
     * returned by the application service.
     */
    @Test
    void shouldReturnNextCursor()
            throws Exception {

        String nextCursor = "test-next-cursor";

        when(service.listAccounts(any(
                BankAccountInventoryQuery.class
        ))).thenReturn(
                new BankAccountInventoryPage(
                        List.of(inventoryItem()),
                        nextCursor,
                        1
                )
        );

        mockMvc.perform(
                        get(PATH)
                                .param("pageSize", "1")
                )
                .andExpect(status().isOk())

                .andExpect(
                        jsonPath("$.page.nextCursor")
                                .value(nextCursor)
                )

                .andExpect(
                        jsonPath("$.page.pageSize")
                                .value(1)
                );
    }

    /**
     * The submitted continuation cursor must reach
     * the service for full scope and fingerprint validation.
     */
    @Test
    void shouldForwardSubmittedCursor()
            throws Exception {

        String suppliedCursor = "test-submitted-cursor";

        when(service.listAccounts(any(
                BankAccountInventoryQuery.class
        ))).thenReturn(
                new BankAccountInventoryPage(
                        List.of(),
                        null,
                        25
                )
        );

        mockMvc.perform(
                        get(PATH)
                                .param(
                                        "cursor",
                                        suppliedCursor
                                )
                )
                .andExpect(status().isOk());

        ArgumentCaptor<BankAccountInventoryQuery> captor =
                ArgumentCaptor.forClass(
                        BankAccountInventoryQuery.class
                );

        verify(service).listAccounts(captor.capture());

        assertEquals(
                suppliedCursor,
                captor.getValue().cursor()
        );
    }

    /**
     * No matching accounts is a valid successful
     * empty inventory response.
     */
    @Test
    void shouldReturnEmptyInventoryPage()
            throws Exception {

        when(service.listAccounts(any(
                BankAccountInventoryQuery.class
        ))).thenReturn(
                new BankAccountInventoryPage(
                        List.of(),
                        null,
                        25
                )
        );

        mockMvc.perform(get(PATH))
                .andExpect(status().isOk())

                .andExpect(
                        jsonPath("$.data").isArray()
                )

                .andExpect(
                        jsonPath("$.data.length()").value(0)
                )

                .andExpect(
                        jsonPath("$.page.pageSize").value(25)
                );
    }

    /**
     * Restricted source identifiers and internal
     * persistence fields must not appear in JSON.
     */
    @Test
    void shouldExcludeRestrictedAccountInformation()
            throws Exception {

        when(service.listAccounts(any(
                BankAccountInventoryQuery.class
        ))).thenReturn(
                new BankAccountInventoryPage(
                        List.of(inventoryItem()),
                        null,
                        25
                )
        );

        mockMvc.perform(get(PATH))
                .andExpect(status().isOk())

                .andExpect(
                        jsonPath("$.data[0].sourceAccountRef")
                                .doesNotHaveJsonPath()
                )

                .andExpect(
                        jsonPath("$.data[0].ownerCustomerRef")
                                .doesNotHaveJsonPath()
                )

                .andExpect(
                        jsonPath("$.data[0].accountNumber")
                                .doesNotHaveJsonPath()
                )

                .andExpect(
                        jsonPath("$.data[0].bankId")
                                .doesNotHaveJsonPath()
                )

                .andExpect(
                        jsonPath("$.data[0].epoch")
                                .doesNotHaveJsonPath()
                )

                .andExpect(
                        jsonPath("$.data[0].reason")
                                .doesNotHaveJsonPath()
                );
    }

    /**
     * Invalid enum values must fail request parameter
     * conversion before the application service executes.
     */
    @Test
    void shouldRejectInvalidAccountStatus()
            throws Exception {

        mockMvc.perform(
                        get(PATH)
                                .param("status", "UNKNOWN")
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void shouldRejectInvalidAccountPurpose()
            throws Exception {

        mockMvc.perform(
                        get(PATH)
                                .param("purpose", "INVALID")
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    /**
     * Malformed product identifiers must not reach
     * the application service or repository.
     */
    @Test
    void shouldRejectMalformedAccountTypeId()
            throws Exception {

        mockMvc.perform(
                        get(PATH)
                                .param(
                                        "accountTypeId",
                                        "not-a-uuid"
                                )
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void shouldRejectNonNumericPageSize()
            throws Exception {

        mockMvc.perform(
                        get(PATH)
                                .param("pageSize", "abc")
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    /**
     * Domain query validation must reject an excessive
     * page size before the service is called.
     *
     * Invoke the controller directly here because the
     * centralized HTTP exception mapping will be
     * implemented in P5.6.5.
     */
    @Test
    void shouldRejectPageSizeAboveMaximum() {

        assertThrows(
                InvalidBankAccountQueryException.class,
                () -> controller.listAccounts(
                        null,
                        null,
                        null,
                        null,
                        101,
                        null,
                        CORRELATION_ID
                )
        );

        verifyNoInteractions(service);
    }

    /**
     * The shared filter must generate a correlation ID
     * when the request does not provide one.
     *
     * The HTTP response header and JSON metadata must
     * contain the same generated identifier.
     */
    @Test
    void shouldGenerateCorrelationIdWhenMissing()
            throws Exception {

        when(service.listAccounts(any(
                BankAccountInventoryQuery.class
        ))).thenReturn(
                new BankAccountInventoryPage(
                        List.of(),
                        null,
                        25
                )
        );

        MvcResult result = mockMvc.perform(get(PATH))
                .andExpect(status().isOk())
                .andReturn();

        String generatedId = result.getResponse()
                .getHeader(
                        CorrelationIdFilter.HEADER_NAME
                );

        assertNotNull(generatedId);

        assertDoesNotThrow(
                () -> UUID.fromString(generatedId)
        );

        jsonPath("$.meta.correlationId")
                .value(generatedId)
                .match(result);
    }

    /**
     * Creates a synthetic safe application projection.
     *
     * No real customer or restricted source account
     * information is required for controller testing.
     */
    private BankAccountInventoryItem inventoryItem() {

        return new BankAccountInventoryItem(
                ACCOUNT_ID,
                PRODUCT_ID,
                "COMM_DDA",
                AccountTypeFamily.DDA,
                "Commercial Checking",
                false,
                AccountTypeStatus.ACTIVE,
                "Business Operating",
                "4521",
                BankAccountPurpose.OPERATING,
                "USD",
                BankAccountStatus.ACTIVE,
                1L
        );
    }
    /**
     * Invalid page sizes must produce the standard
     * HTTP 400 error envelope.
     *
     * The application service must not be invoked.
     */
    @Test
    void shouldReturnStandardErrorForInvalidPageSize()
            throws Exception {

        mockMvc.perform(
                        get(PATH)
                                .param("pageSize", "101")
                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isBadRequest())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("REQUEST_MALFORMED")
                )

                .andExpect(
                        jsonPath("$.error.message")
                                .value("The request is malformed.")
                )

                .andExpect(
                        jsonPath("$.error.correlationId")
                                .value(CORRELATION_ID)
                );

        verifyNoInteractions(service);
    }
    /**
     * A rejected continuation cursor must produce
     * the standard malformed-request response.
     *
     * The response must not expose the submitted token.
     */
    @Test
    void shouldReturnStandardErrorForInvalidCursor()
            throws Exception {

        when(service.listAccounts(any(
                BankAccountInventoryQuery.class
        ))).thenThrow(
                new InvalidBankAccountQueryException(
                        "Internal invalid cursor details"
                )
        );

        mockMvc.perform(
                        get(PATH)
                                .param("cursor", "invalid-cursor")
                )
                .andExpect(status().isBadRequest())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("REQUEST_MALFORMED")
                )

                .andExpect(
                        jsonPath("$.error.message")
                                .value("The request is malformed.")
                )

                .andExpect(
                        jsonPath("$.data")
                                .doesNotHaveJsonPath()
                );
    }

    /**
     * A required database failure must not become
     * a successful empty inventory response.
     *
     * Return HTTP 503 without disclosing database details.
     */
    @Test
    void shouldReturnServiceUnavailableForDatabaseFailure()
            throws Exception {

        when(service.listAccounts(any(
                BankAccountInventoryQuery.class
        ))).thenThrow(
                new DataAccessResourceFailureException(
                        "Internal database connection details"
                )
        );

        mockMvc.perform(get(PATH))

                .andExpect(status().isServiceUnavailable())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("DEPENDENCY_UNAVAILABLE")
                )

                .andExpect(
                        jsonPath("$.error.message")
                                .value(
                                        "A required service is "
                                                + "temporarily unavailable."
                                )
                )

                .andExpect(
                        jsonPath("$.data")
                                .doesNotHaveJsonPath()
                );
    }
    /**
     * Spring MVC parameter conversion failures must
     * follow the same error contract as query validation.
     *
     * Preserve correlation IDs and prevent caching of
     * sensitive banking error responses.
     */
    @Test
    void shouldReturnStandardErrorForMalformedParameter()
            throws Exception {

        mockMvc.perform(
                        get(PATH)
                                .param("accountTypeId", "invalid-uuid")
                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isBadRequest())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("REQUEST_MALFORMED")
                )

                .andExpect(
                        jsonPath("$.error.correlationId")
                                .value(CORRELATION_ID)
                )

                .andExpect(
                        header().string(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID
                        )
                )

                .andExpect(
                        header().string(
                                "Cache-Control",
                                "no-store"
                        )
                );

        verifyNoInteractions(service);
    }

}