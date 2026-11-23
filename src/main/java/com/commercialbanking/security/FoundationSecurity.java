package com.commercialbanking.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
class FoundationSecurity {
    @Bean
    SecurityFilterChain foundationEndpoints(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(access -> access
                .requestMatchers("/actuator/health", "/actuator/health/liveness",
                        "/actuator/health/readiness").permitAll()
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
