package com.commercialbanking.account.web;

import com.commercialbanking.account.application.*;
import com.commercialbanking.account.domain.policy.AccountProductTransitionException;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.common.idempotency.IdempotencyConflictException;
import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.CorrelationIdFilter;

import com.commercialbanking.security.FoundationSecurity;
import com.commercialbanking.security.SessionStatusVerifier;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import static org.springframework.security.test.web.servlet.request
        .SecurityMockMvcRequestPostProcessors.jwt;

import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.*;

import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.*;

/**
 * Verifies HTTP-level exception handling for the
 * Account Product Catalog APIs.
 *
 * Uses real MVC request binding, validation, security
 * route authorization and exception resolution.
 *
 * Application services are mocked to isolate the
 * controller and its HTTP error contract.
 */
@WebMvcTest(AccountTypeController.class)
@Import({
        FoundationSecurity.class,
        AccountTypeErrors.class,
        CorrelationIdFilter.class
})
@TestPropertySource(properties = {
        "app.identity.bank-staff.issuer-uri=https://keycloak/realms/bank-staff",
        "app.identity.company.issuer-uri=https://keycloak/realms/company",
        "app.identity.audience=commercial-banking-api",

        // Isolate MVC and route authorization tests from live
        // identity event integration and Redis-backed sessions.
        // Session enforcement is verified in dedicated security tests.
        "app.identity.events.enabled=false"
})
class AccountTypeErrorsHttpTest {

    private static final String BASE_PATH =
            "/api/v1/bank/account-types";

    private static final String PRODUCT_PATH =
            BASE_PATH
                    + "/50000000-0000-0000-0000-000000000001";

    private static final String CORRELATION_ID =
            "c05a6a63-8b4f-4ce4-a1d6-39b94a9b0101";

    private static final String BANK_ISSUER =
            "https://keycloak/realms/bank-staff";

    private static final String COMPANY_ISSUER =
            "https://keycloak/realms/company";

    private static final String VALID_CREATE_BODY = """
            {
                "productCode": "COMM_DDA",
                "family": "DDA",
                "displayName": "Commercial Checking",
                "interestBearing": false,
                "reason": "Introduce checking product"
            }
            """;

    private static final String VALID_UPDATE_BODY = """
            {
                "displayName": "Business Checking",
                "reason": "Rename account product"
            }
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AccountTypeApplicationService applicationService;

    @MockitoBean
    private AccountTypeCreationService creationService;

    @MockitoBean
    private AccountTypeMaintenanceService maintenanceService;

    // Required by the real security configuration.
    // Synthetic JWTs isolate route authorization from
    // external identity-provider communication.
    @MockitoBean
    private SessionStatusVerifier sessionStatusVerifier;

    /**
     * Invalid cursor values detected by the listing service
     * must be converted into a standard HTTP 400 response.
     */
    @Test
    void invalidCursorReturns400() throws Exception {

        when(applicationService.listAccountTypes(
                isNull(),
                isNull(),
                eq("invalid-cursor")
        )).thenThrow(InvalidAccountTypeQueryException.class);

        assertError(

                mockMvc.perform(
                        get(BASE_PATH)
                                .with(bankStaff())
                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                                .param("cursor", "invalid-cursor")
                ),

                ApiErrorCode.REQUEST_MALFORMED
        );
    }

    /**
     * Invalid product identifiers must be rejected
     * during MVC path-variable conversion.
     */
    @Test
    void invalidProductIdReturns400() throws Exception {

        assertError(

                mockMvc.perform(
                        patch(BASE_PATH + "/invalid-uuid")
                                .with(bankStaff())
                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                                .header(HttpHeaders.IF_MATCH, "\"1\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(VALID_UPDATE_BODY)
                ),

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(maintenanceService);
    }

    @Test
    void invalidQueryStatusReturns400() throws Exception {

        assertError(

                mockMvc.perform(
                        get(BASE_PATH)
                                .with(bankStaff())
                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                                .param("status", "UNKNOWN")
                ),

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(applicationService);
    }

    /**
     * Product creation must not proceed without
     * a valid command idempotency key.
     */
    @Test
    void missingIdempotencyKeyReturns400() throws Exception {

        assertError(
                mockMvc.perform(
                        createRequest(VALID_CREATE_BODY)
                ),
                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(creationService);
    }

    @Test
    void duplicateIdempotencyHeadersReturn400()
            throws Exception {

        assertError(

                mockMvc.perform(
                        createRequest(VALID_CREATE_BODY)
                                .header(
                                        "Idempotency-Key",
                                        "key-one",
                                        "key-two"
                                )
                ),

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(creationService);
    }

    @Test
    void invalidIdempotencyKeyReturns400() throws Exception {

        assertError(

                mockMvc.perform(
                        createRequest(VALID_CREATE_BODY)
                                .header(
                                        "Idempotency-Key",
                                        "invalid key with spaces"
                                )
                ),

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(creationService);
    }

    /**
     * Invalid JSON syntax must be rejected before
     * any application service is invoked.
     */
    @Test
    void malformedJsonReturns400() throws Exception {

        assertError(

                mockMvc.perform(
                        createRequest("{")
                                .header(
                                        "Idempotency-Key",
                                        "create-001"
                                )
                ),

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(creationService);
    }

    /**
     * Verify real Jackson enum deserialization.
     *
     * A syntactically valid but unsupported product family
     * must produce the A02 semantic validation response.
     */
    @Test
    void unsupportedProductFamilyReturns422()
            throws Exception {

        String body = VALID_CREATE_BODY.replace(
                "\"DDA\"",
                "\"UNSUPPORTED\""
        );

        assertError(

                mockMvc.perform(
                        createRequest(body)
                                .header(
                                        "Idempotency-Key",
                                        "create-002"
                                )
                ),

                ApiErrorCode.VALIDATION_FAILED

        ).andExpect(
                jsonPath("$.error.fieldErrors[0].field")
                        .value("family")
        ).andExpect(
                jsonPath("$.error.fieldErrors[0].code")
                        .value("VALIDATION_FAILED")
        );

        verifyNoInteractions(creationService);
    }

    /**
     * Verify real Jakarta Bean Validation and confirm
     * that rejected input is not exposed in the response.
     */
    @Test
    void blankDisplayNameReturns422() throws Exception {

        String body = VALID_CREATE_BODY.replace(
                "\"Commercial Checking\"",
                "\"\""
        );

        assertError(

                mockMvc.perform(
                        createRequest(body)
                                .header(
                                        "Idempotency-Key",
                                        "create-003"
                                )
                ),

                ApiErrorCode.VALIDATION_FAILED

        ).andExpect(
                jsonPath("$.error.fieldErrors[0].field")
                        .value("displayName")
        ).andExpect(
                jsonPath("$.error.fieldErrors[0].rejectedValue")
                        .doesNotExist()
        );

        verifyNoInteractions(creationService);
    }

    /**
     * Optimistic concurrency requires an exact
     * resource version on every product update.
     */
    @Test
    void missingIfMatchReturns428() throws Exception {

        assertError(
                mockMvc.perform(
                        updateRequest()
                ),
                ApiErrorCode.PRECONDITION_REQUIRED
        );

        verifyNoInteractions(maintenanceService);
    }

    @Test
    void weakIfMatchReturns400() throws Exception {

        assertError(

                mockMvc.perform(
                        updateRequest()
                                .header(
                                        HttpHeaders.IF_MATCH,
                                        "W/\"1\""
                                )
                ),

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(maintenanceService);
    }

    @Test
    void multipleIfMatchHeadersReturn400() throws Exception {

        assertError(

                mockMvc.perform(
                        updateRequest()
                                .header(
                                        HttpHeaders.IF_MATCH,
                                        "\"1\"",
                                        "\"2\""
                                )
                ),

                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(maintenanceService);
    }

    /**
     * Creation failures must be dispatched automatically
     * to the correct exception-handler method.
     */
    static Stream<Arguments> creationErrors() {

        return Stream.of(

                Arguments.of(
                        UnauthorizedBankAdminException.class,
                        ApiErrorCode.ACTION_FORBIDDEN
                ),

                Arguments.of(
                        DuplicateAccountTypeException.class,
                        ApiErrorCode.STATE_CONFLICT
                ),

                Arguments.of(
                        IdempotencyConflictException.class,
                        ApiErrorCode.STATE_CONFLICT
                ),

                Arguments.of(
                        InvalidAccountTypeCommandException.class,
                        ApiErrorCode.VALIDATION_FAILED
                )
        );
    }

    @ParameterizedTest
    @MethodSource("creationErrors")
    void mapsCreationExceptions(
            Class<? extends RuntimeException> exceptionType,
            ApiErrorCode expectedCode
    ) throws Exception {

        when(creationService.createAccountType(
                any(),
                eq("create-business-error"),
                any()
        )).thenThrow(exceptionType);

        assertError(

                mockMvc.perform(
                        createRequest(VALID_CREATE_BODY)
                                .header(
                                        "Idempotency-Key",
                                        "create-business-error"
                                )
                ),

                expectedCode
        );

        verify(creationService).createAccountType(
                any(),
                eq("create-business-error"),
                eq(java.util.UUID.fromString(CORRELATION_ID))
        );
    }

    /**
     * Verify resource concealment, invalid lifecycle
     * transitions and optimistic concurrency failures.
     */
    static Stream<Arguments> maintenanceErrors() {

        return Stream.of(

                Arguments.of(
                        AccountTypeNotFoundException.class,
                        ApiErrorCode.RESOURCE_NOT_FOUND
                ),

                Arguments.of(
                        AccountProductTransitionException.class,
                        ApiErrorCode.STATE_CONFLICT
                ),

                Arguments.of(
                        OptimisticLockException.class,
                        ApiErrorCode.PRECONDITION_FAILED
                ),

                Arguments.of(
                        OptimisticLockingFailureException.class,
                        ApiErrorCode.PRECONDITION_FAILED
                )
        );
    }

    @ParameterizedTest
    @MethodSource("maintenanceErrors")
    void mapsMaintenanceExceptions(
            Class<? extends RuntimeException> exceptionType,
            ApiErrorCode expectedCode
    ) throws Exception {

        when(maintenanceService.maintainAccountType(
                any(),
                any(),
                eq(1L),
                any()
        )).thenThrow(exceptionType);

        assertError(

                mockMvc.perform(
                        updateRequest()
                                .header(
                                        HttpHeaders.IF_MATCH,
                                        "\"1\""
                                )
                ),

                expectedCode
        );

        verify(maintenanceService).maintainAccountType(
                eq(java.util.UUID.fromString(
                        "50000000-0000-0000-0000-000000000001"
                )),
                any(),
                eq(1L),
                eq(java.util.UUID.fromString(CORRELATION_ID))
        );
    }

    /**
     * Security errors must continue using Developer 2's
     * shared authentication entry point.
     */
    @Test
    void unauthenticatedRequestReturns401() throws Exception {

        assertError(

                mockMvc.perform(
                        get(BASE_PATH)
                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                ),

                ApiErrorCode.AUTHENTICATION_REQUIRED
        );

        verifyNoInteractions(
                applicationService,
                creationService,
                maintenanceService
        );
    }

    /**
     * A valid company-realm identity must not gain
     * access to Bank Administration operations.
     */
    @Test
    void companyRealmReturns403() throws Exception {

        assertError(

                mockMvc.perform(
                        get(BASE_PATH)
                                .with(jwt().jwt(token -> token
                                        .issuer(COMPANY_ISSUER)
                                        .subject("test-company-user")
                                ))
                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        CORRELATION_ID
                                )
                ),

                ApiErrorCode.ACTION_FORBIDDEN
        );

        verifyNoInteractions(
                applicationService,
                creationService,
                maintenanceService
        );
    }

    /**
     * Builds a synthetic authenticated bank-staff principal.
     * No real credentials or access tokens are required.
     */
    private RequestPostProcessor bankStaff() {

        return jwt().jwt(token -> token
                .issuer(BANK_ISSUER)
                .subject("test-bank-admin")
        );
    }

    private MockHttpServletRequestBuilder createRequest(
            String body
    ) {

        return post(BASE_PATH)

                .with(bankStaff())

                .header(
                        CorrelationIdFilter.HEADER_NAME,
                        CORRELATION_ID
                )

                .contentType(MediaType.APPLICATION_JSON)

                .content(body);
    }

    private MockHttpServletRequestBuilder updateRequest() {

        return patch(PRODUCT_PATH)

                .with(bankStaff())

                .header(
                        CorrelationIdFilter.HEADER_NAME,
                        CORRELATION_ID
                )

                .contentType(MediaType.APPLICATION_JSON)

                .content(VALID_UPDATE_BODY);
    }

    /**
     * Every error must follow the shared API contract.
     *
     * Verify both header and body correlation IDs and
     * prevent sensitive error responses from being cached.
     */
    private ResultActions assertError(
            ResultActions result,
            ApiErrorCode expectedCode
    ) throws Exception {

        return result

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
                        jsonPath("$.trace").doesNotExist()
                );
    }
}