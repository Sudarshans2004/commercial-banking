package com.commercialbanking.security;

import com.commercialbanking.common.web.CorrelationIdFilter;

import jakarta.servlet.http.HttpServletRequest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import org.springframework.http.HttpHeaders;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtIssuerAuthenticationManagerResolver;

import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitWebConfig(
        SessionLogoutSecurityIntegrationTest.TestConfiguration.class
)
class SessionLogoutSecurityIntegrationTest {

    private static final String LOGOUT_URL =
            "/api/v1/auth/session";

    private static final String COMPANY_ISSUER =
            "http://localhost:8180/realms/company";

    private static final String BANK_ISSUER =
            "http://localhost:8180/realms/bank-staff";

    private static final String ACCESS_TOKEN =
            "test-access-token";

    private static final String SESSION_ID =
            "test-session-123";

    @Autowired
    private WebApplicationContext context;

    @MockitoBean(
            name = "trustedIssuers",
            enforceOverride = true
    )
    private JwtIssuerAuthenticationManagerResolver resolver;

    @MockitoBean
    private SessionStatusVerifier sessionStatusVerifier;

    @MockitoBean
    private SessionTerminationProvider terminationProvider;

    private AuthenticationManager delegate;

    private MockMvc mockMvc;

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import({
            FoundationSecurity.class,
            SessionLogoutController.class,
            SessionLogoutService.class
    })
    static class TestConfiguration {

        @Bean
        JsonMapper jsonMapper() {
            return JsonMapper.builder().build();
        }
    }

    @BeforeEach
    void setUp() {

        delegate = mock(AuthenticationManager.class);

        SessionAwareAuthenticationManager manager =
                new SessionAwareAuthenticationManager(
                        delegate,
                        sessionStatusVerifier
                );

        when(resolver.resolve(
                any(HttpServletRequest.class)
        )).thenReturn(manager);

        mockMvc = MockMvcBuilders
                .webAppContextSetup(context)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
    }

    private void configureAuthenticatedUser(String issuer) {

        Jwt jwt = Jwt.withTokenValue(ACCESS_TOKEN)
                .header("alg", "RS256")
                .issuer(issuer)
                .subject("test-user")
                .audience(List.of("commercial-banking-api"))
                .claim("sid", SESSION_ID)
                .claim("amr", List.of("pwd", "otp"))
                .build();

        JwtAuthenticationToken authentication =
                new JwtAuthenticationToken(
                        jwt,
                        List.of()
                );

        when(delegate.authenticate(any()))
                .thenReturn(authentication);
    }
    @ParameterizedTest
    @ValueSource(strings = {
            COMPANY_ISSUER,
            BANK_ISSUER
    })
    void shouldLogoutAndRejectSubsequentTokenReplay(
            String issuer
    ) throws Exception {

        configureAuthenticatedUser(issuer);

        when(sessionStatusVerifier.verify(
                issuer,
                ACCESS_TOKEN
        )).thenReturn(
                SessionStatus.ACTIVE,
                SessionStatus.INACTIVE
        );

        when(terminationProvider.terminate(
                issuer,
                SESSION_ID
        )).thenReturn(
                SessionTerminationStatus.TERMINATED
        );

        // First request: successful logout

        mockMvc.perform(
                        delete(LOGOUT_URL)
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + ACCESS_TOKEN
                                )
                )
                .andExpect(status().isNoContent())
                .andExpect(content().string(""))
                .andExpect(header().exists(
                        "X-Correlation-ID"
                ))
                .andExpect(header().string(
                        HttpHeaders.CACHE_CONTROL,
                        "no-store"
                ));

        // Second request: replay the same token

        mockMvc.perform(
                        delete(LOGOUT_URL)
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + ACCESS_TOKEN
                                )
                )
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"));

        verify(sessionStatusVerifier, times(2))
                .verify(issuer, ACCESS_TOKEN);

        verify(terminationProvider, times(1))
                .terminate(issuer, SESSION_ID);

        verifyNoMoreInteractions(terminationProvider);
    }
    @Test
    void shouldRejectLogoutWithoutAccessToken()
            throws Exception {

        mockMvc.perform(delete(LOGOUT_URL))

                .andExpect(status().isUnauthorized())

                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"))

                .andExpect(jsonPath("$.error.correlationId")
                        .isNotEmpty());

        verifyNoInteractions(sessionStatusVerifier);

        verifyNoInteractions(terminationProvider);
    }
    @Test
    void shouldRejectInactiveSession()
            throws Exception {

        configureAuthenticatedUser(COMPANY_ISSUER);

        when(sessionStatusVerifier.verify(
                COMPANY_ISSUER,
                ACCESS_TOKEN
        )).thenReturn(SessionStatus.INACTIVE);

        mockMvc.perform(
                        delete(LOGOUT_URL)
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + ACCESS_TOKEN
                                )
                )
                .andExpect(status().isUnauthorized())

                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"));

        verify(sessionStatusVerifier)
                .verify(COMPANY_ISSUER, ACCESS_TOKEN);

        verifyNoInteractions(terminationProvider);
    }
    @Test
    void shouldReturn503WhenIntrospectionIsUnavailable()
            throws Exception {

        configureAuthenticatedUser(COMPANY_ISSUER);

        when(sessionStatusVerifier.verify(
                COMPANY_ISSUER,
                ACCESS_TOKEN
        )).thenReturn(SessionStatus.UNAVAILABLE);

        mockMvc.perform(
                        delete(LOGOUT_URL)
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + ACCESS_TOKEN
                                )
                )
                .andExpect(status().isServiceUnavailable())

                .andExpect(jsonPath("$.error.code")
                        .value("DEPENDENCY_UNAVAILABLE"))

                .andExpect(jsonPath("$.error.correlationId")
                        .isNotEmpty());

        verifyNoInteractions(terminationProvider);
    }

    @Test
    void shouldReturn503WhenTerminationFails()
            throws Exception {

        configureAuthenticatedUser(COMPANY_ISSUER);

        when(sessionStatusVerifier.verify(
                COMPANY_ISSUER,
                ACCESS_TOKEN
        )).thenReturn(SessionStatus.ACTIVE);

        when(terminationProvider.terminate(
                COMPANY_ISSUER,
                SESSION_ID
        )).thenReturn(
                SessionTerminationStatus.UNAVAILABLE
        );

        mockMvc.perform(
                        delete(LOGOUT_URL)
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + ACCESS_TOKEN
                                )
                )
                .andExpect(status().isServiceUnavailable())

                .andExpect(jsonPath("$.error.code")
                        .value("DEPENDENCY_UNAVAILABLE"))

                .andExpect(jsonPath("$.error.message")
                        .value(
                                "A required service is temporarily unavailable."
                        ))

                .andExpect(jsonPath("$.error.correlationId")
                        .isNotEmpty())

                .andExpect(header().doesNotExist(
                        HttpHeaders.WWW_AUTHENTICATE
                ));

        verify(terminationProvider)
                .terminate(
                        COMPANY_ISSUER,
                        SESSION_ID
                );
    }
    @Test
    void shouldRejectInvalidJwtBeforeSessionVerification()
            throws Exception {

        when(delegate.authenticate(any()))
                .thenThrow(
                        new InvalidBearerTokenException(
                                "Invalid access token"
                        )
                );

        mockMvc.perform(
                        delete(LOGOUT_URL)
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + ACCESS_TOKEN
                                )
                )
                .andExpect(status().isUnauthorized())

                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"));

        verifyNoInteractions(sessionStatusVerifier);

        verifyNoInteractions(terminationProvider);
    }

}