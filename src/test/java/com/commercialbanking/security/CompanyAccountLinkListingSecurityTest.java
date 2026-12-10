package com.commercialbanking.security;

import com.commercialbanking.account.application.CompanyAccountLinkListService;
import com.commercialbanking.account.application.CompanyAccountLinkPage;
import com.commercialbanking.account.application.CompanyAccountLinkQuery;

import com.commercialbanking.account.application.CompanyAccountLinkWithdrawalService;
import com.commercialbanking.account.web.CompanyAccountLinkListController;
import com.commercialbanking.account.web.CompanyAccountLinkListErrors;
import com.commercialbanking.account.web.CompanyAccountLinkWithdrawalController;
import com.commercialbanking.account.web.CompanyAccountLinkWithdrawalErrors;

import com.commercialbanking.account.application.CompanyAccountLinkCreateCommand;
import com.commercialbanking.account.application.CompanyAccountLinkCreationService;
import com.commercialbanking.account.web.CompanyAccountLinkCreationController;
import com.commercialbanking.account.web.CompanyAccountLinkCreationErrors;
import com.commercialbanking.common.idempotency.CommandResult;
import com.commercialbanking.bank.application.CompanyNotFoundException;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;

import org.springframework.test.web.servlet.MockMvc;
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
 * Verifies the A04 company account link listing
 * endpoint using the actual FoundationSecurity
 * authorization configuration.
 *
 * Related requirements:
 * FR-005, FR-026, FR-036 and AT-036.
 *
 * Tests verify:
 * 1. Authentication requirements.
 * 2. Trusted realm authorization.
 * 3. Local authority failure mapping.
 * 4. Company visibility failure mapping.
 * 5. Deny-by-default for unimplemented operations.
 *
 * Mock JWTs isolate route authorization. Actual JWT
 * signature, MFA and Redis session validation are
 * covered separately by existing security tests.
 */
@SpringJUnitWebConfig(
        CompanyAccountLinkListingSecurityTest.TestConfiguration.class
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
class CompanyAccountLinkListingSecurityTest {

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID LINK_ID =
            UUID.randomUUID();

    private static final String PATH =
            "/api/v1/bank/companies/"
            + COMPANY_ID
            + "/links";

    private static final String ITEM_PATH =
            PATH + "/" + LINK_ID;

    private static final String BANK_ISSUER =
            "https://identity.example/bank-staff";

    private static final String COMPANY_ISSUER =
            "https://identity.example/company";

    @Autowired
    private WebApplicationContext context;

    @MockitoBean
    private CompanyAccountLinkWithdrawalService withdrawalService;
    @MockitoBean
    private CompanyAccountLinkCreationService creationService;
    @Autowired
    private CompanyAccountLinkListService service;

    private MockMvc mockMvc;

    @Value("${app.identity.bank-staff.issuer-uri}")
    private String withdrawalBankIssuer;

    @Value("${app.identity.company.issuer-uri}")
    private String withdrawalCompanyIssuer;

    private static final String CREATE_LINK_PATH =
            "/api/v1/bank/companies/"
            + "a0000000-0000-4000-8000-000000000001"
            + "/links";

    private static final String END_LINK_PATH =
            CREATE_LINK_PATH
            + "/b0000000-0000-4000-8000-000000000001";

    private static final String END_LINK_BODY = """
        {
            "status": "ENDED",
            "reason": "Verified account withdrawal"
        }
        """;
    @BeforeEach
    void setUp() {

        // Prevent interactions and stubbing from
        // previous tests affecting subsequent tests.
        reset(service);

        /*
         * Install the actual production security chain.
         *
         * Unlike standalone controller tests, these
         * requests pass through FoundationSecurity.
         */
        mockMvc = MockMvcBuilders

                .webAppContextSetup(context)

                .addFilters(new CorrelationIdFilter())

                .apply(springSecurity())

                .build();
    }

    /**
     * Anonymous callers must not retrieve commercial
     * banking account associations.
     */
    @Test
    void shouldRejectRequestWithoutAccessToken()
            throws Exception {

        mockMvc.perform(get(PATH))

                .andExpect(status().isUnauthorized())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("AUTHENTICATION_REQUIRED")
                );

        verifyNoInteractions(service);
    }

    /**
     * Malformed bearer tokens must be rejected
     * before application-service invocation.
     */
    @Test
    void shouldRejectMalformedBearerToken()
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
     * Company users must not access Bank Admin
     * account-link management endpoints.
     *
     * A valid company identity is not sufficient.
     */
    @Test
    void shouldRejectCompanyRealmAuthentication()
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
     * Authenticated Bank Staff must be permitted
     * to reach the application service through
     * the exact authorized GET route.
     *
     * Local Bank Admin authority is tested
     * independently by application-service tests.
     */
    @Test
    void shouldPermitBankStaffListing()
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

                                List.of(),

                                null,

                                25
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
                );

        verify(service).list(expectedQuery);

        verifyNoMoreInteractions(service);
    }

    /**
     * Realm authorization alone is insufficient.
     *
     * Verify that an application-level local
     * authority rejection produces HTTP 403.
     */
    @Test
    void shouldRejectBankStaffWithoutLocalAuthority()
            throws Exception {

        when(service.list(any(
                CompanyAccountLinkQuery.class
        ))).thenThrow(

                new UnauthorizedBankAdminException(
                        "Local Bank Admin authority required"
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
                );

        verify(service).list(
                any(CompanyAccountLinkQuery.class)
        );
    }

    /**
     * Unknown and foreign-bank companies must
     * receive a safe resource-not-found response.
     *
     * Actual company scope enforcement is tested
     * at the service and PostgreSQL layers.
     */
    @Test
    void shouldReturnNotFoundForInvisibleCompany()
            throws Exception {

        when(service.list(any(
                CompanyAccountLinkQuery.class
        ))).thenThrow(

                new CompanyNotFoundException(COMPANY_ID)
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

                .andExpect(status().isNotFound())

                .andExpect(
                        jsonPath("$.error.code")
                                .value("RESOURCE_NOT_FOUND")
                );

        verify(service).list(
                any(CompanyAccountLinkQuery.class)
        );
    }

    /**
     * Enabling listing must not accidentally enable
     * digital link creation.
     *
     * POST remains denied until P5.8 link creation
     * is implemented and authorized.
     */
    /**
     * Company identities cannot create bank-controlled
     * digital account associations.
     */
    @Test
    void shouldRejectCompanyRealmLinkCreation()
            throws Exception {

        mockMvc.perform(
                        post(PATH)
                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                COMPANY_ISSUER
                                        )
                                ))
                                .contentType(
                                        MediaType.APPLICATION_JSON
                                )
                                .header(
                                        "Idempotency-Key",
                                        "LINK-CREATE-001"
                                )
                                .content("{}")
                )
                .andExpect(status().isForbidden())
                .andExpect(
                        jsonPath("$.error.code")
                                .value("ACTION_FORBIDDEN")
                );

        verifyNoInteractions(creationService);
    }
    /**
     * Unimplemented item-level mutation endpoints
     * must remain protected by deny-by-default.
     *
     * Permanent deletion and replacement must not
     * become available through listing authorization.
     */
    @ParameterizedTest
    @ValueSource(strings = {"PUT", "DELETE"})
    void shouldDenyUnimplementedLinkMutations(
            String method
    ) throws Exception {

        mockMvc.perform(

                        request(
                                HttpMethod.valueOf(method),
                                ITEM_PATH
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

        verifyNoInteractions(service);
    }

    /**
     * The authorized collection GET matcher must
     * not implicitly authorize nested item routes.
     */
    @Test
    void shouldDenyUnimplementedLinkDetailRoute()
            throws Exception {

        mockMvc.perform(

                        get(ITEM_PATH)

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
     * Minimal MVC and security test configuration.
     *
     * Reuse production security and web components
     * while mocking the application service and
     * external session verification dependency.
     *
     * No external PostgreSQL, Keycloak or Redis
     * connections are required for these tests.
     */
    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import({

            FoundationSecurity.class,

            CompanyAccountLinkListController.class,
            CompanyAccountLinkListErrors.class,

            CompanyAccountLinkWithdrawalController.class,
            CompanyAccountLinkWithdrawalErrors.class,

            // Register the newly authorized POST endpoint.
            CompanyAccountLinkCreationController.class,
            CompanyAccountLinkCreationErrors.class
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
        CompanyAccountLinkListService linkListService() {

            return mock(CompanyAccountLinkListService.class);
        }
    }
    @Test
    void shouldRejectUnauthenticatedLinkWithdrawal()
            throws Exception {

        mockMvc.perform(
                patch(END_LINK_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"1\"")
                        .content(END_LINK_BODY)
        ).andExpect(status().isUnauthorized());

        verifyNoInteractions(withdrawalService);
    }
    @Test
    void shouldRejectCompanyRealmLinkWithdrawal()
            throws Exception {

        mockMvc.perform(
                patch(END_LINK_PATH)
                        .with(jwt().jwt(token -> token
                                .issuer(withdrawalCompanyIssuer)
                                .subject("company-user")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"1\"")
                        .content(END_LINK_BODY)
        ).andExpect(status().isForbidden());

        verifyNoInteractions(withdrawalService);
    }
    @Test
    void shouldPermitBankStaffToReachWithdrawalController()
            throws Exception {

        /*
         * Deliberately omit If-Match.
         *
         * HTTP 428 proves that the authenticated request
         * passed route security and reached HTTP validation.
         * No business mutation should occur.
         */
        mockMvc.perform(
                patch(END_LINK_PATH)
                        .with(jwt().jwt(token -> token
                                .issuer(withdrawalBankIssuer)
                                .subject("bank-admin")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(END_LINK_BODY)
        ).andExpect(status().is(428));

        verifyNoInteractions(withdrawalService);
    }
    /**
     * Anonymous callers cannot create digital account links.
     */
    @Test
    void shouldRejectUnauthenticatedLinkCreation()
            throws Exception {

        mockMvc.perform(
                        post(PATH)
                                .contentType(
                                        MediaType.APPLICATION_JSON
                                )
                                .header(
                                        "Idempotency-Key",
                                        "LINK-CREATE-001"
                                )
                                .content("{}")
                )
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(creationService);
    }

    /**
     * Verifies that bank-staff authorization permits
     * a correctly formed request to reach the service.
     */
    @Test
    void shouldPermitBankStaffLinkCreation()
            throws Exception {

        UUID accountId = UUID.randomUUID();

        UUID correlationId = UUID.randomUUID();

        String reason =
                "Verified company account ownership";

        String key = "LINK-CREATE-001";

        var command = new CompanyAccountLinkCreateCommand(
                COMPANY_ID,
                accountId,
                reason
        );

        when(creationService.create(
                command,
                key,
                correlationId
        )).thenReturn(
                new CommandResult(
                        LINK_ID.toString(),
                        201
                )
        );

        String body = """
            {
                "accountId": "%s",
                "reason": "%s"
            }
            """.formatted(accountId, reason);

        mockMvc.perform(
                        post(PATH)
                                .with(jwt().jwt(token ->
                                        token.claim(
                                                "iss",
                                                BANK_ISSUER
                                        )
                                ))
                                .contentType(
                                        MediaType.APPLICATION_JSON
                                )
                                .header("Idempotency-Key", key)
                                .header(
                                        CorrelationIdFilter.HEADER_NAME,
                                        correlationId.toString()
                                )
                                .content(body)
                )
                .andExpect(status().isCreated())
                .andExpect(
                        jsonPath("$.data.id")
                                .value(LINK_ID.toString())
                )
                .andExpect(
                        jsonPath("$.data.status")
                                .value("LINKED")
                )
                .andExpect(
                        header().string("ETag", "\"1\"")
                );

        verify(creationService).create(
                command,
                key,
                correlationId
        );
    }
}
