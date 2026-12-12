package com.commercialbanking.bankingservice.web;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.application.ProductServiceCompatibilityCommand;
import com.commercialbanking.bankingservice.application.ProductServiceCompatibilityResult;
import com.commercialbanking.bankingservice.application.ProductServiceCompatibilityService;

import com.commercialbanking.bankingservice.domain.policy.ProductServiceMutationPolicy.Decision;
import com.commercialbanking.bankingservice.domain.policy.ProductServicePolicyException;
import com.commercialbanking.bankingservice.domain.policy.ProductServicePrecondition;
import com.commercialbanking.bankingservice.domain.policy.ProductServicePreconditionFailedException;

import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.CorrelationIdFilter;

import com.commercialbanking.security.FoundationSecurity;
import com.commercialbanking.security.SessionStatusVerifier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;

import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.UUID;
import java.util.stream.Stream;

import static org.mockito.Mockito.*;

import static org.springframework.security.test.web.servlet.request
        .SecurityMockMvcRequestPostProcessors.jwt;

import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.*;

import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.*;

/**
 * HTTP and security regression tests for A05
 * product-service compatibility management.
 *
 * Uses production MVC exception handling and
 * the real FoundationSecurity authorization rules.
 *
 * Application services and external session
 * verification are mocked.
 */
@WebMvcTest(ProductServiceCompatibilityController.class)
@Import({
        FoundationSecurity.class,
        ProductServiceCompatibilityErrors.class,
        CorrelationIdFilter.class
})
@TestPropertySource(properties = {
        "app.identity.bank-staff.issuer-uri=https://keycloak/realms/bank-staff",
        "app.identity.company.issuer-uri=https://keycloak/realms/company",
        "app.identity.audience=commercial-banking-api"
})
class ProductServiceCompatibilitySecurityTest {

    private static final UUID PRODUCT_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID COMPATIBILITY_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final String BANK_ISSUER =
            "https://keycloak/realms/bank-staff";

    private static final String COMPANY_ISSUER =
            "https://keycloak/realms/company";

    private static final String PATH =
            "/api/v1/bank/account-types/"
                    + PRODUCT_ID
                    + "/services/"
                    + SERVICE_ID;

    private static final String REASON =
            "Approved compatibility decision";

    private static final String BODY = """
            {
                "supported": true,
                "reason": "Approved compatibility decision"
            }
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ProductServiceCompatibilityService service;

    @MockitoBean
    private SessionStatusVerifier sessionStatusVerifier;

    /**
     * Synthetic JWT authentication exercises realm-level
     * authorization without contacting Keycloak.
     */
    private RequestPostProcessor identity(String issuer) {

        return jwt().jwt(token -> token
                .claim("iss", issuer)
                .subject("compatibility-test-admin"));
    }

    private MockHttpServletRequestBuilder bankPut(
            String body
    ) {

        return put(PATH)
                .with(identity(BANK_ISSUER))
                .header(
                        CorrelationIdFilter.HEADER_NAME,
                        CORRELATION_ID.toString()
                )
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    /**
     * Verify the standardized HTTP error envelope.
     * Raw internal exception messages must not leak.
     */
    private void assertError(
            ResultActions result,
            ApiErrorCode expected
    ) throws Exception {

        result.andExpect(
                        status().is(
                                expected.getStatus().value()
                        )
                )
                .andExpect(
                        jsonPath("$.error.code")
                                .value(expected.name())
                )
                .andExpect(
                        jsonPath("$.error.message")
                                .value(expected.getMessage())
                )
                .andExpect(
                        jsonPath("$.error.correlationId")
                                .isNotEmpty()
                );
    }

    // ==================================================
    // Successful compatibility requests
    // ==================================================

    /**
     * Initial compatibility creation returns HTTP 201,
     * the persisted version and the canonical resource URL.
     */
    @Test
    void shouldCreateCompatibility() throws Exception {

        var command =
                new ProductServiceCompatibilityCommand(
                        true,
                        REASON
                );

        var precondition =
                ProductServicePrecondition.forCreation();

        when(service.changeCompatibility(
                PRODUCT_ID,
                SERVICE_ID,
                command,
                precondition,
                CORRELATION_ID
        )).thenReturn(
                new ProductServiceCompatibilityResult(
                        COMPATIBILITY_ID,
                        PRODUCT_ID,
                        SERVICE_ID,
                        true,
                        1L,
                        Decision.CREATE
                )
        );

        mockMvc.perform(
                        bankPut(BODY)
                                .header(
                                        HttpHeaders.IF_NONE_MATCH,
                                        "*"
                                )
                )
                .andExpect(status().isCreated())
                .andExpect(header().string(
                        HttpHeaders.LOCATION,
                        PATH
                ))
                .andExpect(header().string(
                        HttpHeaders.ETAG,
                        "\"1\""
                ))
                .andExpect(header().string(
                        HttpHeaders.CACHE_CONTROL,
                        "no-store"
                ))
                .andExpect(header().string(
                        CorrelationIdFilter.HEADER_NAME,
                        CORRELATION_ID.toString()
                ))
                .andExpect(jsonPath("$.data.id")
                        .value(COMPATIBILITY_ID.toString()))
                .andExpect(jsonPath("$.data.supported")
                        .value(true))
                .andExpect(jsonPath("$.data.version")
                        .value(1))
                .andExpect(jsonPath("$.data.decision")
                        .doesNotExist())
                .andExpect(jsonPath("$.meta.correlationId")
                        .value(CORRELATION_ID.toString()));

        verify(service).changeCompatibility(
                PRODUCT_ID,
                SERVICE_ID,
                command,
                precondition,
                CORRELATION_ID
        );
    }

    /**
     * Existing changed and unchanged compatibility
     * requests both return HTTP 200.
     */
    @ParameterizedTest
    @EnumSource(
            value = Decision.class,
            names = {"UPDATE", "UNCHANGED"}
    )
    void shouldReturnExistingCompatibility(
            Decision decision
    ) throws Exception {

        long version =
                decision == Decision.UPDATE ? 2L : 1L;

        String body = """
                {
                    "supported": false,
                    "reason": "Approved compatibility decision"
                }
                """;

        when(service.changeCompatibility(
                PRODUCT_ID,
                SERVICE_ID,
                new ProductServiceCompatibilityCommand(
                        false,
                        REASON
                ),
                ProductServicePrecondition.forUpdate(1L),
                CORRELATION_ID
        )).thenReturn(
                new ProductServiceCompatibilityResult(
                        COMPATIBILITY_ID,
                        PRODUCT_ID,
                        SERVICE_ID,
                        false,
                        version,
                        decision
                )
        );

        mockMvc.perform(
                        bankPut(body)
                                .header(
                                        HttpHeaders.IF_MATCH,
                                        "\"1\""
                                )
                )
                .andExpect(status().isOk())
                .andExpect(header().string(
                        HttpHeaders.ETAG,
                        "\"" + version + "\""
                ))
                .andExpect(header().doesNotExist(
                        HttpHeaders.LOCATION
                ))
                .andExpect(jsonPath("$.data.supported")
                        .value(false))
                .andExpect(jsonPath("$.data.version")
                        .value((int) version));
    }

    // ==================================================
    // Authentication and realm authorization
    // ==================================================

    @Test
    void shouldRejectAnonymousRequest() throws Exception {

        assertError(
                mockMvc.perform(
                        put(PATH)
                                .header(
                                        HttpHeaders.IF_NONE_MATCH,
                                        "*"
                                )
                                .contentType(
                                        MediaType.APPLICATION_JSON
                                )
                                .content(BODY)
                ),
                ApiErrorCode.AUTHENTICATION_REQUIRED
        );

        verifyNoInteractions(service);
    }

    /**
     * Company users cannot configure bank-owned
     * compatibility even with a valid JWT identity.
     */
    @Test
    void shouldRejectCompanyRealm() throws Exception {

        assertError(
                mockMvc.perform(
                        put(PATH)
                                .with(identity(COMPANY_ISSUER))
                                .header(
                                        HttpHeaders.IF_NONE_MATCH,
                                        "*"
                                )
                                .contentType(
                                        MediaType.APPLICATION_JSON
                                )
                                .content(BODY)
                ),
                ApiErrorCode.ACTION_FORBIDDEN
        );

        verifyNoInteractions(service);
    }

    // ==================================================
    // Request validation
    // ==================================================

    /**
     * Valid JSON with invalid business values must
     * return 422 without invoking the application.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            """
            {"reason":"Approved compatibility decision"}
            """,
            """
            {"supported":"false","reason":"Approved decision"}
            """,
            """
            {"supported":0,"reason":"Approved decision"}
            """,
            """
            {"supported":null,"reason":"Approved decision"}
            """,
            """
            {"supported":true}
            """,
            """
            {"supported":true,"reason":"abc"}
            """,
            """
            {"supported":true,"reason":123456}
            """
    })
    void shouldRejectInvalidRequestValues(
            String body
    ) throws Exception {

        assertError(
                mockMvc.perform(
                        bankPut(body)
                                .header(
                                        HttpHeaders.IF_MATCH,
                                        "\"1\""
                                )
                ),
                ApiErrorCode.VALIDATION_FAILED
        );

        verifyNoInteractions(service);
    }

    /**
     * Malformed JSON, duplicate attributes and protected
     * fields must fail during HTTP deserialization.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            """
            {"supported":true,
            """,
            """
            {"supported":true,"supported":false,
             "reason":"Approved decision"}
            """,
            """
            {"supported":true,"reason":"First reason",
             "reason":"Second reason"}
            """,
            """
            {"supported":null,"supported":true,
             "reason":"Approved decision"}
            """,
            """
            {"supported":true,"reason":"Approved decision",
             "bankId":"foreign-bank"}
            """,
            """
            [{"supported":true,"reason":"Approved decision"}]
            """
    })
    void shouldRejectMalformedRequestBodies(
            String body
    ) throws Exception {

        assertError(
                mockMvc.perform(
                        bankPut(body)
                                .header(
                                        HttpHeaders.IF_MATCH,
                                        "\"1\""
                                )
                ),
                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(service);
    }

    // ==================================================
    // Conditional HTTP headers
    // ==================================================

    @Test
    void shouldRequireConditionalHeader() throws Exception {

        assertError(
                mockMvc.perform(bankPut(BODY)),
                ApiErrorCode.PRECONDITION_REQUIRED
        );

        verifyNoInteractions(service);
    }

    @Test
    void shouldRejectConflictingConditionalHeaders()
            throws Exception {

        assertError(
                mockMvc.perform(
                        bankPut(BODY)
                                .header(
                                        HttpHeaders.IF_MATCH,
                                        "\"1\""
                                )
                                .header(
                                        HttpHeaders.IF_NONE_MATCH,
                                        "*"
                                )
                ),
                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(service);
    }

    @Test
    void shouldRejectDuplicateConditionalHeaders()
            throws Exception {

        assertError(
                mockMvc.perform(
                        bankPut(BODY)
                                .header(
                                        HttpHeaders.IF_MATCH,
                                        "\"1\"",
                                        "\"1\""
                                )
                ),
                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"1\"",
            "W/\"1\"",
            "*, *"
    })
    void shouldRejectInvalidCreateOnlyHeader(
            String value
    ) throws Exception {

        assertError(
                mockMvc.perform(
                        bankPut(BODY)
                                .header(
                                        HttpHeaders.IF_NONE_MATCH,
                                        value
                                )
                ),
                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "*",
            "1",
            "W/\"1\"",
            "\"1\", \"2\""
    })
    void shouldRejectInvalidVersionHeader(
            String value
    ) throws Exception {

        assertError(
                mockMvc.perform(
                        bankPut(BODY)
                                .header(
                                        HttpHeaders.IF_MATCH,
                                        value
                                )
                ),
                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(service);
    }

    /**
     * Invalid UUIDs must be rejected during path
     * binding rather than reaching persistence.
     */
    @Test
    void shouldRejectMalformedProductId() throws Exception {

        String invalidPath =
                "/api/v1/bank/account-types/invalid-uuid/services/"
                        + SERVICE_ID;

        assertError(
                mockMvc.perform(
                        put(invalidPath)
                                .with(identity(BANK_ISSUER))
                                .header(
                                        HttpHeaders.IF_NONE_MATCH,
                                        "*"
                                )
                                .contentType(
                                        MediaType.APPLICATION_JSON
                                )
                                .content(BODY)
                ),
                ApiErrorCode.REQUEST_MALFORMED
        );

        verifyNoInteractions(service);
    }

    // ==================================================
    // Actual MVC exception resolution
    // ==================================================

    private static Stream<Arguments> applicationFailures() {

        return Stream.of(

                Arguments.of(
                        new UnauthorizedBankAdminException(
                                "Internal authorization detail"
                        ),
                        ApiErrorCode.ACTION_FORBIDDEN
                ),

                Arguments.of(
                        new ProductServicePolicyException(
                                ProductServicePolicyException
                                        .Reason.RESOURCE_NOT_FOUND
                        ),
                        ApiErrorCode.RESOURCE_NOT_FOUND
                ),

                Arguments.of(
                        new ProductServicePolicyException(
                                ProductServicePolicyException
                                        .Reason.INACTIVE_PARENT
                        ),
                        ApiErrorCode.STATE_CONFLICT
                ),

                Arguments.of(
                        new ProductServicePolicyException(
                                ProductServicePolicyException
                                        .Reason.UNSUPPORTED_SCOPE
                        ),
                        ApiErrorCode.VALIDATION_FAILED
                ),

                Arguments.of(
                        new ProductServicePreconditionFailedException(),
                        ApiErrorCode.PRECONDITION_FAILED
                ),

                Arguments.of(
                        new OptimisticLockingFailureException(
                                "Internal persistence detail"
                        ),
                        ApiErrorCode.PRECONDITION_FAILED
                ),

                Arguments.of(
                        new DataAccessResourceFailureException(
                                "Internal database detail"
                        ),
                        ApiErrorCode.DEPENDENCY_UNAVAILABLE
                ),

                Arguments.of(
                        new AuthenticationServiceException(
                                "Internal authentication dependency detail"
                        ),
                        ApiErrorCode.DEPENDENCY_UNAVAILABLE
                ),

                Arguments.of(
                        new BadCredentialsException(
                                "Internal authentication detail"
                        ),
                        ApiErrorCode.AUTHENTICATION_REQUIRED
                )
        );
    }

    /**
     * Verify Spring selects the correct exception handler,
     * including the more specific authentication-service
     * failure mapping to 503 rather than 401.
     */
    @ParameterizedTest
    @MethodSource("applicationFailures")
    void shouldMapApplicationFailure(
            RuntimeException failure,
            ApiErrorCode expected
    ) throws Exception {

        when(service.changeCompatibility(
                eq(PRODUCT_ID),
                eq(SERVICE_ID),
                any(ProductServiceCompatibilityCommand.class),
                any(ProductServicePrecondition.class),
                eq(CORRELATION_ID)
        )).thenThrow(failure);

        ResultActions result = mockMvc.perform(
                bankPut(BODY)
                        .header(
                                HttpHeaders.IF_MATCH,
                                "\"1\""
                        )
        );

        assertError(result, expected);

        result.andExpect(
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
                        jsonPath("$.error.correlationId")
                                .value(CORRELATION_ID.toString())
                );
    }

    // ==================================================
    // Default-deny security boundary
    // ==================================================

    /**
     * Authorizing PUT must not authorize other HTTP
     * methods against the same compatibility resource.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "GET",
            "POST",
            "PATCH",
            "DELETE"
    })
    void shouldDenyUnimplementedMethods(
            String method
    ) throws Exception {

        assertError(
                mockMvc.perform(
                        request(
                                HttpMethod.valueOf(method),
                                PATH
                        )
                                .with(identity(BANK_ISSUER))
                                .contentType(
                                        MediaType.APPLICATION_JSON
                                )
                                .content(BODY)
                ),
                ApiErrorCode.ACTION_FORBIDDEN
        );

        verifyNoInteractions(service);
    }
}