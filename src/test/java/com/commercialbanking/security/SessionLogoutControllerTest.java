package com.commercialbanking.security;

import com.commercialbanking.common.web.ApiErrorResponseWriter;
import com.commercialbanking.common.web.CorrelationIdFilter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class SessionLogoutControllerTest {

    private static final String LOGOUT_URL =
            "/api/v1/auth/session";

    @Mock
    private SessionLogoutService logoutService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {

        ApiErrorResponseWriter errorWriter =
                new ApiErrorResponseWriter(
                        JsonMapper.builder().build()
                );

        SecurityAuthenticationEntryPoint entryPoint =
                new SecurityAuthenticationEntryPoint(
                        errorWriter
                );

        SessionLogoutController controller =
                new SessionLogoutController(
                        logoutService,
                        entryPoint
                );

        mockMvc = MockMvcBuilders
                .standaloneSetup(controller)
                .addFilters(new CorrelationIdFilter())
                .build();
    }

    private JwtAuthenticationToken authenticatedUser() {

        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .issuer(
                        "http://localhost:8180/realms/company"
                )
                .subject("test-user")
                .claim("sid", "test-session-123")
                .build();

        return new JwtAuthenticationToken(
                jwt,
                List.of()
        );
    }

    @Test
    void shouldReturnNoContentWhenLogoutSucceeds()
            throws Exception {

        JwtAuthenticationToken authentication =
                authenticatedUser();

        mockMvc.perform(
                        delete(LOGOUT_URL)
                                .principal(authentication)
                )
                .andExpect(status().isNoContent())
                .andExpect(content().string(""))
                .andExpect(header().string(
                        HttpHeaders.CACHE_CONTROL,
                        "no-store"
                ))
                .andExpect(header().exists(
                        "X-Correlation-ID"
                ));

        verify(logoutService).logout(authentication);

        verifyNoMoreInteractions(logoutService);
    }

    @Test
    void shouldRejectUnauthenticatedLogout()
            throws Exception {

        mockMvc.perform(delete(LOGOUT_URL))

                .andExpect(status().isUnauthorized())

                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"))

                .andExpect(jsonPath("$.error.correlationId")
                        .isNotEmpty());

        verifyNoInteractions(logoutService);
    }

    @Test
    void shouldReturnUnauthorizedForInvalidSessionClaims()
            throws Exception {

        JwtAuthenticationToken authentication =
                authenticatedUser();

        doThrow(new InvalidBearerTokenException(
                "Required session claims are missing"
        )).when(logoutService).logout(authentication);

        mockMvc.perform(
                        delete(LOGOUT_URL)
                                .principal(authentication)
                )

                .andExpect(status().isUnauthorized())

                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"))

                .andExpect(jsonPath("$.error.message")
                        .value("Authentication is required."))

                .andExpect(jsonPath("$.error.correlationId")
                        .isNotEmpty());

        verify(logoutService).logout(authentication);
    }

    @Test
    void shouldReturnServiceUnavailableWhenLogoutFails()
            throws Exception {

        JwtAuthenticationToken authentication =
                authenticatedUser();

        doThrow(new AuthenticationServiceException(
                "Session termination could not be confirmed"
        )).when(logoutService).logout(authentication);

        mockMvc.perform(
                        delete(LOGOUT_URL)
                                .principal(authentication)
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

        verify(logoutService).logout(authentication);
    }

    @Test
    void shouldUseAuthenticatedPrincipalInsteadOfRequestParameters()
            throws Exception {

        JwtAuthenticationToken authentication =
                authenticatedUser();

        mockMvc.perform(
                        delete(LOGOUT_URL)
                                .principal(authentication)
                                .param("sid", "another-user-session")
                                .param("issuer", "unknown-issuer")
                )
                .andExpect(status().isNoContent());

        verify(logoutService).logout(authentication);

        verifyNoMoreInteractions(logoutService);
    }
}