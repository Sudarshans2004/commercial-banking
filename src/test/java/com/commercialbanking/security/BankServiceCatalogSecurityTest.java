package com.commercialbanking.security;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.application.BankServiceCatalogPage;
import com.commercialbanking.bankingservice.application.BankServiceCatalogService;
import com.commercialbanking.bankingservice.application.BankServiceCatalogUnavailableException;
import com.commercialbanking.bankingservice.application.InvalidBankServiceQueryException;
import com.commercialbanking.bankingservice.application.BankServiceMaintenanceService;
import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;
import com.commercialbanking.bankingservice.application.BankServiceCreateCommand;
import com.commercialbanking.bankingservice.application.BankServiceCreationService;
import com.commercialbanking.bankingservice.application.DuplicateBankServiceException;

import com.commercialbanking.common.idempotency.IdempotencyConflictException;

import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.commercialbanking.bankingservice.web.BankServiceCatalogController;
import com.commercialbanking.bankingservice.web.BankServiceCatalogErrors;
import com.commercialbanking.bankingservice.web.dto.BankServiceResponse;

import com.commercialbanking.common.web.CorrelationIdFilter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import org.springframework.http.HttpMethod;

import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;

import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.application.BankServiceMaintenanceCommand;
import com.commercialbanking.bankingservice.application.BankServiceMaintenanceService;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.patch;

import static org.springframework.security.test.web.servlet.request
        .SecurityMockMvcRequestPostProcessors.jwt;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.*;

import static org.springframework.security.test.web.servlet.request
        .SecurityMockMvcRequestPostProcessors.jwt;

import static org.springframework.security.test.web.servlet.setup
        .SecurityMockMvcConfigurers.springSecurity;

import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.*;

import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.*;

/**
 * Verifies the A05 catalog HTTP contract and actual
 * FoundationSecurity route authorization.
 *
 * Mock JWTs isolate endpoint authorization.
 * Full JWT signature, MFA and Redis session behavior
 * remain covered by existing foundation tests.
 */
@SpringJUnitWebConfig(
        BankServiceCatalogSecurityTest.TestConfiguration.class
)
@TestPropertySource(properties = {

        "app.identity.bank-staff.issuer-uri="
                + "https://identity.example/bank-staff",

        "app.identity.company.issuer-uri="
                + "https://identity.example/company",

        "app.identity.audience=commercial-banking-api",

        // Isolate HTTP authorization from external
        // identity-event infrastructure.
        "app.identity.events.enabled=false"
})
class BankServiceCatalogSecurityTest {

    private static final String PATH =
            "/api/v1/bank/services";

    private static final String BANK_ISSUER =
            "https://identity.example/bank-staff";

    private static final String COMPANY_ISSUER =
            "https://identity.example/company";

    @Autowired
    private WebApplicationContext context;

    @MockitoBean
    private BankServiceMaintenanceService maintenanceService;


    @Autowired
    private BankServiceCatalogService service;
    @Autowired
    private BankServiceCreationService creationService;

    private MockMvc mockMvc;

    private static final String CREATE_KEY =
            "p6-service-create-test-key";

    private static final String CREATE_BODY = """
        {
            "serviceCode": "STATEMENTS",
            "displayName": "Account Statements",
            "scope": "ACCOUNT",
            "permissions": [
                "STATEMENTS.VIEW",
                "STATEMENTS.DOWNLOAD"
            ],
            "reason": "Approved service configuration"
        }
        """;

    // Read the configured test issuers instead of introducing
// different issuer values for the maintenance tests.
    @Value("${app.identity.bank-staff.issuer-uri}")
    private String maintenanceBankIssuer;

    @Value("${app.identity.company.issuer-uri}")
    private String maintenanceCompanyIssuer;

    private static final UUID MAINTENANCE_SERVICE_ID =
            UUID.randomUUID();

    private static final UUID MAINTENANCE_CORRELATION_ID =
            UUID.randomUUID();

    private static final String MAINTENANCE_PATH =
            "/api/v1/bank/services/" + MAINTENANCE_SERVICE_ID;

    private static final String MAINTENANCE_REASON =
            "Approved service maintenance";

    private static final String MAINTENANCE_BODY = """
        {
            "displayName": "Monthly Statements",
            "reason": "Approved service maintenance"
        }
        """;
    @BeforeEach
    void setUp() {

// Prevent stubbed behavior leaking between
// catalog listing and creation scenarios.
        reset(service, creationService);
        // Install the real shared security configuration
        // and the existing correlation-ID filter.
        mockMvc = MockMvcBuilders
                .webAppContextSetup(context)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
    }

    /**
     * Verify the successful response contract,
     * pagination and safe administrative DTO.
     */
    @Test
    void shouldReturnCatalogForBankStaff()
            throws Exception {

        UUID serviceId = UUID.randomUUID();

        String correlationId =
                UUID.randomUUID().toString();

        // Construct response objects before Mockito stubbing.
        // Avoid nested stubbing, as corrected in P6.4.1.
        BankServiceResponse item =
                new BankServiceResponse(
                        serviceId,
                        BankServiceCode.STATEMENTS,
                        "Statements",
                        BankServiceScope.ACCOUNT,
                        BankServiceStatus.ACTIVE,
                        List.of(
                                "STATEMENTS.DOWNLOAD",
                                "STATEMENTS.VIEW"
                        ),
                        1L
                );

        BankServiceCatalogPage page =
                new BankServiceCatalogPage(
                        List.of(item),
                        null,
                        25
                );

        when(service.listServices(
                null,
                null,
                null
        )).thenReturn(page);

        mockMvc.perform(
                        get(PATH)

                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        correlationId
                                )

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                BANK_ISSUER
                                        )
                                ))
                )

                .andExpect(status().isOk())

                .andExpect(
                        jsonPath("$.data[0].id")
                                .value(serviceId.toString())
                )

                .andExpect(
                        jsonPath("$.data[0].serviceCode")
                                .value("STATEMENTS")
                )

                .andExpect(
                        jsonPath("$.data[0].permissions.length()")
                                .value(2)
                )

                .andExpect(
                        jsonPath("$.data[0].version")
                                .value(1)
                )

                .andExpect(
                        jsonPath("$.data[0].createdBy")
                                .doesNotExist()
                )

                .andExpect(
                        jsonPath("$.data[0].epoch")
                                .doesNotExist()
                )

                .andExpect(
                        jsonPath("$.page.pageSize")
                                .value(25)
                )

                .andExpect(
                        jsonPath("$.meta.correlationId")
                                .value(correlationId)
                )

                .andExpect(
                        header().string(
                                CorrelationIdFilter.HEADER_NAME,
                                correlationId
                        )
                )

                .andExpect(
                        header().string(
                                "Cache-Control",
                                "no-store"
                        )
                );

        verify(service).listServices(
                null,
                null,
                null
        );
    }

    /**
     * Verify that HTTP query parameters are correctly
     * passed into the application service.
     */
    @Test
    void shouldForwardCatalogFilters()
            throws Exception {

        BankServiceCatalogPage page =
                new BankServiceCatalogPage(
                        List.of(),
                        null,
                        2
                );

        when(service.listServices(
                BankServiceStatus.ACTIVE,
                2,
                "test-cursor"
        )).thenReturn(page);

        mockMvc.perform(
                        get(PATH)

                                .param("status", "ACTIVE")

                                .param("pageSize", "2")

                                .param(
                                        "cursor",
                                        "test-cursor"
                                )

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                BANK_ISSUER
                                        )
                                ))
                )

                .andExpect(status().isOk())

                .andExpect(
                        jsonPath("$.page.pageSize")
                                .value(2)
                );

        verify(service).listServices(
                BankServiceStatus.ACTIVE,
                2,
                "test-cursor"
        );
    }

    /**
     * Anonymous requests must not reach
     * the catalog application service.
     */
    @Test
    void shouldRejectMissingAccessToken()
            throws Exception {

        mockMvc.perform(get(PATH))

                .andExpect(status().isUnauthorized())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("AUTHENTICATION_REQUIRED")
                );

        verifyNoInteractions(service);
    }

    @Test
    void shouldRejectMalformedAccessToken()
            throws Exception {

        mockMvc.perform(
                        get(PATH)
                                .header(
                                        "Authorization",
                                        "Bearer invalid-token"
                                )
                )

                .andExpect(status().isUnauthorized())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("AUTHENTICATION_REQUIRED")
                );

        verifyNoInteractions(service);
    }

    /**
     * An authenticated company identity cannot access
     * a bank-only administration endpoint.
     */
    @Test
    void shouldRejectCompanyRealmIdentity()
            throws Exception {

        mockMvc.perform(
                        get(PATH)

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                COMPANY_ISSUER
                                        )
                                ))
                )

                .andExpect(status().isForbidden())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("ACTION_FORBIDDEN")
                );

        verifyNoInteractions(service);
    }

    /**
     * A bank realm token alone does not establish
     * active local Bank Admin authority.
     */
    @Test
    void shouldRejectMissingLocalBankAdminAuthority()
            throws Exception {

        when(service.listServices(
                null,
                null,
                null
        )).thenThrow(
                new UnauthorizedBankAdminException(
                        "Internal administrator information"
                )
        );

        mockMvc.perform(
                        get(PATH)

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                BANK_ISSUER
                                        )
                                ))
                )

                .andExpect(status().isForbidden())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("ACTION_FORBIDDEN")
                )

                .andExpect(
                        jsonPath("$.error.message")
                                .value(
                                        "You are not authorized to perform this action."
                                )
                );

        verify(service).listServices(
                null,
                null,
                null
        );
    }

    /**
     * Invalid enum input must be rejected by
     * the HTTP parameter conversion layer.
     */
    @Test
    void shouldRejectInvalidStatusFilter()
            throws Exception {

        mockMvc.perform(
                        get(PATH)

                                .param(
                                        "status",
                                        "UNKNOWN"
                                )

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                BANK_ISSUER
                                        )
                                ))
                )

                .andExpect(status().isBadRequest())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("REQUEST_MALFORMED")
                );

        verifyNoInteractions(service);
    }

    @Test
    void shouldRejectNonNumericPageSize()
            throws Exception {

        mockMvc.perform(
                        get(PATH)

                                .param(
                                        "pageSize",
                                        "invalid"
                                )

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                BANK_ISSUER
                                        )
                                ))
                )

                .andExpect(status().isBadRequest())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("REQUEST_MALFORMED")
                );

        verifyNoInteractions(service);
    }

    /**
     * Valid HTTP syntax but invalid page limits must
     * be rejected by application-level validation.
     */
    @ParameterizedTest
    @ValueSource(ints = {0, 101})
    void shouldTranslateInvalidPageSize(int pageSize)
            throws Exception {

        when(service.listServices(
                null,
                pageSize,
                null
        )).thenThrow(
                new InvalidBankServiceQueryException(
                        "Invalid page size"
                )
        );

        mockMvc.perform(
                        get(PATH)

                                .param(
                                        "pageSize",
                                        String.valueOf(pageSize)
                                )

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                BANK_ISSUER
                                        )
                                ))
                )

                .andExpect(status().isBadRequest())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("REQUEST_MALFORMED")
                );
    }

    @Test
    void shouldTranslateInvalidCursor()
            throws Exception {

        when(service.listServices(
                null,
                null,
                "invalid-cursor"
        )).thenThrow(
                new InvalidBankServiceQueryException(
                        "Invalid pagination cursor"
                )
        );

        mockMvc.perform(
                        get(PATH)

                                .param(
                                        "cursor",
                                        "invalid-cursor"
                                )

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                BANK_ISSUER
                                        )
                                ))
                )

                .andExpect(status().isBadRequest())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("REQUEST_MALFORMED")
                );
    }

    /**
     * Invalid persisted configuration must not produce
     * a successful catalog response.
     */
    @Test
    void shouldFailClosedWhenCatalogUnavailable()
            throws Exception {

        when(service.listServices(
                null,
                null,
                null
        )).thenThrow(
                new BankServiceCatalogUnavailableException()
        );

        mockMvc.perform(
                        get(PATH)

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                BANK_ISSUER
                                        )
                                ))
                )

                .andExpect(status().isServiceUnavailable())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("DEPENDENCY_UNAVAILABLE")
                );
    }

    /**
     * Enabling catalog retrieval must not enable
     * unfinished mutation operations.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "PUT",
            "DELETE"
    })
    void shouldDenyUnimplementedMutationRoutes(
            String method
    ) throws Exception {

        String targetPath = PATH + "/" + UUID.randomUUID();
        mockMvc.perform(
                        request(
                                HttpMethod.valueOf(method),
                                targetPath
                        )

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                BANK_ISSUER
                                        )
                                ))
                )

                .andExpect(status().isForbidden())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("ACTION_FORBIDDEN")
                );

        verifyNoInteractions(service, creationService);
    }

    /**
     * Minimal MVC and security context using the
     * actual FoundationSecurity configuration.
     *
     * PostgreSQL, Redis and Keycloak are not required
     * for these isolated HTTP tests.
     */
    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import({
            FoundationSecurity.class,
            BankServiceCatalogController.class,
            BankServiceCatalogErrors.class
    })
    static class TestConfiguration {

        @Bean
        JsonMapper jsonMapper() {

            return JsonMapper.builder().build();
        }

        @Bean
        BankServiceCreationService creationService() {

            return mock(BankServiceCreationService.class);
        }

        @Bean
        SessionStatusVerifier sessionStatusVerifier() {

            return mock(SessionStatusVerifier.class);
        }

        @Bean
        BankServiceCatalogService catalogService() {

            return mock(
                    BankServiceCatalogService.class
            );
        }
    }
    /**
     * Creates a POST request using a synthetic bank-staff
     * identity and the existing security filter chain.
     *
     * The idempotency header is deliberately added by
     * each test so missing and duplicate headers can
     * be tested independently.
     */
    private MockHttpServletRequestBuilder bankCreateRequest(
            String body
    ) {

        return post(PATH)

                .contentType(MediaType.APPLICATION_JSON)

                .content(body)

                .with(jwt().jwt(token ->
                        token.claim("iss", BANK_ISSUER)
                ));
    }

    /**
     * Provides the canonical expected business command
     * for valid service creation requests.
     */
    private BankServiceCreateCommand expectedCreateCommand() {

        return new BankServiceCreateCommand(
                BankServiceCode.STATEMENTS,
                "Account Statements",
                BankServiceScope.ACCOUNT,
                List.of(
                        "STATEMENTS.VIEW",
                        "STATEMENTS.DOWNLOAD"
                ),
                "Approved service configuration"
        );
    }
    /**
     * Verify the complete successful HTTP creation contract.
     */
    @Test
    void shouldCreateBankService() throws Exception {

        UUID serviceId = UUID.randomUUID();

        UUID correlationId = UUID.randomUUID();

        // Construct real response and command objects
        // before Mockito stubbing.
        var command = expectedCreateCommand();

        var response = new BankServiceResponse(
                serviceId,
                BankServiceCode.STATEMENTS,
                "Account Statements",
                BankServiceScope.ACCOUNT,
                BankServiceStatus.ACTIVE,
                List.of(
                        "STATEMENTS.DOWNLOAD",
                        "STATEMENTS.VIEW"
                ),
                1L
        );

        when(creationService.create(
                command,
                CREATE_KEY,
                correlationId
        )).thenReturn(response);

        mockMvc.perform(
                        bankCreateRequest(CREATE_BODY)

                                .header(
                                        "Idempotency-Key",
                                        CREATE_KEY
                                )

                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        correlationId.toString()
                                )
                )

                .andExpect(status().isCreated())

                .andExpect(header().string(
                        "Location",
                        PATH + "/" + serviceId
                ))

                .andExpect(header().string(
                        "ETag",
                        "\"1\""
                ))

                .andExpect(header().string(
                        "Cache-Control",
                        "no-store"
                ))

                .andExpect(header().string(
                        CorrelationIdFilter.HEADER_NAME,
                        correlationId.toString()
                ))

                .andExpect(jsonPath("$.data.id")
                        .value(serviceId.toString()))

                .andExpect(jsonPath("$.data.serviceCode")
                        .value("STATEMENTS"))

                .andExpect(jsonPath("$.data.status")
                        .value("ACTIVE"))

                .andExpect(jsonPath("$.data.version")
                        .value(1))

                .andExpect(jsonPath("$.data.permissions.length()")
                        .value(2))

                .andExpect(jsonPath("$.data.createdBy")
                        .doesNotExist())

                .andExpect(jsonPath("$.data.epoch")
                        .doesNotExist())

                .andExpect(jsonPath("$.meta.correlationId")
                        .value(correlationId.toString()));

        verify(creationService).create(
                command,
                CREATE_KEY,
                correlationId
        );

        verifyNoInteractions(service);
    }
    @Test
    void shouldRejectMissingCreationKey() throws Exception {

        mockMvc.perform(bankCreateRequest(CREATE_BODY))

                .andExpect(status().isBadRequest())

                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));

        verifyNoInteractions(creationService);
    }

    @Test
    void shouldRejectRepeatedCreationKeyHeaders()
            throws Exception {

        mockMvc.perform(
                        bankCreateRequest(CREATE_BODY)

                                .header(
                                        "Idempotency-Key",
                                        CREATE_KEY,
                                        "another-key"
                                )
                )

                .andExpect(status().isBadRequest())

                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));

        verifyNoInteractions(creationService);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "key with spaces"
    })
    void shouldRejectInvalidCreationKey(String key)
            throws Exception {

        mockMvc.perform(
                        bankCreateRequest(CREATE_BODY)

                                .header(
                                        "Idempotency-Key",
                                        key
                                )
                )

                .andExpect(status().isBadRequest())

                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));

        verifyNoInteractions(creationService);
    }

    @Test
    void shouldRejectOversizedCreationKey() throws Exception {

        mockMvc.perform(
                        bankCreateRequest(CREATE_BODY)

                                .header(
                                        "Idempotency-Key",
                                        "K".repeat(129)
                                )
                )

                .andExpect(status().isBadRequest())

                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));

        verifyNoInteractions(creationService);
    }
    /**
     * Payment services are outside Release 1.0.
     *
     * Valid JSON containing an unsupported service code
     * must produce 422 rather than a deserialization error.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "ACH",
            "WIRE"
    })
    void shouldRejectUnsupportedCreationServiceCode(
            String unsupportedCode
    ) throws Exception {

        String body = CREATE_BODY.replace(
                "\"serviceCode\": \"STATEMENTS\"",
                "\"serviceCode\": \"" + unsupportedCode + "\""
        );

        mockMvc.perform(
                        bankCreateRequest(body)

                                .header(
                                        "Idempotency-Key",
                                        CREATE_KEY
                                )
                )

                .andExpect(status().is(422))

                .andExpect(jsonPath("$.error.code")
                        .value("VALIDATION_FAILED"));

        verifyNoInteractions(creationService);
    }

    @Test
    void shouldRejectIncompatibleCreationPermission()
            throws Exception {

        String body = CREATE_BODY.replace(
                "STATEMENTS.DOWNLOAD",
                "BALANCE.VIEW"
        );

        mockMvc.perform(
                        bankCreateRequest(body)

                                .header(
                                        "Idempotency-Key",
                                        CREATE_KEY
                                )
                )

                .andExpect(status().is(422))

                .andExpect(jsonPath("$.error.code")
                        .value("VALIDATION_FAILED"));

        verifyNoInteractions(creationService);
    }

    @Test
    void shouldRejectMissingCreationFields()
            throws Exception {

        mockMvc.perform(
                        bankCreateRequest("{}")

                                .header(
                                        "Idempotency-Key",
                                        CREATE_KEY
                                )
                )

                .andExpect(status().is(422))

                .andExpect(jsonPath("$.error.code")
                        .value("VALIDATION_FAILED"));

        verifyNoInteractions(creationService);
    }

    @Test
    void shouldRejectMalformedCreationJson()
            throws Exception {

        mockMvc.perform(
                        bankCreateRequest("{invalid-json")

                                .header(
                                        "Idempotency-Key",
                                        CREATE_KEY
                                )
                )

                .andExpect(status().isBadRequest())

                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));

        verifyNoInteractions(creationService);
    }
    @Test
    void shouldRejectAnonymousServiceCreation()
            throws Exception {

        mockMvc.perform(
                        post(PATH)

                                .contentType(
                                        MediaType.APPLICATION_JSON
                                )

                                .content(CREATE_BODY)

                                .header(
                                        "Idempotency-Key",
                                        CREATE_KEY
                                )
                )

                .andExpect(status().isUnauthorized())

                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"));

        verifyNoInteractions(creationService);
    }

    @Test
    void shouldRejectCompanyRealmServiceCreation()
            throws Exception {

        mockMvc.perform(
                        post(PATH)

                                .contentType(
                                        MediaType.APPLICATION_JSON
                                )

                                .content(CREATE_BODY)

                                .header(
                                        "Idempotency-Key",
                                        CREATE_KEY
                                )

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                COMPANY_ISSUER
                                        )
                                ))
                )

                .andExpect(status().isForbidden())

                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"));

        verifyNoInteractions(creationService);
    }

    @Test
    void shouldRejectMissingLocalCreationAuthority()
            throws Exception {

        when(creationService.create(
                any(BankServiceCreateCommand.class),
                eq(CREATE_KEY),
                any(UUID.class)
        )).thenThrow(
                new UnauthorizedBankAdminException(
                        "Current administrator authority required"
                )
        );

        mockMvc.perform(
                        bankCreateRequest(CREATE_BODY)

                                .header(
                                        "Idempotency-Key",
                                        CREATE_KEY
                                )
                )

                .andExpect(status().isForbidden())

                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"));
    }
    @Test
    void shouldTranslateDuplicateServiceConflict()
            throws Exception {

        when(creationService.create(
                any(BankServiceCreateCommand.class),
                eq(CREATE_KEY),
                any(UUID.class)
        )).thenThrow(
                new DuplicateBankServiceException(
                        "Duplicate service code"
                )
        );

        mockMvc.perform(
                        bankCreateRequest(CREATE_BODY)

                                .header(
                                        "Idempotency-Key",
                                        CREATE_KEY
                                )
                )

                .andExpect(status().isConflict())

                .andExpect(jsonPath("$.error.code")
                        .value("STATE_CONFLICT"));
    }

    @Test
    void shouldTranslateCreationIdempotencyConflict()
            throws Exception {

        when(creationService.create(
                any(BankServiceCreateCommand.class),
                eq(CREATE_KEY),
                any(UUID.class)
        )).thenThrow(
                new IdempotencyConflictException(
                        "Existing command conflict"
                )
        );

        mockMvc.perform(
                        bankCreateRequest(CREATE_BODY)

                                .header(
                                        "Idempotency-Key",
                                        CREATE_KEY
                                )
                )

                .andExpect(status().isConflict())

                .andExpect(jsonPath("$.error.code")
                        .value("STATE_CONFLICT"));
    }

    @Test
    void shouldFailClosedWhenCreationUnavailable()
            throws Exception {

        when(creationService.create(
                any(BankServiceCreateCommand.class),
                eq(CREATE_KEY),
                any(UUID.class)
        )).thenThrow(
                new BankServiceCatalogUnavailableException()
        );

        mockMvc.perform(
                        bankCreateRequest(CREATE_BODY)

                                .header(
                                        "Idempotency-Key",
                                        CREATE_KEY
                                )
                )

                .andExpect(status().isServiceUnavailable())

                .andExpect(jsonPath("$.error.code")
                        .value("DEPENDENCY_UNAVAILABLE"));
    }
    /**
     * Builds a valid authenticated bank-staff maintenance request.
     *
     * Mock JWTs isolate route authorization from external
     * identity-provider and session infrastructure.
     */
    private MockHttpServletRequestBuilder authorizedMaintenanceRequest(
            String body
    ) {

        return patch(MAINTENANCE_PATH)

                .with(jwt().jwt(token -> token

                        .issuer(maintenanceBankIssuer)

                        .subject("synthetic-bank-admin")
                ))

                .contentType(MediaType.APPLICATION_JSON)

                .header(HttpHeaders.IF_MATCH, "\"1\"")

                .header(
                        CorrelationIdFilter.HEADER_NAME,
                        MAINTENANCE_CORRELATION_ID.toString()
                )

                .content(body);
    }

    /**
     * Expected validated command for a metadata change.
     */
    private BankServiceMaintenanceCommand expectedRenameCommand() {

        return new BankServiceMaintenanceCommand(
                "Monthly Statements",
                null,
                MAINTENANCE_REASON
        );
    }

    /**
     * Constructs the permitted response returned
     * by the mocked maintenance application service.
     */
    private BankServiceResponse maintenanceResponse(
            String displayName,
            BankServiceStatus status
    ) {

        return new BankServiceResponse(
                MAINTENANCE_SERVICE_ID,
                BankServiceCode.STATEMENTS,
                displayName,
                BankServiceScope.ACCOUNT,
                status,
                List.of(
                        "STATEMENTS.DOWNLOAD",
                        "STATEMENTS.VIEW"
                ),
                2L
        );
    }
    /**
     * Verifies that authenticated bank staff can reach
     * the maintenance controller through FoundationSecurity.
     */
    @Test
    void shouldAllowBankStaffToRenameService()
            throws Exception {

        when(maintenanceService.maintain(
                MAINTENANCE_SERVICE_ID,
                expectedRenameCommand(),
                1L,
                MAINTENANCE_CORRELATION_ID
        )).thenReturn(
                maintenanceResponse(
                        "Monthly Statements",
                        BankServiceStatus.ACTIVE
                )
        );

        mockMvc.perform(
                        authorizedMaintenanceRequest(MAINTENANCE_BODY)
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
                                MAINTENANCE_CORRELATION_ID.toString()
                        )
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

        // Verify the exact target, validated command,
        // version and trusted correlation identifier.
        verify(maintenanceService).maintain(
                MAINTENANCE_SERVICE_ID,
                expectedRenameCommand(),
                1L,
                MAINTENANCE_CORRELATION_ID
        );
    }
    /**
     * Retirement uses the same authorized PATCH route.
     * Existing service identity and permission mappings
     * remain part of the permitted response.
     */
    @Test
    void shouldAllowBankStaffToRetireService()
            throws Exception {

        var command = new BankServiceMaintenanceCommand(
                null,
                BankServiceStatus.RETIRED,
                MAINTENANCE_REASON
        );

        when(maintenanceService.maintain(
                MAINTENANCE_SERVICE_ID,
                command,
                1L,
                MAINTENANCE_CORRELATION_ID
        )).thenReturn(
                maintenanceResponse(
                        "Account Statements",
                        BankServiceStatus.RETIRED
                )
        );

        mockMvc.perform(
                        authorizedMaintenanceRequest("""
                    {
                        "status": "RETIRED",
                        "reason": "Approved service maintenance"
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
                        jsonPath("$.data.status")
                                .value("RETIRED")
                )

                .andExpect(
                        jsonPath("$.data.version")
                                .value(2)
                );

        verify(maintenanceService).maintain(
                MAINTENANCE_SERVICE_ID,
                command,
                1L,
                MAINTENANCE_CORRELATION_ID
        );
    }
    /**
     * An unauthenticated request must be rejected
     * before reaching the maintenance application service.
     */
    @Test
    void shouldRejectAnonymousServiceMaintenance()
            throws Exception {

        mockMvc.perform(
                        patch(MAINTENANCE_PATH)

                                .contentType(MediaType.APPLICATION_JSON)

                                .header(HttpHeaders.IF_MATCH, "\"1\"")

                                .content(MAINTENANCE_BODY)
                )
                .andExpect(status().isUnauthorized())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("AUTHENTICATION_REQUIRED")
                );

        verifyNoInteractions(maintenanceService);
    }
    /**
     * A company identity must never receive permission
     * to modify the bank-owned service catalog.
     *
     * FR-002 and FR-036.
     */
    @Test
    void shouldRejectCompanyServiceMaintenance()
            throws Exception {

        mockMvc.perform(
                        patch(MAINTENANCE_PATH)

                                .with(jwt().jwt(token -> token

                                        .issuer(maintenanceCompanyIssuer)

                                        .subject("synthetic-company-admin")
                                ))

                                .contentType(MediaType.APPLICATION_JSON)

                                .header(HttpHeaders.IF_MATCH, "\"1\"")

                                .content(MAINTENANCE_BODY)
                )
                .andExpect(status().isForbidden())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("ACTION_FORBIDDEN")
                );

        verifyNoInteractions(maintenanceService);
    }
    /**
     * Bank realm membership alone is insufficient.
     *
     * The application service must independently
     * establish current local administrator authority.
     */
    @Test
    void shouldRejectMissingLocalMaintenanceAuthority()
            throws Exception {

        when(maintenanceService.maintain(
                MAINTENANCE_SERVICE_ID,
                expectedRenameCommand(),
                1L,
                MAINTENANCE_CORRELATION_ID
        )).thenThrow(
                new UnauthorizedBankAdminException(
                        "Current Bank Admin authority required"
                )
        );

        mockMvc.perform(
                        authorizedMaintenanceRequest(MAINTENANCE_BODY)
                )
                .andExpect(status().isForbidden())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("ACTION_FORBIDDEN")
                );

        verify(maintenanceService).maintain(
                MAINTENANCE_SERVICE_ID,
                expectedRenameCommand(),
                1L,
                MAINTENANCE_CORRELATION_ID
        );
    }
    /**
     * Even an authenticated administrator cannot
     * submit an unconditional service mutation.
     */
    @Test
    void shouldRejectMaintenanceWithoutIfMatch()
            throws Exception {

        mockMvc.perform(
                        patch(MAINTENANCE_PATH)

                                .with(jwt().jwt(token -> token
                                        .issuer(maintenanceBankIssuer)
                                        .subject("synthetic-bank-admin")
                                ))

                                .contentType(MediaType.APPLICATION_JSON)

                                .content(MAINTENANCE_BODY)
                )
                .andExpect(status().is(428))

                .andExpect(
                        jsonPath("$.error.code")
                                .value("PRECONDITION_REQUIRED")
                );

        verifyNoInteractions(maintenanceService);
    }
    /**
     * A stale version must produce the standardized
     * HTTP 412 response through the secured endpoint.
     */
    @Test
    void shouldRejectStaleMaintenanceThroughSecurity()
            throws Exception {

        when(maintenanceService.maintain(
                MAINTENANCE_SERVICE_ID,
                expectedRenameCommand(),
                1L,
                MAINTENANCE_CORRELATION_ID
        )).thenThrow(
                new OptimisticLockException(
                        "Resource version is stale"
                )
        );

        mockMvc.perform(
                        authorizedMaintenanceRequest(MAINTENANCE_BODY)
                )
                .andExpect(status().is(412))

                .andExpect(
                        jsonPath("$.error.code")
                                .value("PRECONDITION_FAILED")
                )

                .andExpect(
                        jsonPath("$.error.correlationId")
                                .value(
                                        MAINTENANCE_CORRELATION_ID
                                                .toString()
                                )
                );
    }
    /**
     * Prevents mass-assignment attempts against immutable
     * service attributes and server-owned authority data.
     *
     * Exercises actual MVC JSON deserialization rather
     * than directly invoking the DTO rejection method.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "id",
            "bankId",
            "serviceCode",
            "scope",
            "permissions",
            "version",
            "epoch",
            "createdBy"
    })
    void shouldRejectProtectedMaintenanceFields(
            String fieldName
    ) throws Exception {

        String body = """
            {
                "displayName": "Monthly Statements",
                "reason": "Approved service maintenance",
                "%s": "untrusted-value"
            }
            """.formatted(fieldName);

        mockMvc.perform(
                        authorizedMaintenanceRequest(body)
                )
                .andExpect(status().isBadRequest())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("REQUEST_MALFORMED")
                );

        // Unknown fields must be rejected before
        // any business mutation can execute.
        verifyNoInteractions(maintenanceService);
    }
    /**
     * Invalid JSON syntax must never reach the
     * maintenance application service.
     */
    @Test
    void shouldRejectMalformedMaintenanceJson()
            throws Exception {

        String malformedBody = """
            {
                "displayName": "Monthly Statements",
            """;

        mockMvc.perform(
                        authorizedMaintenanceRequest(malformedBody)
                )
                .andExpect(status().isBadRequest())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("REQUEST_MALFORMED")
                );

        verifyNoInteractions(maintenanceService);
    }
    /**
     * Only an individual service resource may
     * be maintained through the new PATCH route.
     *
     * Collection-level mutations remain unsupported.
     */
    @Test
    void shouldRejectCollectionLevelServicePatch()
            throws Exception {

        mockMvc.perform(
                        patch("/api/v1/bank/services")

                                .with(jwt().jwt(token -> token
                                        .issuer(maintenanceBankIssuer)
                                        .subject("synthetic-bank-admin")
                                ))

                                .contentType(MediaType.APPLICATION_JSON)

                                .header(HttpHeaders.IF_MATCH, "\"1\"")

                                .content(MAINTENANCE_BODY)
                )
                .andExpect(status().isForbidden());

        verifyNoInteractions(maintenanceService);
    }
}