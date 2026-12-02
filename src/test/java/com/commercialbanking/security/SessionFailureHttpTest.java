
package com.commercialbanking.security;

import com.commercialbanking.common.web.CorrelationIdFilter;

import jakarta.servlet.http.HttpServletRequest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtIssuerAuthenticationManagerResolver;

import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;

import static org.mockito.Mockito.*;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitWebConfig(
        FoundationSecurityHttpTest.TestConfiguration.class
)
@TestPropertySource(properties = {
        "app.identity.bank-staff.issuer-uri=https://identity.example/bank-staff",
        "app.identity.company.issuer-uri=https://identity.example/company",
        "app.identity.audience=commercial-banking-api"
})
class SessionFailureHttpTest {

    private static final String ISSUER =
            "https://identity.example/company";

    private static final String TOKEN = "test-token";

    private static final String CORRELATION_ID =
            "8c531cbe-a916-4e65-a716-f9ca5a68e816";

    @Autowired
    private WebApplicationContext context;

    @MockitoBean(name = "trustedIssuers", enforceOverride = true)
    private JwtIssuerAuthenticationManagerResolver resolver;

    private final AuthenticationManager delegate =
            mock(AuthenticationManager.class);

    private final SessionStatusVerifier sessionStatusVerifier =
            mock(SessionStatusVerifier.class);

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {

        Jwt verifiedJwt = Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .issuer(ISSUER)
                .subject("test-user")
                .audience(List.of("commercial-banking-api"))
                .claim("amr", List.of("pwd", "otp"))
                .build();

        JwtAuthenticationToken authenticatedToken =
                new JwtAuthenticationToken(
                        verifiedJwt,
                        List.of()
                );

        when(delegate.authenticate(
                any(BearerTokenAuthenticationToken.class)
        )).thenReturn(authenticatedToken);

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

    @Test
    void shouldReturn401WhenSessionIsRevoked()
            throws Exception {

        when(sessionStatusVerifier.verify(
                ISSUER,
                TOKEN
        )).thenReturn(SessionStatus.INACTIVE);

        mockMvc.perform(get("/")
                        .header(
                                "Authorization",
                                "Bearer " + TOKEN
                        )
                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        ))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(
                        "WWW-Authenticate",
                        "Bearer error=\"invalid_token\""
                ))
                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"))
                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        verify(sessionStatusVerifier)
                .verify(ISSUER, TOKEN);
    }

    @Test
    void shouldReturn503WhenSessionVerifierIsUnavailable()
            throws Exception {

        when(sessionStatusVerifier.verify(
                ISSUER,
                TOKEN
        )).thenReturn(SessionStatus.UNAVAILABLE);

        mockMvc.perform(get("/")
                        .header(
                                "Authorization",
                                "Bearer " + TOKEN
                        )
                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        ))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().doesNotExist(
                        "WWW-Authenticate"
                ))
                .andExpect(header().string(
                        "Cache-Control",
                        "no-store"
                ))
                .andExpect(header().string(
                        "X-Correlation-ID",
                        CORRELATION_ID
                ))
                .andExpect(jsonPath("$.error.code")
                        .value("DEPENDENCY_UNAVAILABLE"))
                .andExpect(jsonPath("$.error.message")
                        .value(
                                "A required service is temporarily unavailable."
                        ))
                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        verify(sessionStatusVerifier)
                .verify(ISSUER, TOKEN);
    }
}
