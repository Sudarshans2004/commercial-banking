package com.commercialbanking.security;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.stream.Stream;

import static org.springframework.security.test.web.servlet.request
        .SecurityMockMvcRequestPostProcessors.jwt;

import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.request;

import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.status;

/**
 * Verifies route-level authorization for the Account
 * Product Catalog without invoking banking business logic.
 *
 * Synthetic authenticated JWTs are used deliberately.
 * Cryptographic token validation and provider session
 * enforcement are covered by separate security tests.
 */
@WebMvcTest(
        AccountTypeRouteSecurityTest.RouteProbeController.class
)
@Import({
        FoundationSecurity.class,
        AccountTypeRouteSecurityTest.RouteProbeController.class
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
class AccountTypeRouteSecurityTest {

    private static final String BANK_ISSUER =
            "https://keycloak/realms/bank-staff";

    private static final String COMPANY_ISSUER =
            "https://keycloak/realms/company";

    private static final String BASE_PATH =
            "/api/v1/bank/account-types";

    private static final String PRODUCT_PATH =
            BASE_PATH
                    + "/50000000-0000-0000-0000-000000000001";

    @Autowired
    private MockMvc mockMvc;

    // Required by the shared authentication configuration.
    // No real identity-provider calls are made in this
    // route-authorization test.
    @MockitoBean
    private SessionStatusVerifier sessionStatusVerifier;

    static Stream<Arguments> supportedRoutes() {

        return Stream.of(
                Arguments.of(
                        HttpMethod.GET,
                        BASE_PATH
                ),

                Arguments.of(
                        HttpMethod.POST,
                        BASE_PATH
                ),

                Arguments.of(
                        HttpMethod.PATCH,
                        PRODUCT_PATH
                )
        );
    }

    /**
     * An authenticated bank-staff principal must pass
     * route authorization for all three approved operations.
     */
    @ParameterizedTest
    @MethodSource("supportedRoutes")
    void permitsBankStaffRoutes(
            HttpMethod method,
            String path
    ) throws Exception {

        mockMvc.perform(
                request(method, path)
                        .with(jwt().jwt(token -> token
                                .issuer(BANK_ISSUER)
                                .subject("test-bank-admin")
                        ))
        ).andExpect(status().isNoContent());
    }

    /**
     * A valid company-realm identity must not gain
     * access to the Bank Administration API.
     */
    @ParameterizedTest
    @MethodSource("supportedRoutes")
    void rejectsCompanyRealm(
            HttpMethod method,
            String path
    ) throws Exception {

        mockMvc.perform(
                request(method, path)
                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("test-company-user")
                        ))
        ).andExpect(status().isForbidden());
    }

    /**
     * All account product operations require
     * successful authentication.
     */
    @ParameterizedTest
    @MethodSource("supportedRoutes")
    void rejectsUnauthenticatedRequests(
            HttpMethod method,
            String path
    ) throws Exception {

        mockMvc.perform(
                request(method, path)
        ).andExpect(status().isUnauthorized());
    }

    static Stream<Arguments> unsupportedRoutes() {

        return Stream.of(
                Arguments.of(
                        HttpMethod.PUT,
                        BASE_PATH
                ),

                Arguments.of(
                        HttpMethod.DELETE,
                        PRODUCT_PATH
                ),

                Arguments.of(
                        HttpMethod.GET,
                        PRODUCT_PATH
                ),

                Arguments.of(
                        HttpMethod.POST,
                        PRODUCT_PATH
                ),

                Arguments.of(
                        HttpMethod.GET,
                        "/api/v1/bank/unreleased"
                )
        );
    }

    /**
     * Even bank-staff principals must be denied when
     * an HTTP method or route has not been authorized.
     */
    @ParameterizedTest
    @MethodSource("unsupportedRoutes")
    void deniesUnsupportedRoutes(
            HttpMethod method,
            String path
    ) throws Exception {

        mockMvc.perform(
                request(method, path)
                        .with(jwt().jwt(token -> token
                                .issuer(BANK_ISSUER)
                                .subject("test-bank-admin")
                        ))
        ).andExpect(status().isForbidden());
    }

    /**
     * Defense-in-depth check: an authenticated JWT
     * principal with another issuer must fail the
     * bank-specific authorization policy.
     */
    @Test
    void rejectsUnexpectedIssuer() throws Exception {

        mockMvc.perform(
                request(HttpMethod.GET, BASE_PATH)
                        .with(jwt().jwt(token -> token
                                .issuer(
                                        "https://untrusted.example/realm"
                                )
                        ))
        ).andExpect(status().isForbidden());
    }

    /**
     * Test-only controller deliberately accepts every
     * HTTP method for the specified paths.
     *
     * This ensures that a rejected request is denied
     * by Spring Security rather than because an MVC
     * handler does not exist.
     *
     * No production business operations are executed.
     */
    @RestController
    public static class RouteProbeController {

        @RequestMapping(path = {
                BASE_PATH,
                BASE_PATH + "/{type}",
                "/api/v1/bank/unreleased"
        })
        @ResponseStatus(HttpStatus.NO_CONTENT)
        public void probe() {
        }
    }
}