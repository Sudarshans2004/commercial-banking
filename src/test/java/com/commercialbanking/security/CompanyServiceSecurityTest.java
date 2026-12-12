package com.commercialbanking.security;

import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.application.CompanyServicePage;
import com.commercialbanking.bankingservice.application.CompanyServiceListingService;
import com.commercialbanking.bankingservice.application.CompanyServiceCreationService;
import com.commercialbanking.bankingservice.application.CompanyServiceCreationResult;
import com.commercialbanking.bankingservice.application.CompanyServiceMaintenanceService;
import com.commercialbanking.bankingservice.application.CompanyServiceMaintenanceResult;

import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;
import com.commercialbanking.bankingservice.domain.policy.CompanyServicePolicyException;

import com.commercialbanking.bankingservice.web.CompanyServiceController;
import com.commercialbanking.bankingservice.web.CompanyServiceErrors;
import com.commercialbanking.bankingservice.web.CompanyServiceMutationController;
import com.commercialbanking.bankingservice.web.CompanyServiceMutationErrors;

import com.commercialbanking.common.web.CorrelationIdFilter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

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
 * A05 company service HTTP authorization tests.
 *
 * FR-036: Bank and company isolation.
 * FR-037: Conditional resource versions.
 * FR-040: Authenticated access boundaries.
 *
 * Uses the actual FoundationSecurity filter chain,
 * production controllers and centralized error handlers.
 *
 * JWT identities and application services are mocked
 * to isolate HTTP authorization from external infrastructure.
 */
@SpringJUnitWebConfig(
        CompanyServiceSecurityTest.TestConfiguration.class
)
@TestPropertySource(properties = {

        "app.identity.bank-staff.issuer-uri=https://identity.example/bank-staff",

        "app.identity.company.issuer-uri=https://identity.example/company",

        "app.identity.audience=commercial-banking-api",

        "app.identity.events.enabled=false"

})
class CompanyServiceSecurityTest {

    private static final String BANK_ISSUER =
            "https://identity.example/bank-staff";

    private static final String COMPANY_ISSUER =
            "https://identity.example/company";

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID PROVISIONING_ID =
            UUID.randomUUID();

    private static final String CORRELATION_ID =
            UUID.randomUUID().toString();

    private static final String KEY =
            "company-service-security-test-001";

    private static final String REASON =
            "Approved company service maintenance";

    private static final String COLLECTION_URL =
            "/api/v1/bank/companies/"
                    + COMPANY_ID
                    + "/services";

    private static final String ITEM_URL =
            COLLECTION_URL + "/" + PROVISIONING_ID;

    private enum Operation {

        LIST,

        CREATE,

        MAINTAIN
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CompanyServiceListingService listingService;

    @Autowired
    private CompanyServiceCreationService creationService;

    @Autowired
    private CompanyServiceMaintenanceService maintenanceService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {

        // Isolate mock interactions between test executions.
        reset(
                listingService,
                creationService,
                maintenanceService
        );

        /*
         * Use the actual application security filter chain.
         *
         * Do not disable filters or replace the production
         * authorization rules with test-only matchers.
         */
        mvc = MockMvcBuilders
                .webAppContextSetup(context)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
    }

    private String creationBody() {

        return """
                {
                    "serviceId": "%s",
                    "reason": "%s"
                }
                """.formatted(SERVICE_ID, REASON);
    }

    private String maintenanceBody() {

        return """
                {
                    "status": "SUSPENDED",
                    "reason": "%s"
                }
                """.formatted(REASON);
    }

    /**
     * Build a syntactically valid request so negative
     * authorization tests fail at the security boundary,
     * not because of missing request data.
     */
    private MockHttpServletRequestBuilder requestFor(
            Operation operation
    ) {

        MockHttpServletRequestBuilder request =
                switch (operation) {

                    case LIST ->
                            get(COLLECTION_URL);

                    case CREATE ->
                            post(COLLECTION_URL)
                                    .contentType(
                                            MediaType.APPLICATION_JSON
                                    )
                                    .header("Idempotency-Key", KEY)
                                    .content(creationBody());

                    case MAINTAIN ->
                            patch(ITEM_URL)
                                    .contentType(
                                            MediaType.APPLICATION_JSON
                                    )
                                    .header("If-Match", "\"1\"")
                                    .content(maintenanceBody());
                };

        return request.header(
                "X-Correlation-ID",
                CORRELATION_ID
        );
    }

    /**
     * Anonymous requests must be rejected before
     * any application service is invoked.
     */
    @ParameterizedTest
    @EnumSource(Operation.class)
    void shouldRejectAnonymousRequests(
            Operation operation
    ) throws Exception {

        mvc.perform(requestFor(operation))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"));

        verifyNoInteractions(
                listingService,
                creationService,
                maintenanceService
        );
    }

    /**
     * An authenticated company identity cannot
     * administer bank-controlled provisioning.
     */
    @ParameterizedTest
    @EnumSource(Operation.class)
    void shouldRejectCompanyRealmRequests(
            Operation operation
    ) throws Exception {

        mvc.perform(
                        requestFor(operation)
                                .with(jwt().jwt(token -> token
                                        .issuer(COMPANY_ISSUER)
                                        .subject("company-user")
                                ))
                )
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"));

        verifyNoInteractions(
                listingService,
                creationService,
                maintenanceService
        );
    }

    /**
     * Bank-realm authentication is necessary but does
     * not replace current local administrator authority.
     */
    @ParameterizedTest
    @EnumSource(Operation.class)
    void shouldRejectMissingLocalBankAuthority(
            Operation operation
    ) throws Exception {

        var failure = new UnauthorizedBankAdminException(
                "Bank Admin authority required"
        );

        switch (operation) {

            case LIST ->
                    when(listingService.listServices(
                            eq(COMPANY_ID),
                            isNull(),
                            isNull(),
                            isNull()
                    )).thenThrow(failure);

            case CREATE ->
                    when(creationService.create(
                            eq(COMPANY_ID),
                            any(),
                            eq(KEY),
                            any()
                    )).thenThrow(failure);

            case MAINTAIN ->
                    when(maintenanceService.maintain(
                            eq(COMPANY_ID),
                            eq(PROVISIONING_ID),
                            any(),
                            eq(1L),
                            any()
                    )).thenThrow(failure);
        }

        mvc.perform(
                        requestFor(operation)
                                .with(jwt().jwt(token -> token
                                        .issuer(BANK_ISSUER)
                                        .subject("unbound-bank-user")
                                ))
                )
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"));

        // Verify that the local authorization boundary
        // was actually reached.
        switch (operation) {

            case LIST ->
                    verify(listingService).listServices(
                            eq(COMPANY_ID),
                            isNull(),
                            isNull(),
                            isNull()
                    );

            case CREATE ->
                    verify(creationService).create(
                            eq(COMPANY_ID),
                            any(),
                            eq(KEY),
                            any()
                    );

            case MAINTAIN ->
                    verify(maintenanceService).maintain(
                            eq(COMPANY_ID),
                            eq(PROVISIONING_ID),
                            any(),
                            eq(1L),
                            any()
                    );
        }
    }

    /**
     * Valid bank-realm requests must reach the
     * existing company service listing controller.
     */
    @Test
    void shouldAllowBankStaffListing() throws Exception {

        when(listingService.listServices(
                COMPANY_ID,
                null,
                null,
                null
        )).thenReturn(
                new CompanyServicePage(
                        List.of(),
                        null,
                        25
                )
        );

        mvc.perform(
                        requestFor(Operation.LIST)
                                .with(jwt().jwt(token -> token
                                        .issuer(BANK_ISSUER)
                                        .subject("bank-admin")
                                ))
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.page.pageSize").value(25))
                .andExpect(header().string(
                        "Cache-Control",
                        "no-store"
                ));

        verify(listingService).listServices(
                COMPANY_ID,
                null,
                null,
                null
        );

        verifyNoInteractions(
                creationService,
                maintenanceService
        );
    }

    /**
     * A valid POST must reach the real controller and
     * return the original provisioning representation.
     */
    @Test
    void shouldAllowBankStaffCreation() throws Exception {

        when(creationService.create(
                eq(COMPANY_ID),
                any(),
                eq(KEY),
                any()
        )).thenReturn(
                CompanyServiceCreationResult.created(
                        PROVISIONING_ID,
                        COMPANY_ID,
                        SERVICE_ID
                )
        );

        mvc.perform(
                        requestFor(Operation.CREATE)
                                .with(jwt().jwt(token -> token
                                        .issuer(BANK_ISSUER)
                                        .subject("bank-admin")
                                ))
                )
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(header().string("Location", ITEM_URL))
                .andExpect(jsonPath("$.data.id")
                        .value(PROVISIONING_ID.toString()))
                .andExpect(jsonPath("$.data.status")
                        .value("ENABLED"))
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.epoch").value(1));

        verify(creationService).create(
                eq(COMPANY_ID),
                any(),
                eq(KEY),
                eq(UUID.fromString(CORRELATION_ID))
        );

        verifyNoInteractions(
                listingService,
                maintenanceService
        );
    }

    /**
     * A valid PATCH must reach the actual maintenance
     * controller with the expected resource version.
     */
    @Test
    void shouldAllowBankStaffMaintenance() throws Exception {

        when(maintenanceService.maintain(
                eq(COMPANY_ID),
                eq(PROVISIONING_ID),
                any(),
                eq(1L),
                any()
        )).thenReturn(
                new CompanyServiceMaintenanceResult(
                        PROVISIONING_ID,
                        COMPANY_ID,
                        SERVICE_ID,
                        CompanyServiceStatus.SUSPENDED,
                        2L,
                        2L
                )
        );

        mvc.perform(
                        requestFor(Operation.MAINTAIN)
                                .with(jwt().jwt(token -> token
                                        .issuer(BANK_ISSUER)
                                        .subject("bank-admin")
                                ))
                )
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.data.status")
                        .value("SUSPENDED"))
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.epoch").value(2));

        verify(maintenanceService).maintain(
                eq(COMPANY_ID),
                eq(PROVISIONING_ID),
                any(),
                eq(1L),
                eq(UUID.fromString(CORRELATION_ID))
        );

        verifyNoInteractions(
                listingService,
                creationService
        );
    }

    /**
     * Invalid bearer tokens must fail before
     * application service execution.
     */
    @ParameterizedTest
    @EnumSource(Operation.class)
    void shouldRejectInvalidBearerTokens(
            Operation operation
    ) throws Exception {

        mvc.perform(
                        requestFor(operation)
                                .header(
                                        "Authorization",
                                        "Bearer not-a-valid-jwt"
                                )
                )
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(
                listingService,
                creationService,
                maintenanceService
        );
    }

    /**
     * Foreign and missing resources must produce the
     * same public resource-not-found response.
     */
    @ParameterizedTest
    @EnumSource(Operation.class)
    void shouldConcealUnavailableResources(
            Operation operation
    ) throws Exception {

        var failure = new CompanyServicePolicyException(
                CompanyServicePolicyException
                        .Reason.RESOURCE_NOT_FOUND
        );

        switch (operation) {

            case LIST ->
                    when(listingService.listServices(
                            eq(COMPANY_ID),
                            isNull(),
                            isNull(),
                            isNull()
                    )).thenThrow(failure);

            case CREATE ->
                    when(creationService.create(
                            eq(COMPANY_ID),
                            any(),
                            eq(KEY),
                            any()
                    )).thenThrow(failure);

            case MAINTAIN ->
                    when(maintenanceService.maintain(
                            eq(COMPANY_ID),
                            eq(PROVISIONING_ID),
                            any(),
                            eq(1L),
                            any()
                    )).thenThrow(failure);
        }

        mvc.perform(
                        requestFor(operation)
                                .with(jwt().jwt(token -> token
                                        .issuer(BANK_ISSUER)
                                        .subject("bank-admin")
                                ))
                )
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code")
                        .value("RESOURCE_NOT_FOUND"));
    }

    /**
     * FR-037:
     * Even an authenticated Bank Admin must supply
     * the required optimistic resource version.
     */
    @Test
    void shouldRejectMaintenanceWithoutIfMatch()
            throws Exception {

        mvc.perform(
                        patch(ITEM_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(maintenanceBody())
                                .with(jwt().jwt(token -> token
                                        .issuer(BANK_ISSUER)
                                ))
                )
                .andExpect(status().is(428));

        verifyNoInteractions(
                listingService,
                creationService,
                maintenanceService
        );
    }

    /**
     * FR-041:
     * Authenticated creation requests still require
     * a valid client-supplied idempotency key.
     */
    @Test
    void shouldRejectCreationWithoutIdempotencyKey()
            throws Exception {

        mvc.perform(
                        post(COLLECTION_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(creationBody())
                                .with(jwt().jwt(token -> token
                                        .issuer(BANK_ISSUER)
                                ))
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(
                listingService,
                creationService,
                maintenanceService
        );
    }

    /**
     * Security-sensitive attributes must not
     * be accepted from external request bodies.
     */
    @Test
    void shouldRejectProtectedCreationFields()
            throws Exception {

        mvc.perform(
                        post(COLLECTION_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("Idempotency-Key", KEY)
                                .content("""
                                {
                                    "serviceId": "%s",
                                    "reason": "%s",
                                    "bankId": "%s"
                                }
                                """.formatted(
                                        SERVICE_ID,
                                        REASON,
                                        UUID.randomUUID()
                                ))
                                .with(jwt().jwt(token -> token
                                        .issuer(BANK_ISSUER)
                                ))
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(
                listingService,
                creationService,
                maintenanceService
        );
    }

    @Test
    void shouldRejectProtectedMaintenanceFields()
            throws Exception {

        mvc.perform(
                        patch(ITEM_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("If-Match", "\"1\"")
                                .content("""
                                {
                                    "status": "SUSPENDED",
                                    "reason": "Approved suspension",
                                    "epoch": 99
                                }
                                """)
                                .with(jwt().jwt(token -> token
                                        .issuer(BANK_ISSUER)
                                ))
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(
                listingService,
                creationService,
                maintenanceService
        );
    }

    /**
     * Unsupported HTTP operations remain denied,
     * including physical deletion of provisioning history.
     */
    @Test
    void shouldRejectProvisioningDeletion()
            throws Exception {

        mvc.perform(
                        delete(ITEM_URL)
                                .with(jwt().jwt(token -> token
                                        .issuer(BANK_ISSUER)
                                ))
                )
                .andExpect(status().isForbidden());

        verifyNoInteractions(
                listingService,
                creationService,
                maintenanceService
        );
    }

    @Test
    void shouldRejectUnsupportedProvisioningPut()
            throws Exception {

        mvc.perform(
                        put(ITEM_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(maintenanceBody())
                                .with(jwt().jwt(token -> token
                                        .issuer(BANK_ISSUER)
                                ))
                )
                .andExpect(status().isForbidden());

        verifyNoInteractions(
                listingService,
                creationService,
                maintenanceService
        );
    }

    @Test
    void shouldRejectCollectionPatch()
            throws Exception {

        mvc.perform(
                        patch(COLLECTION_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("If-Match", "\"1\"")
                                .content(maintenanceBody())
                                .with(jwt().jwt(token -> token
                                        .issuer(BANK_ISSUER)
                                ))
                )
                .andExpect(status().isForbidden());

        verifyNoInteractions(
                listingService,
                creationService,
                maintenanceService
        );
    }

    @Test
    void shouldRejectUnimplementedItemGet()
            throws Exception {

        mvc.perform(
                        get(ITEM_URL)
                                .with(jwt().jwt(token -> token
                                        .issuer(BANK_ISSUER)
                                ))
                )
                .andExpect(status().isForbidden());

        verifyNoInteractions(
                listingService,
                creationService,
                maintenanceService
        );
    }

    /**
     * Import actual production security and HTTP
     * components without starting PostgreSQL,
     * Keycloak or Redis for this isolated test suite.
     */
    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({

            FoundationSecurity.class,

            CompanyServiceController.class,
            CompanyServiceErrors.class,

            CompanyServiceMutationController.class,
            CompanyServiceMutationErrors.class
    })
    static class TestConfiguration {

        @Bean
        CompanyServiceListingService listingService() {

            return mock(
                    CompanyServiceListingService.class
            );
        }

        @Bean
        CompanyServiceCreationService creationService() {

            return mock(
                    CompanyServiceCreationService.class
            );
        }

        @Bean
        CompanyServiceMaintenanceService maintenanceService() {

            return mock(
                    CompanyServiceMaintenanceService.class
            );
        }

        @Bean
        SessionStatusVerifier sessionStatusVerifier() {

            return mock(SessionStatusVerifier.class);
        }

        @Bean
        JsonMapper jsonMapper() {

            return JsonMapper.builder().build();
        }
    }
}