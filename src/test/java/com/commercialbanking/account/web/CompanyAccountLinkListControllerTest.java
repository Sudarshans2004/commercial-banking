
package com.commercialbanking.account.web;

import com.commercialbanking.account.application.CompanyAccountLinkItem;
import com.commercialbanking.account.application.CompanyAccountLinkListService;
import com.commercialbanking.account.application.CompanyAccountLinkPage;
import com.commercialbanking.account.application.CompanyAccountLinkQuery;
import com.commercialbanking.account.application.InvalidCompanyAccountLinkQueryException;

import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;
import com.commercialbanking.account.domain.CompanyAccountLinkStatus;

import com.commercialbanking.bank.application.CompanyNotFoundException;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.ApiErrorResponseWriter;
import com.commercialbanking.common.web.CorrelationIdFilter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.dao.DataAccessResourceFailureException;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.*;

import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.get;

import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.*;

/**
 * Controller tests for Bank Admin company account
 * link listing.
 *
 * Verifies the actual HTTP response contract,
 * query parameter validation and safe exception mapping.
 *
 * The application service is mocked because its
 * authorization and pagination behavior are tested
 * separately.
 *
 * The actual security filter chain and PostgreSQL
 * query execution are verified in P5.8.2D.
 */
class CompanyAccountLinkListControllerTest {

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID LINK_ID =
            UUID.randomUUID();

    private static final UUID ACCOUNT_ID =
            UUID.randomUUID();

    private static final UUID ACCOUNT_TYPE_ID =
            UUID.randomUUID();

    private static final String CORRELATION_ID =
            UUID.randomUUID().toString();

    private static final String PATH =
            "/api/v1/bank/companies/"
                    + COMPANY_ID
                    + "/links";

    private static final Instant CREATED_AT =
            Instant.parse("2026-12-08T08:00:00Z");

    private CompanyAccountLinkListService service;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {

        service = mock(CompanyAccountLinkListService.class);

        CompanyAccountLinkListController controller =
                new CompanyAccountLinkListController(service);

        /*
         * Use the actual shared error writer rather
         * than mocking error response construction.
         */
        ApiErrorResponseWriter writer =
                new ApiErrorResponseWriter(
                        JsonMapper.builder().build()
                );

        CompanyAccountLinkListErrors errors =
                new CompanyAccountLinkListErrors(writer);

        /*
         * Standalone MVC tests verify the web contract.
         *
         * This does not install FoundationSecurity.
         * Security route verification is a separate task.
         */
        mockMvc = MockMvcBuilders

                .standaloneSetup(controller)

                .setControllerAdvice(errors)

                .addFilters(new CorrelationIdFilter())

                .build();
    }

    /**
     * Verify the default listing request returns
     * safe account and digital link attributes.
     */
    @Test
    void shouldReturnCompanyAccountLinks()
            throws Exception {

        CompanyAccountLinkQuery expectedQuery =
                new CompanyAccountLinkQuery(

                        COMPANY_ID,

                        null,

                        25,

                        null
                );

        when(service.list(expectedQuery))

                .thenReturn(

                        new CompanyAccountLinkPage(

                                List.of(linkedItem()),

                                null,

                                25
                        )
                );

        mockMvc.perform(

                        get(PATH)

                                .accept(MediaType.APPLICATION_JSON)

                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                )

                .andExpect(status().isOk())

                .andExpect(
                        content().contentTypeCompatibleWith(
                                MediaType.APPLICATION_JSON
                        )
                )

                .andExpect(jsonPath("$.data.length()").value(1))

                .andExpect(
                        jsonPath("$.data[0].id")
                                .value(LINK_ID.toString())
                )

                .andExpect(
                        jsonPath("$.data[0].companyId")
                                .value(COMPANY_ID.toString())
                )

                .andExpect(
                        jsonPath("$.data[0].accountId")
                                .value(ACCOUNT_ID.toString())
                )

                .andExpect(
                        jsonPath("$.data[0].accountTypeId")
                                .value(ACCOUNT_TYPE_ID.toString())
                )

                .andExpect(
                        jsonPath("$.data[0].title")
                                .value("Business Payroll")
                )

                .andExpect(
                        jsonPath("$.data[0].lastFour")
                                .value("7812")
                )

                .andExpect(
                        jsonPath("$.data[0].purpose")
                                .value("PAYROLL")
                )

                .andExpect(
                        jsonPath("$.data[0].currency")
                                .value("USD")
                )

                .andExpect(
                        jsonPath("$.data[0].accountStatus")
                                .value("ACTIVE")
                )

                .andExpect(
                        jsonPath("$.data[0].linkStatus")
                                .value("LINKED")
                )

                .andExpect(
                        jsonPath("$.data[0].version")
                                .value(1)
                )

                .andExpect(
                        jsonPath("$.data[0].endedAt")
                                .value(
                                        org.hamcrest.Matchers.nullValue()
                                )
                )

                .andExpect(
                        jsonPath("$.page.pageSize")
                                .value(25)
                )

                .andExpect(
                        jsonPath("$.page.nextCursor")
                                .value(
                                        org.hamcrest.Matchers.nullValue()
                                )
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

        verify(service).list(expectedQuery);

        verifyNoMoreInteractions(service);
    }

    /**
     * Sensitive source identifiers, ownership references
     * and internal audit fields must not be exposed.
     */
    @Test
    void shouldExcludeRestrictedAccountAndAuditFields()
            throws Exception {

        when(service.list(any(CompanyAccountLinkQuery.class)))

                .thenReturn(

                        new CompanyAccountLinkPage(

                                List.of(linkedItem()),

                                null,

                                25
                        )
                );

        mockMvc.perform(get(PATH))

                .andExpect(status().isOk())

                .andExpect(
                        jsonPath("$.data[0].sourceAccountRef")
                                .doesNotExist()
                )

                .andExpect(
                        jsonPath("$.data[0].ownerCustomerRef")
                                .doesNotExist()
                )

                .andExpect(
                        jsonPath("$.data[0].customerRef")
                                .doesNotExist()
                )

                .andExpect(
                        jsonPath("$.data[0].bankId")
                                .doesNotExist()
                )

                .andExpect(
                        jsonPath("$.data[0].createdBy")
                                .doesNotExist()
                )

                .andExpect(
                        jsonPath("$.data[0].reason")
                                .doesNotExist()
                )

                .andExpect(
                        jsonPath("$.data[0].epoch")
                                .doesNotExist()
                );
    }

    /**
     * An authorized company without account links
     * must return a successful empty array.
     */
    @Test
    void shouldReturnEmptyPage()
            throws Exception {

        when(service.list(any(CompanyAccountLinkQuery.class)))

                .thenReturn(

                        new CompanyAccountLinkPage(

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
                        jsonPath("$.data").isEmpty()
                )

                .andExpect(
                        jsonPath("$.page.pageSize")
                                .value(25)
                )

                .andExpect(
                        jsonPath("$.page.nextCursor")
                                .value(
                                        org.hamcrest.Matchers.nullValue()
                                )
                );
    }

    /**
     * Source account status and link status are
     * independent lifecycle values.
     *
     * Ending a digital link must not imply that
     * the underlying source account was closed.
     */
    @Test
    void shouldReturnHistoricalEndedLink()
            throws Exception {

        CompanyAccountLinkItem endedItem =
                new CompanyAccountLinkItem(

                        LINK_ID,

                        COMPANY_ID,

                        ACCOUNT_ID,

                        ACCOUNT_TYPE_ID,

                        "Business Payroll",

                        "7812",

                        BankAccountPurpose.PAYROLL,

                        "USD",

                        BankAccountStatus.ACTIVE,

                        CompanyAccountLinkStatus.ENDED,

                        CREATED_AT,

                        CREATED_AT.plusSeconds(60),

                        2L
                );

        CompanyAccountLinkQuery expectedQuery =
                new CompanyAccountLinkQuery(

                        COMPANY_ID,

                        CompanyAccountLinkStatus.ENDED,

                        25,

                        null
                );

        when(service.list(expectedQuery))

                .thenReturn(

                        new CompanyAccountLinkPage(

                                List.of(endedItem),

                                null,

                                25
                        )
                );

        mockMvc.perform(

                        get(PATH)

                                .param("status", "ENDED")
                )

                .andExpect(status().isOk())

                .andExpect(
                        jsonPath("$.data[0].accountStatus")
                                .value("ACTIVE")
                )

                .andExpect(
                        jsonPath("$.data[0].linkStatus")
                                .value("ENDED")
                )

                .andExpect(
                        jsonPath("$.data[0].endedAt")
                                .isNotEmpty()
                )

                .andExpect(
                        jsonPath("$.data[0].version")
                                .value(2)
                );

        verify(service).list(expectedQuery);
    }

    /**
     * Pagination parameters must be delegated
     * correctly to the application service.
     *
     * The continuation returned by the service must
     * not be regenerated by the controller.
     */
    @Test
    void shouldDelegatePaginationAndStatusFilter()
            throws Exception {

        String requestCursor = "A".repeat(66);

        String nextCursor = "B".repeat(66);

        CompanyAccountLinkQuery expectedQuery =
                new CompanyAccountLinkQuery(

                        COMPANY_ID,

                        CompanyAccountLinkStatus.LINKED,

                        10,

                        requestCursor
                );

        when(service.list(expectedQuery))

                .thenReturn(

                        new CompanyAccountLinkPage(

                                List.of(linkedItem()),

                                nextCursor,

                                10
                        )
                );

        mockMvc.perform(

                        get(PATH)

                                .param("status", "LINKED")

                                .param("pageSize", "10")

                                .param("cursor", requestCursor)
                )

                .andExpect(status().isOk())

                .andExpect(
                        jsonPath("$.page.pageSize")
                                .value(10)
                )

                .andExpect(
                        jsonPath("$.page.nextCursor")
                                .value(nextCursor)
                );

        verify(service).list(expectedQuery);
    }

    /**
     * Invalid company identifiers must be rejected
     * before application-service invocation.
     */
    @Test
    void shouldRejectMalformedCompanyId()
            throws Exception {

        assertError(

                mockMvc.perform(

                        get("/api/v1/bank/companies/invalid-uuid/links")

                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                ),

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(service);
    }

    /**
     * Account lifecycle statuses must not be accepted
     * as digital link lifecycle filters.
     */
    @ParameterizedTest
    @ValueSource(strings = {

            "ACTIVE",

            "SUSPENDED",

            "INVALID",

            "linked",

            ""

    })
    void shouldRejectInvalidLinkStatus(String invalidStatus)
            throws Exception {

        assertError(

                mockMvc.perform(

                        get(PATH)

                                .param("status", invalidStatus)

                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                ),

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(service);
    }

    /**
     * Invalid page sizes must not reach the service.
     */
    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "101", "invalid"})
    void shouldRejectInvalidPageSize(String invalidSize)
            throws Exception {

        assertError(

                mockMvc.perform(

                        get(PATH)

                                .param("pageSize", invalidSize)

                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                ),

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(service);
    }

    /**
     * Reject malformed cursor input before processing
     * continuation scope in the application service.
     */
    @ParameterizedTest
    @ValueSource(strings = {"", "invalid", "abc=="})
    void shouldRejectMalformedCursor(String cursor)
            throws Exception {

        assertError(

                mockMvc.perform(

                        get(PATH)

                                .param("cursor", cursor)

                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                ),

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(service);
    }

    /**
     * A correctly shaped cursor can still fail
     * application-level fingerprint validation.
     */
    @Test
    void shouldMapScopeMismatchedCursorToBadRequest()
            throws Exception {

        when(service.list(any(CompanyAccountLinkQuery.class)))

                .thenThrow(

                        new InvalidCompanyAccountLinkQueryException(
                                "Internal cursor validation detail"
                        )
                );

        assertError(

                mockMvc.perform(

                        get(PATH)

                                .param("cursor", "A".repeat(66))

                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                ),

                ApiErrorCode.REQUEST_MALFORMED
        );
    }

    /**
     * Local Bank Admin authority failure must produce
     * a safe HTTP 403 response.
     */
    @Test
    void shouldRejectUnauthorizedBankAdministrator()
            throws Exception {

        when(service.list(any(CompanyAccountLinkQuery.class)))

                .thenThrow(

                        new UnauthorizedBankAdminException(
                                "Internal administrator details"
                        )
                );

        assertError(

                mockMvc.perform(

                        get(PATH)

                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                ),

                ApiErrorCode.ACTION_FORBIDDEN
        );
    }

    /**
     * Foreign and nonexistent companies must not
     * reveal their existence or internal identifiers.
     */
    @Test
    void shouldReturnSafeCompanyNotFoundResponse()
            throws Exception {

        when(service.list(any(CompanyAccountLinkQuery.class)))

                .thenThrow(
                        new CompanyNotFoundException(COMPANY_ID)
                );

        assertError(

                mockMvc.perform(

                        get(PATH)

                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                ),

                ApiErrorCode.RESOURCE_NOT_FOUND
        );
    }

    /**
     * A database outage must not become a
     * misleading successful empty page.
     */
    @Test
    void shouldMapDatabaseFailureToServiceUnavailable()
            throws Exception {

        when(service.list(any(CompanyAccountLinkQuery.class)))

                .thenThrow(

                        new DataAccessResourceFailureException(
                                "Internal database connection details"
                        )
                );

        assertError(

                mockMvc.perform(

                        get(PATH)

                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                ),

                ApiErrorCode.DEPENDENCY_UNAVAILABLE
        );
    }

    /**
     * Verify standard safe error messages,
     * correlation propagation and cache prevention.
     */
    private void assertError(

            ResultActions result,

            ApiErrorCode expectedCode

    ) throws Exception {

        result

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
                        jsonPath("$.error.code")
                                .value(expectedCode.name())
                )

                .andExpect(
                        jsonPath("$.error.message")
                                .value(expectedCode.getMessage())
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
                                HttpHeaders.CACHE_CONTROL,
                                "no-store"
                        )
                )

                .andExpect(
                        jsonPath("$.data").doesNotExist()
                );
    }

    /**
     * Creates a synthetic authorized projection
     * without relying on development database fixtures.
     */
    private CompanyAccountLinkItem linkedItem() {

        return new CompanyAccountLinkItem(

                LINK_ID,

                COMPANY_ID,

                ACCOUNT_ID,

                ACCOUNT_TYPE_ID,

                "Business Payroll",

                "7812",

                BankAccountPurpose.PAYROLL,

                "USD",

                BankAccountStatus.ACTIVE,

                CompanyAccountLinkStatus.LINKED,

                CREATED_AT,

                null,

                1L
        );
    }
}
