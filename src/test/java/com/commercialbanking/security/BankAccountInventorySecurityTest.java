package com.commercialbanking.security;

import com.commercialbanking.account.application.BankAccountInventoryPage;
import com.commercialbanking.account.application.BankAccountInventoryQuery;
import com.commercialbanking.account.application.BankAccountInventoryService;
import com.commercialbanking.account.web.BankAccountInventoryController;
import com.commercialbanking.account.web.BankAccountInventoryErrors;
import com.commercialbanking.common.web.CorrelationIdFilter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.TestPropertySource;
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
 * Verifies A04 account inventory route authorization
 * using the actual shared FoundationSecurity configuration.
 *
 * These tests isolate HTTP route authorization.
 * Mock JWT authentication is used for realm checks.
 *
 * JWT signature validation, MFA verification and actual
 * Redis session validation are not exercised by mock JWTs.
 */
@SpringJUnitWebConfig(
        BankAccountInventorySecurityTest.TestConfiguration.class
)
@TestPropertySource(properties = {

        "app.identity.bank-staff.issuer-uri="
                + "https://identity.example/bank-staff",

        "app.identity.company.issuer-uri="
                + "https://identity.example/company",

        "app.identity.audience=commercial-banking-api",

        // Test context only: isolate route authorization
        // without starting external identity event infrastructure.
        "app.identity.events.enabled=false"
})
class BankAccountInventorySecurityTest {

    private static final String PATH =
            "/api/v1/bank/accounts";

    private static final String BANK_ISSUER =
            "https://identity.example/bank-staff";

    private static final String COMPANY_ISSUER =
            "https://identity.example/company";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private BankAccountInventoryService service;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {

        // Remove interactions from previous test executions.
        reset(service);

        /*
         * Install the actual Spring Security filter chain.
         *
         * Unlike standalone controller tests, requests now
         * pass through the shared authorization configuration.
         */
        mockMvc = MockMvcBuilders
                .webAppContextSetup(context)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
    }

    /**
     * Inventory must never be available anonymously.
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
     * Invalid bearer tokens must be rejected before
     * the inventory controller is invoked.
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
     * A successfully authenticated company identity
     * must not access Bank Administration inventory.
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
     * The exact inventory GET route must be available
     * to authenticated Bank Staff.
     *
     * Local administrator authority is independently
     * verified by the application service in production.
     */
    @Test
    void shouldPermitBankStaffInventoryGet()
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
                        jsonPath("$.page.pageSize")
                                .value(25)
                );

        verify(service).listAccounts(
                any(BankAccountInventoryQuery.class)
        );
    }

    /**
     * Authorizing inventory retrieval must not
     * authorize source account opening.
     */
    @Test
    void shouldDenySourceAccountCreation()
            throws Exception {

        mockMvc.perform(
                        post(PATH)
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
     * Source bank accounts must not be permanently deleted.
     *
     * Lifecycle maintenance is supported through PATCH,
     * but DELETE remains prohibited to preserve account
     * history, digital relationships and audit evidence.
     *
     * Related requirement: FR-025.
     */
    @Test
    void shouldDenySourceAccountDeletion()
            throws Exception {

        mockMvc.perform(
                        delete(
                                PATH + "/" + UUID.randomUUID()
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
     * Minimal Spring MVC and Security test context.
     *
     * Reuses the actual production security configuration
     * with mocked application and provider dependencies.
     *
     * No PostgreSQL, Keycloak or Redis connection is needed.
     */
    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import({
            FoundationSecurity.class,
            BankAccountInventoryController.class,
            BankAccountInventoryErrors.class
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
        BankAccountInventoryService inventoryService() {

            return mock(
                    BankAccountInventoryService.class
            );
        }
    }
}