package com.commercialbanking.security;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.security.authentication.AuthenticationManager;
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
@Configuration(proxyBeanMethods = false)
class FoundationSecurity {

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
            @Value("${app.identity.bank-staff.issuer-uri}") String bankIssuer,
            @Value("${app.identity.company.issuer-uri}") String companyIssuer,
            @Value("${app.identity.audience}") String audience,SessionStatusVerifier sessionStatusVerifier) {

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
                            audience,sessionStatusVerifier
                    )
            );
        });
    }

    private AuthenticationManager createAuthenticationManager(
            String issuer,
            String audience,
            SessionStatusVerifier sessionStatusVerifier)  {

        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withIssuerLocation(issuer)
                .build();

        decoder.setJwtValidator(
                new DelegatingOAuth2TokenValidator<>(
                        JwtValidators.createDefaultWithIssuer(issuer),
                        new JwtAudienceValidator(audience),
                        new JwtMfaValidator()
                )
        );

        JwtAuthenticationProvider provider =
                new JwtAuthenticationProvider(decoder);

        return new SessionAwareAuthenticationManager(
                provider::authenticate,
                sessionStatusVerifier
        );
    }

    @Bean
    SecurityFilterChain foundationEndpoints(
            HttpSecurity http,
            JwtIssuerAuthenticationManagerResolver trustedIssuers,
            SecurityAuthenticationEntryPoint authenticationEntryPoint,
            SecurityAccessDeniedHandler accessDeniedHandler) throws Exception {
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
                        .requestMatchers(
                                "/actuator/health",
                                "/actuator/health/liveness",
                                "/actuator/health/readiness"
                        ).permitAll()
                        .requestMatchers(
                                HttpMethod.DELETE,
                                "/api/v1/auth/session"
                        ).authenticated()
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
