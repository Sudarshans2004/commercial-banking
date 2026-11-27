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
@Configuration(proxyBeanMethods = false)
class FoundationSecurity {

    @Bean
    JwtIssuerAuthenticationManagerResolver trustedIssuers(
            @Value("${app.identity.bank-staff.issuer-uri}") String bankIssuer,
            @Value("${app.identity.company.issuer-uri}") String companyIssuer,
            @Value("${app.identity.audience}") String audience) {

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
                            audience
                    )
            );
        });
    }

    private AuthenticationManager createAuthenticationManager(
            String issuer,
            String audience) {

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

        return provider::authenticate;
    }

    @Bean
    SecurityFilterChain foundationEndpoints(
            HttpSecurity http,
            JwtIssuerAuthenticationManagerResolver trustedIssuers) throws Exception {

        return http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .authenticationManagerResolver(trustedIssuers))
                .authorizeHttpRequests(access -> access
                        .requestMatchers(
                                "/actuator/health",
                                "/actuator/health/liveness",
                                "/actuator/health/readiness"
                        ).permitAll()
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
