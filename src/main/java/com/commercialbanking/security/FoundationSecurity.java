package com.commercialbanking.security;

import com.commercialbanking.common.web.ApiErrorResponseWriter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import org.springframework.http.HttpMethod;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;

import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;

import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtIssuerAuthenticationManagerResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;

import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.authentication.AuthenticationEntryPointFailureHandler;

import tools.jackson.databind.json.JsonMapper;
import com.commercialbanking.security.session.application.SessionValidationService;

import org.springframework.beans.factory.ObjectProvider;

import java.util.Optional;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared security configuration for the Commercial Banking application.
 *
 * Responsibilities:
 * - Trusted identity provider validation.
 * - JWT signature, issuer, audience and MFA validation.
 * - Session status enforcement.
 * - Realm-specific route authorization.
 * - Standard security error responses.
 * - Deny-by-default security.
 */
@Configuration(proxyBeanMethods = false)
public class FoundationSecurity {
    /**
     * Controls whether company user profile maintenance is enabled.
     *
     * Disabled by default until authorization, concurrency,
     * audit rollback and runtime session checks are verified.
     */
    @Value("${app.company.profile-patch-enabled:false}")
    private boolean profilePatchEnabled;


    // Both banking authentication and logout reuse the same
// JWT decoder and its underlying signing-key cache.
    private final Map<JwtManagerKey, AuthenticationManager>
            jwtOnlyManagers = new ConcurrentHashMap<>();

    private record JwtManagerKey(
            String issuer,
            String audience
    ) {
    }

    /**
     * Serializes security errors using the shared API error contract.
     */
    @Bean
    ApiErrorResponseWriter apiErrorResponseWriter(
            JsonMapper jsonMapper
    ) {

        return new ApiErrorResponseWriter(jsonMapper);
    }

    /**
     * Handles missing or invalid authentication and supported
     * authentication dependency failures.
     */
    @Bean
    SecurityAuthenticationEntryPoint securityAuthenticationEntryPoint(
            ApiErrorResponseWriter responseWriter
    ) {

        return new SecurityAuthenticationEntryPoint(
                responseWriter
        );
    }

    /**
     * Handles requests from authenticated callers who do not
     * have the required access.
     */
    @Bean
    SecurityAccessDeniedHandler securityAccessDeniedHandler(
            ApiErrorResponseWriter responseWriter
    ) {

        return new SecurityAccessDeniedHandler(
                responseWriter
        );
    }

    /**
     * Creates authentication managers only for configured
     * trusted identity providers.
     *
     * Tokens issued by unknown realms, including the Keycloak
     * master realm, must not be accepted.
     */
    @Bean
    JwtIssuerAuthenticationManagerResolver trustedIssuers(
            @Value("${app.identity.bank-staff.issuer-uri}")
            String bankIssuer,

            @Value("${app.identity.company.issuer-uri}")
            String companyIssuer,

            @Value("${app.identity.audience}")
            String audience,

            SessionStatusVerifier sessionStatusVerifier,

            @Value("${app.identity.events.enabled:false}")
            boolean sessionIntegrationEnabled,

            ObjectProvider<SessionValidationService>
                    sessionValidationProvider
    ) {
        // Redis validation is mandatory when session integration
        // is enabled.
        //
        // If the required bean is missing, fail application startup
        // instead of silently bypassing Redis session enforcement.
        Optional<SessionValidationService> sessionValidationService =
                sessionIntegrationEnabled
                        ? Optional.of(
                        sessionValidationProvider.getObject()
                )
                        : Optional.empty();

        Set<String> allowedIssuers =
                Set.of(bankIssuer, companyIssuer);

        // Reuse authentication managers for trusted issuers
        // instead of constructing a new decoder per request.
        Map<String, AuthenticationManager> authenticationManagers =
                new ConcurrentHashMap<>();

        return new JwtIssuerAuthenticationManagerResolver(
                issuer -> {

                    // Never discover or trust an identity
                    // provider supplied by an unknown token.
                    if (!allowedIssuers.contains(issuer)) {
                        return null;
                    }

                    return authenticationManagers.computeIfAbsent(
                            issuer,
                            trustedIssuer ->
                                    createAuthenticationManager(
                                            trustedIssuer,
                                            audience,
                                            sessionStatusVerifier,
                                            sessionValidationService
                                    )
                    );
                }
        );
    }

    /**
     * Builds an authentication manager for a trusted issuer.
     *
     * JWT validation must succeed before the provider's
     * session status is verified.
     */
    private AuthenticationManager createAuthenticationManager(
            String issuer,
            String audience,
            SessionStatusVerifier sessionStatusVerifier,
            Optional<SessionValidationService> sessionValidationService
    ) {

        // Preserve Developer 2's session enforcement.
        // A cryptographically valid JWT alone is insufficient
        // when the associated session is no longer valid.
        // Normal banking requests must pass JWT validation
        // followed by provider and Redis session validation.
        return new SessionAwareAuthenticationManager(
                jwtOnlyAuthenticationManager(issuer, audience),
                sessionStatusVerifier,
                sessionValidationService
        );
    }
    /**
     * Creates or reuses JWT authentication for a trusted issuer.
     *
     * Normal banking requests additionally enforce session state.
     * Logout requests reuse JWT authentication without requiring
     * the session to remain active.
     */
    private AuthenticationManager jwtOnlyAuthenticationManager(
            String issuer,
            String audience
    ) {

        return jwtOnlyManagers.computeIfAbsent(
                new JwtManagerKey(issuer, audience),
                key -> {

                    NimbusJwtDecoder decoder = NimbusJwtDecoder
                            .withIssuerLocation(key.issuer())
                            .build();

                    // Preserve all existing JWT security requirements.
                    decoder.setJwtValidator(
                            new DelegatingOAuth2TokenValidator<>(
                                    JwtValidators.createDefaultWithIssuer(
                                            key.issuer()
                                    ),
                                    new JwtAudienceValidator(
                                            key.audience()
                                    ),
                                    new JwtMfaValidator()
                            )
                    );

                    JwtAuthenticationProvider provider =
                            new JwtAuthenticationProvider(decoder);

                    return provider::authenticate;
                }
        );
    }
    /**
     * Dedicated security chain for trusted identity-provider
     * event communication.
     *
     * Authentication is performed through HMAC verification
     * inside IdentitySessionEventController.
     */
    @Bean
    @Order(1)
    @ConditionalOnProperty(
            prefix = "app.identity.events",
            name = "enabled",
            havingValue = "true"
    )
    SecurityFilterChain identityEventSecurityFilterChain(
            HttpSecurity http
    ) throws Exception {

        http
                // Match only the exact internal POST endpoint.
                // Do not expose other internal or banking APIs.
                .securityMatcher(request ->
                        "POST".equals(request.getMethod())
                                && "/internal/identity/session-events"
                                .equals(request.getRequestURI())
                                && request.getQueryString() == null
                )

                // Server-to-server requests do not use browser
                // cookies or CSRF tokens.
                //
                // This applies only to this dedicated chain.
                .csrf(AbstractHttpConfigurer::disable)

                // Never establish an HTTP session for
                // identity-provider event communication.
                .sessionManagement(session ->
                        session.sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        )
                )

                // Internal event requests must not trigger
                // interactive authentication mechanisms.
                .formLogin(AbstractHttpConfigurer::disable)

                .httpBasic(AbstractHttpConfigurer::disable)

                .logout(AbstractHttpConfigurer::disable)

                .requestCache(AbstractHttpConfigurer::disable)

                // Allow the request to reach the HMAC receiver.
                // The controller must authenticate the signature
                // before accepting or processing the event.
                .authorizeHttpRequests(authorize ->
                        authorize.anyRequest().permitAll()
                );

        return http.build();
    }
    /**
     * Dedicated authentication chain for session termination.
     *
     * A revoked or inactive session may request its own
     * termination again, but cannot access banking resources.
     */
    @Bean
    @Order(2)
    @ConditionalOnProperty(
            prefix = "app.identity.events",
            name = "enabled",
            havingValue = "true"
    )
    SecurityFilterChain sessionLogoutSecurityFilterChain(
            HttpSecurity http,

            @Value("${app.identity.bank-staff.issuer-uri}")
            String bankIssuer,

            @Value("${app.identity.company.issuer-uri}")
            String companyIssuer,

            @Value("${app.identity.audience}")
            String audience,

            SecurityAuthenticationEntryPoint authenticationEntryPoint,

            SecurityAccessDeniedHandler accessDeniedHandler

    ) throws Exception {

        Set<String> allowedIssuers =
                Set.of(bankIssuer, companyIssuer);

        // Trust only the two configured identity realms.
        //
        // Do not perform active-session verification here,
        // because logout must support already revoked sessions.
        var logoutResolver =
                new JwtIssuerAuthenticationManagerResolver(
                        issuer -> allowedIssuers.contains(issuer)
                                ? jwtOnlyAuthenticationManager(
                                issuer,
                                audience
                        )
                                : null
                );

        return http

                // This exception applies exclusively to logout.
                // No banking or administration API is included.
                .securityMatcher(request ->
                        "DELETE".equals(request.getMethod())
                                && "/api/v1/auth/session"
                                .equals(request.getRequestURI())
                )

                .csrf(AbstractHttpConfigurer::disable)

                .sessionManagement(session ->
                        session.sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        )
                )

                .formLogin(AbstractHttpConfigurer::disable)

                .httpBasic(AbstractHttpConfigurer::disable)

                .logout(AbstractHttpConfigurer::disable)

                .requestCache(AbstractHttpConfigurer::disable)

                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(
                                authenticationEntryPoint
                        )
                        .accessDeniedHandler(
                                accessDeniedHandler
                        )
                )

                .oauth2ResourceServer(resourceServer ->
                        resourceServer

                                .authenticationManagerResolver(
                                        logoutResolver
                                )

                                .authenticationEntryPoint(
                                        authenticationEntryPoint
                                )

                                .accessDeniedHandler(
                                        accessDeniedHandler
                                )

                                // Preserve the existing centralized
                                // authentication failure handling.
                                .withObjectPostProcessor(
                                        new ObjectPostProcessor<
                                                BearerTokenAuthenticationFilter>() {

                                            @Override
                                            public <O extends
                                                    BearerTokenAuthenticationFilter>
                                            O postProcess(O filter) {

                                                var failureHandler =
                                                        new AuthenticationEntryPointFailureHandler(
                                                                authenticationEntryPoint
                                                        );

                                                failureHandler
                                                        .setRethrowAuthenticationServiceException(
                                                                false
                                                        );

                                                filter.setAuthenticationFailureHandler(
                                                        failureHandler
                                                );

                                                return filter;
                                            }
                                        }
                                )
                )

                // A cryptographically authenticated JWT
                // is still mandatory for logout.
                .authorizeHttpRequests(authorize ->
                        authorize.anyRequest().authenticated()
                )

                .build();
    }

    /**
     * Configures stateless authentication, session enforcement,
     * shared security errors and realm-specific authorization.
     *
     * Unrecognized API routes remain denied by default.
     */
    @Bean
    SecurityFilterChain foundationEndpoints(

            HttpSecurity http,

            JwtIssuerAuthenticationManagerResolver trustedIssuers,

            SecurityAuthenticationEntryPoint authenticationEntryPoint,

            SecurityAccessDeniedHandler accessDeniedHandler,

// Configured issuer for bank staff identities.
            @Value("${app.identity.bank-staff.issuer-uri}")
            String bankIssuer,

// Configured issuer for company identities.
            @Value("${app.identity.company.issuer-uri}")
            String companyIssuer

    ) throws Exception {

        /*
         * Shared Bank Administration route authorization.
         *
         * IMPORTANT:
         * Declare this variable inside foundationEndpoints(),
         * not inside the BearerTokenAuthenticationFilter's
         * postProcess() method.
         *
         * Realm membership alone does not establish local
         * Bank Admin authority. Application services must
         * still validate administrator status and bank scope.
         */
        AuthorizationManager<RequestAuthorizationContext>
                bankStaffOnly = (authentication, context) -> {

            var currentAuthentication =
                    authentication.get();

            boolean bankStaffToken =
                    currentAuthentication
                            instanceof JwtAuthenticationToken jwt

                            && jwt.isAuthenticated()

                            && bankIssuer.equals(
                            String.valueOf(
                                    jwt.getToken().getIssuer()
                            )
                    );

            return new AuthorizationDecision(
                    bankStaffToken
            );
        };
        /*
         * Company Administration route authorization.
         *
         * Realm membership alone does not establish
         * Company Administrator authority.
         *
         * Application services must independently verify
         * administrator permissions and company scope.
         */
        AuthorizationManager<RequestAuthorizationContext>
                companyOnly = (authentication, context) -> {

            // Retrieve the authenticated identity from Spring Security.
            var currentAuthentication = authentication.get();

            // Verify that the caller has an authenticated JWT
            // issued by the configured company identity provider.
            boolean companyToken =
                    currentAuthentication
                            instanceof JwtAuthenticationToken jwt

                            && jwt.isAuthenticated()

                            && jwt.getToken().getIssuer() != null

                            && companyIssuer.equals(
                            jwt.getToken()
                                    .getIssuer()
                                    .toString()
                    );

            // Grant or deny route-level access.
            return new AuthorizationDecision(companyToken);
        };

        return http

                // This API uses bearer-token authentication
                // rather than cookie-based authentication.
                .csrf(csrf -> csrf.disable())

                // Spring Security must not create or use
                // an HTTP session to store authentication.
                .sessionManagement(session -> session
                        .sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        )
                )

                // Use the shared security error response contract.
                .exceptionHandling(exceptions -> exceptions

                        .authenticationEntryPoint(
                                authenticationEntryPoint
                        )

                        .accessDeniedHandler(
                                accessDeniedHandler
                        )
                )

                // Configure authentication for both trusted
                // identity provider realms.
                .oauth2ResourceServer(resourceServer -> resourceServer

                        .authenticationManagerResolver(
                                trustedIssuers
                        )

                        .authenticationEntryPoint(
                                authenticationEntryPoint
                        )

                        .accessDeniedHandler(
                                accessDeniedHandler
                        )

                        /*
                         * Preserve Developer 2's authentication
                         * failure handling.
                         *
                         * Authentication dependency failures
                         * must reach the shared error handler
                         * instead of being rethrown by the filter.
                         */
                        .withObjectPostProcessor(

                                new ObjectPostProcessor<
                                        BearerTokenAuthenticationFilter>() {

                                    @Override
                                    public <
                                            O extends
                                                    BearerTokenAuthenticationFilter
                                            >
                                    O postProcess(O filter) {

                                        AuthenticationEntryPointFailureHandler
                                                failureHandler =
                                                new AuthenticationEntryPointFailureHandler(
                                                        authenticationEntryPoint
                                                );

                                        failureHandler
                                                .setRethrowAuthenticationServiceException(
                                                        false
                                                );

                                        filter.setAuthenticationFailureHandler(
                                                failureHandler
                                        );

                                        return filter;
                                    }
                                }
                        )
                )

                .authorizeHttpRequests(access -> access

                        // ==================================================
                        // PUBLIC INFRASTRUCTURE ENDPOINTS
                        // ==================================================

                        .requestMatchers(
                                "/actuator/health",
                                "/actuator/health/liveness",
                                "/actuator/health/readiness"
                        ).permitAll()


                        // ==================================================
                        // A01: AUTHENTICATION AND SESSION MANAGEMENT
                        // ==================================================

                        /*
                         * Both trusted identity realms may terminate
                         * their own authenticated session.
                         */
                        .requestMatchers(
                                HttpMethod.DELETE,
                                "/api/v1/auth/session"
                        ).authenticated()


                        // ==================================================
                        // LEGACY BANK ADMINISTRATION
                        // ==================================================

                        /*
                         * Preserve existing Bank Administration endpoints
                         * until migration to the versioned API is completed.
                         *
                         * Existing endpoints include bank profile retrieval
                         * and company registration.
                         */
                        .requestMatchers(
                                "/api/bank/**"
                        ).access(bankStaffOnly)


                        // ==================================================
                        // A02: ACCOUNT PRODUCT MANAGEMENT
                        // ==================================================

                        // List account products.
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/bank/account-types"
                        ).access(bankStaffOnly)

                        // Create a new account product.
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/bank/account-types"
                        ).access(bankStaffOnly)

                        /*
                         * Rename or retire an existing account product.
                         *
                         * Application service independently validates
                         * ownership, lifecycle and expected version.
                         */
                        .requestMatchers(
                                HttpMethod.PATCH,
                                "/api/v1/bank/account-types/{type}"
                        ).access(bankStaffOnly)


                        // ==================================================
                        // A04: BANK ACCOUNT INVENTORY
                        // ==================================================

                        /*
                         * List existing source bank accounts.
                         *
                         * BankAccountInventoryService independently
                         * validates local administrator authority
                         * and authorized bank scope.
                         */
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/bank/accounts"
                        ).access(bankStaffOnly)

                        /*
                         * Maintain existing source bank accounts.
                         *
                         * Source account creation and deletion
                         * remain prohibited.
                         */
                        .requestMatchers(
                                HttpMethod.PATCH,
                                "/api/v1/bank/accounts/{accountId}"
                        ).access(bankStaffOnly)


                        // ==================================================
                        // A04: COMPANY ACCOUNT LINK MANAGEMENT
                        // ==================================================

                        /*
                         * List digital account links belonging
                         * to a registered company.
                         */
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/bank/companies/{companyId}/links"
                        ).access(bankStaffOnly)

                        /*
                         * Link an existing source bank account
                         * to an authorized company.
                         *
                         * Application service independently validates
                         * customer ownership, relationship eligibility
                         * and command receipt requirements.
                         */
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/bank/companies/{companyId}/links"
                        ).access(bankStaffOnly)

                        /*
                         * Permanently withdraw a digital account link.
                         *
                         * Current administrator authority, ownership
                         * and optimistic concurrency are validated
                         * inside the business transaction.
                         */
                        .requestMatchers(
                                HttpMethod.PATCH,
                                "/api/v1/bank/companies/{companyId}/links/{linkId}"
                        ).access(bankStaffOnly)


                        // ==================================================
                        // A05: BANK SERVICE CATALOG MANAGEMENT
                        // ==================================================

                        /*
                         * List bank-owned service definitions.
                         *
                         * BankServiceCatalogService independently
                         * validates active local Bank Admin authority
                         * and bank scope.
                         */
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/bank/services"
                        ).access(bankStaffOnly)

                        /*
                         * Create a bank-owned service definition.
                         *
                         * Current administrator authority, approved
                         * service actions, command receipts and mandatory
                         * audit logging are enforced by the application.
                         */
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/bank/services"
                        ).access(bankStaffOnly)

                        /*
                         * Maintain or retire a bank service.
                         *
                         * Application service independently validates
                         * ownership, lifecycle and expected version.
                         */
                        .requestMatchers(
                                HttpMethod.PATCH,
                                "/api/v1/bank/services/{serviceId}"
                        ).access(bankStaffOnly)


                        // ==================================================
                        // A05: PRODUCT-SERVICE COMPATIBILITY
                        // ==================================================

                        /*
                         * Configure whether an account product
                         * supports a particular bank service.
                         *
                         * ProductServiceCompatibilityService validates
                         * administrator authority, parent ownership,
                         * lifecycle, conditional resource versions
                         * and transactional auditing.
                         */
                        .requestMatchers(
                                HttpMethod.PUT,
                                "/api/v1/bank/account-types/{typeId}/services/{serviceId}"
                        ).access(bankStaffOnly)


                                // ==================================================
// A05: COMPANY SERVICE PROVISIONING
// ==================================================

/*
 * List company service provisioning associations.
 *
 * The application service independently validates
 * current Bank Admin authority and company ownership.
 */
                                .requestMatchers(
                                        HttpMethod.GET,
                                        "/api/v1/bank/companies/{companyId}/services"
                                ).access(bankStaffOnly)

                            /*
                             * Create a company service provisioning association.
                             *
                             * The application service enforces current authority,
                             * tenant ownership, parent lifecycle, command receipts
                             * and mandatory transactional auditing.
                             */
                                .requestMatchers(
                                        HttpMethod.POST,
                                        "/api/v1/bank/companies/{companyId}/services"
                                ).access(bankStaffOnly)

                                /*
                                 * Suspend or restore an existing provisioning association.
                                 *
                                 * The application service validates ownership,
                                 * expected resource version, lifecycle transitions,
                                 * restoration prerequisites and mandatory auditing.
                                 *
                                 * Restoration must not automatically revive stale grants.
                                 */
                                .requestMatchers(
                                        HttpMethod.PATCH,
                                        "/api/v1/bank/companies/{companyId}/services/{provisioningId}"
                                ).access(bankStaffOnly)

                        // ==================================================
                        // A11: COMPANY USER MANAGEMENT — DEVELOPER 2
                        // ==================================================

                        /*
                         * Company user listing and member detail.
                         *
                         * Only authenticated company identities
                         * may access these routes.
                         *
                         * Application services independently enforce
                         * administrator authority and tenant isolation.
                         */
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/company/users",
                                "/api/v1/company/users/{id}"
                        ).access(companyOnly)

                        /*
                         * Company user creation.
                         *
                         * Preserve Developer 2's existing authority,
                         * tenant scope, validation, idempotency
                         * and transactional auditing requirements.
                         */
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/company/users"
                        ).access(companyOnly)

                                /*
                                 * A11: Company member invitation issuance and replacement.
                                 *
                                 * Only authenticated company realm identities may access
                                 * this endpoint.
                                 *
                                 * InvitationService independently enforces protected
                                 * primary administrator authority, tenant isolation,
                                 * member eligibility and idempotency.
                                 */
                                .requestMatchers(
                                        HttpMethod.POST,
                                        "/api/v1/company/users/{id}/invitations"
                                ).access(companyOnly)

                        /*
                         * Company user contact profile maintenance.
                         *
                         * Preserve the existing feature flag.
                         *
                         * When enabled, ProfileService independently
                         * validates administrator authority,
                         * tenant scope and business rules.
                         */
                        .requestMatchers(
                                HttpMethod.PATCH,
                                "/api/v1/company/users/{id}"
                        ).access((authentication, context) -> {

                            // Deny profile updates while disabled.
                            if (!profilePatchEnabled) {
                                return new AuthorizationDecision(false);
                            }

                            // Preserve company realm authorization.
                            return companyOnly.authorize(
                                    authentication,
                                    context
                            );
                        })


                        // ==================================================
                        // DEFAULT-DENY SECURITY POLICY
                        // ==================================================

                        /*
                         * All endpoints that have not been explicitly
                         * authorized remain inaccessible.
                         *
                         * Never expose unfinished APIs by introducing
                         * unrestricted versioned bank or company matchers.
                         */
                        .anyRequest().denyAll()
                )

                .build();
    }

    /**
     * Disables local username/password authentication.
     *
     * User authentication is performed through the configured
     * external identity providers.
     */
    @Bean
    UserDetailsService noLocalUsers() {

        return username -> {

            throw new UsernameNotFoundException(
                    "Unknown user"
            );
        };
    }
}
