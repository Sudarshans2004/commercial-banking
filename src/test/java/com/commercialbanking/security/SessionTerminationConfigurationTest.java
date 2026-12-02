package com.commercialbanking.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;

class SessionTerminationConfigurationTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(
                            SessionTerminationConfiguration.class
                    )
                    .withBean(
                            "introspectionRestClient",
                            RestClient.class,
                            RestClient::create
                    )
                    .withPropertyValues(

                            "app.identity.bank-staff.issuer-uri="
                                    + "http://localhost:8180/realms/bank-staff",

                            "app.identity.company.issuer-uri="
                                    + "http://localhost:8180/realms/company",

                            "app.identity.bank-staff.session-management-token-uri="
                                    + "http://localhost:8180/realms/bank-staff"
                                    + "/protocol/openid-connect/token",

                            "app.identity.bank-staff.session-management-sessions-uri="
                                    + "http://localhost:8180/admin"
                                    + "/realms/bank-staff/sessions",

                            "app.identity.bank-staff.session-management-client-id="
                                    + "banking-session-management",

                            "app.identity.bank-staff.session-management-client-secret="
                                    + "test-bank-secret",

                            "app.identity.company.session-management-token-uri="
                                    + "http://localhost:8180/realms/company"
                                    + "/protocol/openid-connect/token",

                            "app.identity.company.session-management-sessions-uri="
                                    + "http://localhost:8180/admin"
                                    + "/realms/company/sessions",

                            "app.identity.company.session-management-client-id="
                                    + "banking-session-management",

                            "app.identity.company.session-management-client-secret="
                                    + "test-company-secret"
                    );

    @Test
    void shouldRegisterSessionTerminationProvider() {

        contextRunner.run(context -> {

            assertThat(context).hasNotFailed();

            assertThat(context)
                    .hasSingleBean(SessionTerminationProvider.class);

            assertThat(
                    context.getBean(
                            SessionTerminationProvider.class
                    )
            ).isInstanceOf(
                    KeycloakSessionTerminationProvider.class
            );
        });
    }

    @Test
    void shouldRejectBlankBankStaffClientSecret() {

        contextRunner
                .withPropertyValues(
                        "app.identity.bank-staff"
                                + ".session-management-client-secret="
                )
                .run(context -> {

                    assertThat(context).hasFailed();

                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(
                                    IllegalArgumentException.class
                            );
                });
    }

    @Test
    void shouldRejectBlankCompanyClientSecret() {

        contextRunner
                .withPropertyValues(
                        "app.identity.company"
                                + ".session-management-client-secret="
                )
                .run(context -> {

                    assertThat(context).hasFailed();

                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(
                                    IllegalArgumentException.class
                            );
                });
    }

    @Test
    void shouldRejectDuplicateIssuers() {

        contextRunner
                .withPropertyValues(
                        "app.identity.company.issuer-uri="
                                + "http://localhost:8180/realms/bank-staff"
                )
                .run(context -> {

                    assertThat(context).hasFailed();

                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(
                                    IllegalArgumentException.class
                            );
                });
    }

    @Test
    void shouldRejectInsecureRemoteEndpoint() {

        contextRunner
                .withPropertyValues(
                        "app.identity.company"
                                + ".session-management-token-uri="
                                + "http://identity.example.com/token"
                )
                .run(context -> {

                    assertThat(context).hasFailed();

                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(
                                    IllegalArgumentException.class
                            );
                });
    }
}