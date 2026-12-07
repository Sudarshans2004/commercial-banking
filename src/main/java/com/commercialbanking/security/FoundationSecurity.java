package com.commercialbanking.security;

import com.commercialbanking.common.web.ApiErrorResponseWriter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import org.springframework.http.HttpMethod;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;

import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;

import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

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

            SessionStatusVerifier sessionStatusVerifier
    ) {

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
                                            sessionStatusVerifier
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
            SessionStatusVerifier sessionStatusVerifier
    ) {

        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withIssuerLocation(issuer)
                .build();

        // All configured validators must succeed.
        decoder.setJwtValidator(
                new DelegatingOAuth2TokenValidator<>(

                        // Validate issuer and standard
                        // token timestamp requirements.
                        JwtValidators.createDefaultWithIssuer(
                                issuer
                        ),

                        // Ensure the token was issued
                        // for this banking application.
                        new JwtAudienceValidator(audience),

                        // Enforce mandatory MFA evidence.
                        new JwtMfaValidator()
                )
        );

        JwtAuthenticationProvider provider =
                new JwtAuthenticationProvider(decoder);

        // Preserve Developer 2's session enforcement.
        // A cryptographically valid JWT alone is insufficient
        // when the associated session is no longer valid.
        return new SessionAwareAuthenticationManager(
                provider::authenticate,
                sessionStatusVerifier
        );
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

            @Value("${app.identity.bank-staff.issuer-uri}")
            String bankIssuer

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

                        // Public infrastructure health checks.
                        .requestMatchers(
                                "/actuator/health",
                                "/actuator/health/liveness",
                                "/actuator/health/readiness"
                        ).permitAll()

                        /*
                         * Preserve Developer 2's logout endpoint.
                         *
                         * Both trusted identity realms can
                         * terminate their own authenticated session.
                         */
                        .requestMatchers(
                                HttpMethod.DELETE,
                                "/api/v1/auth/session"
                        ).authenticated()

                        /*
                         * Preserve the existing Bank Administration
                         * endpoints until their versioned API
                         * migration is completed.
                         */
                        .requestMatchers(
                                "/api/bank/**"
                        ).access(bankStaffOnly)

                        // A02: List account products.
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/bank/account-types"
                        ).access(bankStaffOnly)

                        // A02: Create an account product.
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/bank/account-types"
                        ).access(bankStaffOnly)

                        // A02: Rename or retire an account product.
                        .requestMatchers(
                                HttpMethod.PATCH,
                                "/api/v1/bank/account-types/{type}"
                        ).access(bankStaffOnly)

                        /*
                         * Deny all other routes until they have
                         * been explicitly integrated and authorized.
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