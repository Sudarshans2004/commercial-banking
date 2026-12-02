
package com.commercialbanking.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class SessionVerifierConfigurationTest {

    private static final String BANK_ISSUER =
            "https://keycloak.test/realms/bank-staff";

    private static final String COMPANY_ISSUER =
            "https://keycloak.test/realms/company";

    private static final String INTROSPECTION_PATH =
            "/protocol/openid-connect/token/introspect";

    private final RestClient.Builder builder =
            RestClient.builder();

    private final MockRestServiceServer server =
            MockRestServiceServer.bindTo(builder).build();

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(
                            SessionVerifierConfiguration.class
                    )
                    .withBean(
                            "introspectionRestClient",
                            RestClient.class,
                            () -> builder.build()
                    )
                    .withPropertyValues(
                            "app.identity.bank-staff.issuer-uri="
                                    + BANK_ISSUER,

                            "app.identity.bank-staff.introspection-uri="
                                    + BANK_ISSUER + INTROSPECTION_PATH,

                            "app.identity.bank-staff.introspection-client-id="
                                    + "commercial-banking-api",

                            "app.identity.bank-staff.introspection-client-secret="
                                    + "test-bank-secret",

                            "app.identity.company.issuer-uri="
                                    + COMPANY_ISSUER,

                            "app.identity.company.introspection-uri="
                                    + COMPANY_ISSUER + INTROSPECTION_PATH,

                            "app.identity.company.introspection-client-id="
                                    + "commercial-banking-api"
                    );

    @Test
    void shouldRegisterSessionStatusVerifierBean() {

        contextRunner
                .withPropertyValues(
                        "app.identity.company.introspection-client-secret="
                                + "test-company-secret"
                )
                .run(context -> {

                    assertThat(context)
                            .hasSingleBean(SessionStatusVerifier.class);

                    assertThat(context.getBean(
                            SessionStatusVerifier.class
                    )).isInstanceOf(
                            KeycloakSessionStatusVerifier.class
                    );
                });
    }

    @Test
    void shouldUseCorrectCredentialsForEachRealm() {

        server.expect(requestTo(
                        BANK_ISSUER + INTROSPECTION_PATH
                ))
                .andExpect(header(
                        "Authorization",
                        basicAuth("test-bank-secret")
                ))
                .andRespond(withSuccess(
                        "{\"active\":true}",
                        MediaType.APPLICATION_JSON
                ));

        server.expect(requestTo(
                        COMPANY_ISSUER + INTROSPECTION_PATH
                ))
                .andExpect(header(
                        "Authorization",
                        basicAuth("test-company-secret")
                ))
                .andRespond(withSuccess(
                        "{\"active\":true}",
                        MediaType.APPLICATION_JSON
                ));

        contextRunner
                .withPropertyValues(
                        "app.identity.company.introspection-client-secret="
                                + "test-company-secret"
                )
                .run(context -> {

                    SessionStatusVerifier verifier =
                            context.getBean(
                                    SessionStatusVerifier.class
                            );

                    assertEquals(
                            SessionStatus.ACTIVE,
                            verifier.verify(
                                    BANK_ISSUER,
                                    "bank-test-token"
                            )
                    );

                    assertEquals(
                            SessionStatus.ACTIVE,
                            verifier.verify(
                                    COMPANY_ISSUER,
                                    "company-test-token"
                            )
                    );

                    server.verify();
                });
    }

    @Test
    void shouldFailWhenCompanyClientSecretIsMissing() {

        contextRunner.run(context -> {

            assertThat(context).hasFailed();

            assertThat(context.getStartupFailure())
                    .hasStackTraceContaining(
                            "app.identity.company.introspection-client-secret"
                    );
        });
    }

    @Test
    void shouldFailWhenCompanyClientSecretIsBlank() {

        contextRunner
                .withPropertyValues(
                        "app.identity.company.introspection-client-secret="
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                });
    }

    private String basicAuth(String secret) {

        String credentials =
                "commercial-banking-api:" + secret;

        return "Basic " + Base64.getEncoder().encodeToString(
                credentials.getBytes(StandardCharsets.UTF_8)
        );
    }
}
