package com.commercialbanking.security;

import com.commercialbanking.account.application.BankAccountMaintenanceCommand;
import com.commercialbanking.account.application.BankAccountMaintenanceResult;
import com.commercialbanking.account.application.BankAccountMaintenanceService;
import com.commercialbanking.account.application.BankAccountNotFoundException;

import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;

import com.commercialbanking.account.web.BankAccountMaintenanceController;
import com.commercialbanking.account.web.BankAccountMaintenanceErrors;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.common.web.CorrelationIdFilter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;

import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import tools.jackson.databind.json.JsonMapper;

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
 * Verifies source bank account maintenance security
 * using the actual FoundationSecurity configuration.
 *
 * Tests:
 * - Authentication requirements.
 * - Bank Staff realm authorization.
 * - Company realm rejection.
 * - Local Bank Admin authorization failure mapping.
 * - Foreign account existence concealment.
 * - Deny-by-default behavior for unsupported routes.
 *
 * Mock JWTs isolate HTTP authorization from external
 * identity-provider and Redis infrastructure.
 *
 * Actual JWT signature, MFA and session verification
 * are covered separately by shared security tests.
 *
 * Related requirements:
 * FR-001, FR-025, FR-036 and FR-040.
 *
 * Architecture: A04.
 */
@SpringJUnitWebConfig(
        BankAccountMaintenanceSecurityTest.TestConfiguration.class
)
@TestPropertySource(properties = {

        "app.identity.bank-staff.issuer-uri="
                + "https://identity.example/bank-staff",

        "app.identity.company.issuer-uri="
                + "https://identity.example/company",

        "app.identity.audience=commercial-banking-api",

        // Disable external identity event infrastructure
        // only within this isolated test context.
        "app.identity.events.enabled=false"
})
class BankAccountMaintenanceSecurityTest {

    private static final String BASE_PATH =
            "/api/v1/bank/accounts";

    private static final String BANK_ISSUER =
            "https://identity.example/bank-staff";

    private static final String COMPANY_ISSUER =
            "https://identity.example/company";

    private static final UUID ACCOUNT_ID =
            UUID.randomUUID();

    private static final UUID ACCOUNT_TYPE_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final String PATH =
            BASE_PATH + "/" + ACCOUNT_ID;

    private static final String REASON =
            "Authorized account maintenance";

    private static final String LIFECYCLE_BODY = """
            {
                "status": "SUSPENDED",
                "reason": "Authorized account maintenance"
            }
            """;

    private static final String METADATA_BODY = """
            {
                "title": "Updated Business Payroll",
                "purpose": "PAYROLL",
                "reason": "Authorized account maintenance"
            }
            """;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private BankAccountMaintenanceService service;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {

        // Prevent previous test interactions and stubbing
        // from affecting subsequent test scenarios.
        reset(service);

        /*
         * Install the actual production security filter
         * chain instead of using standalone MVC setup.
         */
        mockMvc = MockMvcBuilders

                .webAppContextSetup(context)

                .addFilters(new CorrelationIdFilter())

                .apply(springSecurity())

                .build();
    }

    /**
     * Account maintenance requires authentication.
     *
     * Anonymous requests must be rejected before
     * entering the application service.
     */
    @Test
    void shouldRejectUnauthenticatedMaintenance()
            throws Exception {

        mockMvc.perform(
                        maintenanceRequest(LIFECYCLE_BODY)
                )

                .andExpect(status().isUnauthorized())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("AUTHENTICATION_REQUIRED")
                )

                .andExpect(
                        jsonPath("$.data").doesNotExist()
                );

        verifyNoInteractions(service);
    }

    /**
     * Malformed bearer credentials must not authorize
     * any account mutation.
     */
    @Test
    void shouldRejectMalformedBearerToken()
            throws Exception {

        mockMvc.perform(

                        maintenanceRequest(LIFECYCLE_BODY)

                                .header(
                                        HttpHeaders.AUTHORIZATION,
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
     * Neither metadata correction nor lifecycle
     * maintenance may be performed using a Company
     * realm identity.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            LIFECYCLE_BODY,
            METADATA_BODY
    })
    void shouldRejectCompanyRealmMaintenance(
            String body
    ) throws Exception {

        mockMvc.perform(

                        maintenanceRequest(body)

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
                )

                .andExpect(
                        jsonPath("$.data").doesNotExist()
                );

        verifyNoInteractions(service);
    }

    /**
     * An authenticated Bank Staff identity may reach
     * the lifecycle maintenance application service.
     *
     * The mocked result represents a successful local
     * Bank Admin authorization and committed mutation.
     */
    @Test
    void shouldPermitBankStaffLifecycleMaintenance()
            throws Exception {

        BankAccountMaintenanceCommand.Lifecycle command =
                new BankAccountMaintenanceCommand.Lifecycle(
                        ACCOUNT_ID,
                        1L,
                        BankAccountStatus.SUSPENDED,
                        REASON
                );

        when(service.maintainLifecycle(
                command,
                CORRELATION_ID
        )).thenReturn(
                result(
                        "Business Payroll",
                        BankAccountStatus.SUSPENDED
                )
        );

        mockMvc.perform(

                        maintenanceRequest(LIFECYCLE_BODY)

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                BANK_ISSUER
                                        )
                                ))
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
                                .value("SUSPENDED")
                )

                .andExpect(
                        jsonPath("$.data.version")
                                .value(2)
                )

                .andExpect(
                        jsonPath("$.meta.correlationId")
                                .value(CORRELATION_ID.toString())
                );

        verify(service).maintainLifecycle(
                command,
                CORRELATION_ID
        );

        verifyNoMoreInteractions(service);
    }

    /**
     * Verify that the same bank-only route also
     * supports metadata maintenance.
     */
    @Test
    void shouldPermitBankStaffMetadataMaintenance()
            throws Exception {

        BankAccountMaintenanceCommand.Metadata command =
                new BankAccountMaintenanceCommand.Metadata(
                        ACCOUNT_ID,
                        1L,
                        "Updated Business Payroll",
                        BankAccountPurpose.PAYROLL,
                        REASON
                );

        when(service.maintainMetadata(
                command,
                CORRELATION_ID
        )).thenReturn(
                result(
                        "Updated Business Payroll",
                        BankAccountStatus.ACTIVE
                )
        );

        mockMvc.perform(

                        maintenanceRequest(METADATA_BODY)

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                BANK_ISSUER
                                        )
                                ))
                )

                .andExpect(status().isOk())

                .andExpect(
                        header().string(
                                HttpHeaders.ETAG,
                                "\"2\""
                        )
                )

                .andExpect(
                        jsonPath("$.data.title")
                                .value("Updated Business Payroll")
                )

                .andExpect(
                        jsonPath("$.data.status")
                                .value("ACTIVE")
                )

                .andExpect(
                        jsonPath("$.data.version")
                                .value(2)
                );

        verify(service).maintainMetadata(
                command,
                CORRELATION_ID
        );

        verifyNoMoreInteractions(service);
    }

    /**
     * Bank Staff authentication alone does not establish
     * active local Bank Admin authorization.
     *
     * Simulate the application service rejecting
     * insufficient local administrator authority.
     */
    @Test
    void shouldRejectBankStaffWithoutLocalAdminAuthority()
            throws Exception {

        when(service.maintainLifecycle(

                any(BankAccountMaintenanceCommand.Lifecycle.class),

                eq(CORRELATION_ID)

        )).thenThrow(
                new UnauthorizedBankAdminException(
                        "Current Bank Admin authority required"
                )
        );

        mockMvc.perform(

                        maintenanceRequest(LIFECYCLE_BODY)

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
                        jsonPath("$.data").doesNotExist()
                );

        verify(service).maintainLifecycle(

                any(BankAccountMaintenanceCommand.Lifecycle.class),

                eq(CORRELATION_ID)
        );

        verifyNoMoreInteractions(service);
    }

    /**
     * Foreign-bank and unknown accounts must not expose
     * resource ownership or existence information.
     *
     * Verifies the HTTP representation of the service's
     * bank-scoped account-not-found decision.
     */
    @Test
    void shouldConcealForeignAccount()
            throws Exception {

        when(service.maintainLifecycle(

                any(BankAccountMaintenanceCommand.Lifecycle.class),

                eq(CORRELATION_ID)

        )).thenThrow(
                new BankAccountNotFoundException(
                        "Bank account not found"
                )
        );

        mockMvc.perform(

                        maintenanceRequest(LIFECYCLE_BODY)

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                BANK_ISSUER
                                        )
                                ))
                )

                .andExpect(status().isNotFound())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("RESOURCE_NOT_FOUND")
                )

                .andExpect(
                        jsonPath("$.data").doesNotExist()
                );

        verify(service).maintainLifecycle(

                any(BankAccountMaintenanceCommand.Lifecycle.class),

                eq(CORRELATION_ID)
        );

        verifyNoMoreInteractions(service);
    }

    /**
     * Authorizing PATCH must not authorize unrestricted
     * replacement of an existing source account.
     */
    @Test
    void shouldDenySourceAccountReplacement()
            throws Exception {

        mockMvc.perform(

                        put(PATH)

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                BANK_ISSUER
                                        )
                                ))

                                .contentType(
                                        MediaType.APPLICATION_JSON
                                )

                                .content(METADATA_BODY)
                )

                .andExpect(status().isForbidden())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("ACTION_FORBIDDEN")
                );

        verifyNoInteractions(service);
    }

    /**
     * Maintenance must target one existing account.
     *
     * The collection-level PATCH route must remain
     * denied to prevent unimplemented bulk maintenance.
     */
    @Test
    void shouldDenyCollectionLevelMaintenance()
            throws Exception {

        mockMvc.perform(

                        patch(BASE_PATH)

                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                BANK_ISSUER
                                        )
                                ))

                                .contentType(
                                        MediaType.APPLICATION_JSON
                                )

                                .content(LIFECYCLE_BODY)
                )

                .andExpect(status().isForbidden())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("ACTION_FORBIDDEN")
                );

        verifyNoInteractions(service);
    }

    /**
     * The account PATCH authorization must apply only
     * to the intended individual-account endpoint.
     *
     * Unimplemented nested routes remain denied.
     */
    @Test
    void shouldDenyUnimplementedNestedMaintenanceRoute()
            throws Exception {

        mockMvc.perform(

                        patch(PATH + "/unsupported")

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

        verifyNoInteractions(service);
    }

    /**
     * Creates a valid maintenance request so that tests
     * isolate authentication and authorization behavior
     * rather than failing because of missing headers.
     */
    private MockHttpServletRequestBuilder maintenanceRequest(
            String body
    ) {

        return patch(PATH)

                .contentType(MediaType.APPLICATION_JSON)

                .header(
                        HttpHeaders.IF_MATCH,
                        "\"1\""
                )

                .header(
                        CorrelationIdFilter.HEADER_NAME,
                        CORRELATION_ID.toString()
                )

                .content(body);
    }

    /**
     * Represents a successful application-service result.
     *
     * Only safe external account attributes are included.
     */
    private BankAccountMaintenanceResult result(
            String title,
            BankAccountStatus status
    ) {

        return new BankAccountMaintenanceResult(

                ACCOUNT_ID,

                ACCOUNT_TYPE_ID,

                title,

                "7812",

                BankAccountPurpose.PAYROLL,

                "USD",

                status,

                2L
        );
    }

    /**
     * Minimal Spring MVC and Security test context.
     *
     * Import the actual production security configuration
     * and maintenance controller.
     *
     * Mock external dependencies so these tests do not
     * require PostgreSQL, Redis or Keycloak connections.
     */
    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import({

            FoundationSecurity.class,

            BankAccountMaintenanceController.class,

            BankAccountMaintenanceErrors.class

    })
    static class TestConfiguration {

        @Bean
        JsonMapper jsonMapper() {

            return JsonMapper.builder().build();
        }

        @Bean
        SessionStatusVerifier sessionStatusVerifier() {

            return mock(SessionStatusVerifier.class);
        }

        @Bean
        BankAccountMaintenanceService maintenanceService() {

            return mock(
                    BankAccountMaintenanceService.class
            );
        }
    }
}