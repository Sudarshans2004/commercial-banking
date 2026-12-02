package com.commercialbanking.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.context.annotation.Bean;

import static org.mockito.Mockito.mock;
import com.commercialbanking.common.web.CorrelationIdFilter;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import tools.jackson.databind.json.JsonMapper;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitWebConfig(FoundationSecurityHttpTest.TestConfiguration.class)
@TestPropertySource(properties = {
        "app.identity.bank-staff.issuer-uri=https://identity.example/bank-staff",
        "app.identity.company.issuer-uri=https://identity.example/company",
        "app.identity.audience=commercial-banking-api"
})
class FoundationSecurityHttpTest {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;
    @BeforeEach
    void setUp() {

        mockMvc = MockMvcBuilders
                .webAppContextSetup(context)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
    }

    @Test
    void permitsHealthWithoutAuthentication() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsProtectedRequestWithoutToken() throws Exception {

        mockMvc.perform(get("/"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(
                        "WWW-Authenticate",
                        "Bearer"
                ))
                .andExpect(header().exists("X-Correlation-ID"))
                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"))
                .andExpect(jsonPath("$.error.message")
                        .value("Authentication is required."))
                .andExpect(jsonPath("$.error.correlationId")
                        .isNotEmpty());
    }

    @Test
    void rejectsMalformedBearerToken() throws Exception {

        mockMvc.perform(get("/")
                        .header(
                                "Authorization",
                                "Bearer invalid-token"
                        ))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(
                        "WWW-Authenticate",
                        "Bearer error=\"invalid_token\""
                ))
                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"))
                .andExpect(jsonPath("$.error.correlationId")
                        .isNotEmpty());
    }

    @Test
    void deniesAuthenticatedRequestUnderDefaultDenyRule()
            throws Exception {

        mockMvc.perform(get("/").with(jwt()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"))
                .andExpect(jsonPath("$.error.message")
                        .value(
                                "You are not authorized to perform this action."
                        ))
                .andExpect(jsonPath("$.error.correlationId")
                        .isNotEmpty());
    }
    @Test
    void shouldPreserveCorrelationIdInSecurityError()
            throws Exception {

        String correlationId =
                "8c531cbe-a916-4e65-a716-f9ca5a68e816";

        mockMvc.perform(get("/")
                        .header(
                                "X-Correlation-ID",
                                correlationId
                        ))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(
                        "X-Correlation-ID",
                        correlationId
                ))
                .andExpect(jsonPath("$.error.correlationId")
                        .value(correlationId));
    }
    @Test
    void shouldReplaceInvalidCorrelationIdInSecurityError()
            throws Exception {

        mockMvc.perform(get("/")
                        .header(
                                "X-Correlation-ID",
                                "invalid-correlation-id"
                        ))
                .andExpect(status().isUnauthorized())
                .andExpect(result -> {

                    String correlationId = result.getResponse()
                            .getHeader("X-Correlation-ID");

                    assertNotNull(correlationId);

                    assertNotEquals(
                            "invalid-correlation-id",
                            correlationId
                    );

                    assertDoesNotThrow(
                            () -> UUID.fromString(correlationId)
                    );

                    jsonPath("$.error.correlationId")
                            .value(correlationId)
                            .match(result);
                });
    }
    @Test
    void shouldRejectLogoutWithoutAuthentication()
            throws Exception {

        mockMvc.perform(
                        delete("/api/v1/auth/session")
                )
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"))
                .andExpect(jsonPath("$.error.correlationId")
                        .isNotEmpty());
    }

    @Test
    void shouldRejectGetMethodOnLogoutEndpoint()
            throws Exception {

        mockMvc.perform(
                        get("/api/v1/auth/session")
                                .with(jwt())
                )
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"));
    }



    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    @Import({
            FoundationSecurity.class,
            TestHealthController.class
    })
    static class TestConfiguration {
        @Bean
        SessionStatusVerifier sessionStatusVerifier() {

            return mock(SessionStatusVerifier.class);
        }
        @Bean
        JsonMapper jsonMapper() {
            return JsonMapper.builder().build();
        }
    }

    @RestController
    static class TestHealthController {

        @GetMapping("/actuator/health")
        String health() {
            return "test-health";
        }
    }
}