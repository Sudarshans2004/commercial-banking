package com.commercialbanking.bankingservice.web;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.application.CompanyServiceListingService;
import com.commercialbanking.bankingservice.application.CompanyServiceListingUnavailableException;
import com.commercialbanking.bankingservice.application.CompanyServicePage;
import com.commercialbanking.bankingservice.application.CompanyServiceQueryException;

import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;
import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;
import com.commercialbanking.bankingservice.domain.policy.CompanyServicePolicyException;

import com.commercialbanking.bankingservice.web.dto.CompanyServiceResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.dao.DataAccessResourceFailureException;

import org.springframework.http.HttpHeaders;

import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.AuthenticationServiceException;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.*;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Verifies MVC request conversion, response mapping
 * and controller-specific exception handling.
 *
 * Actual JWT and security-filter-chain behavior
 * will be verified separately in P6.7.4C.
 */
class CompanyServiceControllerTest {

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID PROVISIONING_ID =
            UUID.randomUUID();

    private static final String CORRELATION_ID =
            UUID.randomUUID().toString();

    private static final String URL =
            "/api/v1/bank/companies/"
                    + COMPANY_ID
                    + "/services";

    private static final Instant CREATED =
            Instant.parse("2026-12-11T07:00:00Z");

    private CompanyServiceListingService listingService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {

        listingService =
                mock(CompanyServiceListingService.class);

        /*
         * Standalone MVC tests isolate the controller
         * and its exception-handling contract.
         */
        mockMvc = MockMvcBuilders
                .standaloneSetup(
                        new CompanyServiceController(
                                listingService
                        )
                )
                .setControllerAdvice(
                        new CompanyServiceErrors()
                )
                .build();
    }

    private CompanyServiceResponse response() {

        return new CompanyServiceResponse(
                PROVISIONING_ID,
                COMPANY_ID,
                SERVICE_ID,
                BankServiceCode.STATEMENTS,
                "Account Statements",
                BankServiceScope.ACCOUNT,
                CompanyServiceStatus.ENABLED,
                BankServiceStatus.ACTIVE,
                CREATED,
                CREATED,
                1L,
                1L
        );
    }

    /**
     * Test 1:
     * Verify the default listing response.
     */
    @Test
    void shouldReturnCompanyServiceListing() throws Exception {

        CompanyServicePage page =
                new CompanyServicePage(
                        List.of(response()),
                        null,
                        25
                );

        when(listingService.listServices(
                COMPANY_ID,
                null,
                null,
                null
        )).thenReturn(page);

        mockMvc.perform(
                        get(URL)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isOk())
                .andExpect(header().string(
                        HttpHeaders.CACHE_CONTROL,
                        "no-store"
                ))
                .andExpect(header().string(
                        CorrelationIdFilter.HEADER_NAME,
                        CORRELATION_ID
                ))
                .andExpect(jsonPath("$.data.length()")
                        .value(1))
                .andExpect(jsonPath("$.data[0].id")
                        .value(PROVISIONING_ID.toString()))
                .andExpect(jsonPath("$.data[0].companyId")
                        .value(COMPANY_ID.toString()))
                .andExpect(jsonPath("$.data[0].serviceId")
                        .value(SERVICE_ID.toString()))
                .andExpect(jsonPath("$.data[0].serviceCode")
                        .value("STATEMENTS"))
                .andExpect(jsonPath("$.data[0].status")
                        .value("ENABLED"))
                .andExpect(jsonPath("$.data[0].bankServiceStatus")
                        .value("ACTIVE"))
                .andExpect(jsonPath("$.data[0].version")
                        .value(1))
                .andExpect(jsonPath("$.data[0].epoch")
                        .value(1))
                .andExpect(jsonPath("$.meta.correlationId")
                        .value(CORRELATION_ID))
                .andExpect(jsonPath("$.data[0].createdBy")
                        .doesNotExist())
                .andExpect(jsonPath("$.data[0].reason")
                        .doesNotExist());

        verify(listingService).listServices(
                COMPANY_ID,
                null,
                null,
                null
        );
    }

    /**
     * Test 2:
     * Verify status, page size and cursor forwarding.
     */
    @Test
    void shouldForwardPaginationParameters() throws Exception {

        String cursor = "test-continuation-cursor";

        CompanyServicePage page =
                new CompanyServicePage(
                        List.of(response()),
                        "next-page-cursor",
                        10
                );

        when(listingService.listServices(
                COMPANY_ID,
                CompanyServiceStatus.ENABLED,
                10,
                cursor
        )).thenReturn(page);

        mockMvc.perform(
                        get(URL)
                                .param("status", "ENABLED")
                                .param("pageSize", "10")
                                .param("cursor", cursor)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.pageSize")
                        .value(10))
                .andExpect(jsonPath("$.page.nextCursor")
                        .value("next-page-cursor"));

        verify(listingService).listServices(
                COMPANY_ID,
                CompanyServiceStatus.ENABLED,
                10,
                cursor
        );
    }

    /**
     * Test 3:
     * An existing company with no provisioning
     * records receives a successful empty list.
     */
    @Test
    void shouldReturnEmptyListing() throws Exception {

        CompanyServicePage page =
                new CompanyServicePage(
                        List.of(),
                        null,
                        25
                );

        when(listingService.listServices(
                COMPANY_ID,
                null,
                null,
                null
        )).thenReturn(page);

        mockMvc.perform(
                        get(URL)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data.length()")
                        .value(0));
    }

    /**
     * Test 4:
     * Invalid UUID must be rejected before
     * reaching the application service.
     */
    @Test
    void shouldRejectInvalidCompanyId() throws Exception {

        mockMvc.perform(
                        get(
                                "/api/v1/bank/companies/"
                                        + "invalid-uuid/services"
                        )
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));

        verifyNoInteractions(listingService);
    }

    /**
     * Tests 5-7:
     * Only approved provisioning statuses are accepted.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "ACTIVE",
            "RETIRED",
            "UNKNOWN"
    })
    void shouldRejectInvalidStatus(
            String invalidStatus
    ) throws Exception {

        mockMvc.perform(
                        get(URL)
                                .param("status", invalidStatus)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));

        verifyNoInteractions(listingService);
    }

    /**
     * Test 8:
     * Non-numeric page size must fail MVC conversion.
     */
    @Test
    void shouldRejectNonNumericPageSize() throws Exception {

        mockMvc.perform(
                        get(URL)
                                .param("pageSize", "abc")
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));

        verifyNoInteractions(listingService);
    }

    /**
     * Tests 9-11:
     * Verify application-level page size validation
     * is translated into the shared error contract.
     */
    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 101})
    void shouldRejectInvalidPageSize(
            int pageSize
    ) throws Exception {

        when(listingService.listServices(
                COMPANY_ID,
                null,
                pageSize,
                null
        )).thenThrow(
                new CompanyServiceQueryException(
                        "Invalid page size"
                )
        );

        mockMvc.perform(
                        get(URL)
                                .param(
                                        "pageSize",
                                        String.valueOf(pageSize)
                                )
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));
    }

    /**
     * Test 12:
     * Reject malformed or incorrectly scoped cursors.
     */
    @Test
    void shouldRejectInvalidCursor() throws Exception {

        when(listingService.listServices(
                COMPANY_ID,
                null,
                null,
                "invalid-cursor"
        )).thenThrow(
                new CompanyServiceQueryException(
                        "Invalid company service cursor"
                )
        );

        mockMvc.perform(
                        get(URL)
                                .param(
                                        "cursor",
                                        "invalid-cursor"
                                )
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));
    }

    /**
     * Test 13:
     * Missing and foreign-bank companies use
     * the same resource-not-found contract.
     */
    @Test
    void shouldReturnNotFoundForUnavailableCompany()
            throws Exception {

        when(listingService.listServices(
                COMPANY_ID,
                null,
                null,
                null
        )).thenThrow(
                new CompanyServicePolicyException(
                        CompanyServicePolicyException
                                .Reason.RESOURCE_NOT_FOUND
                )
        );

        mockMvc.perform(
                        get(URL)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code")
                        .value("RESOURCE_NOT_FOUND"));
    }

    /**
     * Test 14:
     * Authentication does not automatically grant
     * local Bank Admin authority.
     */
    @Test
    void shouldRejectUnauthorizedAdministrator()
            throws Exception {

        when(listingService.listServices(
                COMPANY_ID,
                null,
                null,
                null
        )).thenThrow(
                new UnauthorizedBankAdminException(
                        "Bank Admin access required"
                )
        );

        mockMvc.perform(
                        get(URL)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"));
    }

    /**
     * Test 15:
     * Verify application-layer authentication
     * exception handling.
     */
    @Test
    void shouldReturnAuthenticationRequired()
            throws Exception {

        when(listingService.listServices(
                COMPANY_ID,
                null,
                null,
                null
        )).thenThrow(
                new AuthenticationCredentialsNotFoundException(
                        "Authentication required"
                )
        );

        mockMvc.perform(
                        get(URL)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"));
    }

    /**
     * Test 16:
     * Internal configuration errors must not leak
     * diagnostic information to API clients.
     */
    @Test
    void shouldReturnSafeConfigurationFailure()
            throws Exception {

        when(listingService.listServices(
                COMPANY_ID,
                null,
                null,
                null
        )).thenThrow(
                new CompanyServiceListingUnavailableException(
                        "Internal diagnostic details"
                )
        );

        mockMvc.perform(
                        get(URL)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code")
                        .value("DEPENDENCY_UNAVAILABLE"))
                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID))
                .andExpect(header().string(
                        HttpHeaders.CACHE_CONTROL,
                        "no-store"
                ))
                .andExpect(content().string(
                        org.hamcrest.Matchers.not(
                                org.hamcrest.Matchers.containsString(
                                        "Internal diagnostic details"
                                )
                        )
                ));
    }

    /**
     * Test 17:
     * Database connectivity failures must return
     * a safe dependency-unavailable response.
     */
    @Test
    void shouldHandleDatabaseUnavailable()
            throws Exception {

        when(listingService.listServices(
                COMPANY_ID,
                null,
                null,
                null
        )).thenThrow(
                new DataAccessResourceFailureException(
                        "Database unavailable"
                )
        );

        mockMvc.perform(
                        get(URL)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code")
                        .value("DEPENDENCY_UNAVAILABLE"));
    }

    /**
     * Test 18:
     * Authentication infrastructure failure is
     * different from invalid user credentials.
     */
    @Test
    void shouldHandleAuthenticationServiceUnavailable()
            throws Exception {

        when(listingService.listServices(
                COMPANY_ID,
                null,
                null,
                null
        )).thenThrow(
                new AuthenticationServiceException(
                        "Authentication service unavailable"
                )
        );

        mockMvc.perform(
                        get(URL)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID
                                )
                )
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code")
                        .value("DEPENDENCY_UNAVAILABLE"));
    }
}