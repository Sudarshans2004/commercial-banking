package com.commercialbanking.security;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.server.resource.authentication.JwtIssuerAuthenticationManagerResolver;
import org.springframework.security.config.http.SessionCreationPolicy;
import com.commercialbanking.common.web.ApiErrorResponseWriter;

import org.springframework.security.config.ObjectPostProcessor;

import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;

import org.springframework.security.web.authentication.AuthenticationEntryPointFailureHandler;
import org.springframework.http.HttpMethod;

import tools.jackson.databind.json.JsonMapper;
import com.commercialbanking.security.session.application.SessionValidationService;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Optional;
@Configuration(proxyBeanMethods = false)
class FoundationSecurity {
    // Both banking authentication and logout reuse the same
// JWT decoder and its underlying signing-key cache.
    private final Map<JwtManagerKey, AuthenticationManager>
            jwtOnlyManagers = new ConcurrentHashMap<>();

    private record JwtManagerKey(
            String issuer,
            String audience
    ) {
    }

    @Bean
    ApiErrorResponseWriter apiErrorResponseWriter(
            JsonMapper jsonMapper) {

        return new ApiErrorResponseWriter(jsonMapper);
    }

    @Bean
    SecurityAuthenticationEntryPoint securityAuthenticationEntryPoint(
            ApiErrorResponseWriter responseWriter) {

        return new SecurityAuthenticationEntryPoint(
                responseWriter
        );
    }

    @Bean
    SecurityAccessDeniedHandler securityAccessDeniedHandler(
            ApiErrorResponseWriter responseWriter) {

        return new SecurityAccessDeniedHandler(
                responseWriter
        );
    }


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

        Set<String> allowedIssuers = Set.of(bankIssuer, companyIssuer);

        Map<String, AuthenticationManager> authenticationManagers =
                new ConcurrentHashMap<>();

        return new JwtIssuerAuthenticationManagerResolver(issuer -> {
            if (!allowedIssuers.contains(issuer)) {
                return null;
            }

            return authenticationManagers.computeIfAbsent(
                    issuer,
                    trustedIssuer -> createAuthenticationManager(
                            trustedIssuer,
                            audience,
                            sessionStatusVerifier,
                            sessionValidationService
                    )
            );
        });
    }

    private AuthenticationManager createAuthenticationManager(
            String issuer,
            String audience,
            SessionStatusVerifier sessionStatusVerifier,
            Optional<SessionValidationService> sessionValidationService
    ) {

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

    @Bean
    SecurityFilterChain foundationEndpoints(
            HttpSecurity http,
            JwtIssuerAuthenticationManagerResolver trustedIssuers,
            SecurityAuthenticationEntryPoint authenticationEntryPoint,
            SecurityAccessDeniedHandler accessDeniedHandler,

            // Use the configured company issuer rather than
            // hardcoding a Keycloak realm URL.
            @Value("${app.identity.company.issuer-uri}")
            String companyIssuer

    ) throws Exception {
            http.exceptionHandling(exceptions -> exceptions
                    .authenticationEntryPoint(authenticationEntryPoint)
                    .accessDeniedHandler(accessDeniedHandler)
            );

        return http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))

                .oauth2ResourceServer(resourceServer -> resourceServer

                        .authenticationManagerResolver(trustedIssuers)

                        .authenticationEntryPoint(authenticationEntryPoint)

                        .accessDeniedHandler(accessDeniedHandler)

                        .withObjectPostProcessor(
                                new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {

                                    @Override
                                    public <O extends BearerTokenAuthenticationFilter>
                                    O postProcess(O filter) {

                                        AuthenticationEntryPointFailureHandler
                                                failureHandler =
                                                new AuthenticationEntryPointFailureHandler(
                                                        authenticationEntryPoint
                                                );

                                        failureHandler
                                                .setRethrowAuthenticationServiceException(false);

                                        filter.setAuthenticationFailureHandler(
                                                failureHandler
                                        );

                                        return filter;
                                    }
                                }
                        )
                )

                .authorizeHttpRequests(access -> access

                        // Health endpoints remain publicly accessible.
                        .requestMatchers(
                                "/actuator/health",
                                "/actuator/health/liveness",
                                "/actuator/health/readiness"
                        ).permitAll()

                        // Preserve the existing logout authorization.
                        .requestMatchers(
                                HttpMethod.DELETE,
                                "/api/v1/auth/session"
                        ).authenticated()

                        // Permit only authenticated company-realm identities
                        // to reach company user listing and detail endpoints.
                        //
                        // Company administrator authority and tenant scope
                        // are subsequently checked by the application service.
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/company/users",
                                "/api/v1/company/users/{id}"
                        ).access((authentication, context) -> {

                            var principal = authentication.get();

                            boolean authorized =

                                    principal instanceof JwtAuthenticationToken jwt

                                            && jwt.isAuthenticated()

                                            && jwt.getToken().getIssuer() != null

                                            && companyIssuer.equals(
                                            jwt.getToken()
                                                    .getIssuer()
                                                    .toString()
                                    );

                            return new AuthorizationDecision(authorized);
                        })

                        // All undeveloped or unapproved endpoints remain blocked.
                        // POST member creation is intentionally not enabled yet.
                        .anyRequest().denyAll())

                .build();
    }

    @Bean
    org.springframework.security.core.userdetails.UserDetailsService noLocalUsers() {
        return username -> {
            throw new org.springframework.security.core.userdetails.UsernameNotFoundException("Unknown user");
        };
    }
}
