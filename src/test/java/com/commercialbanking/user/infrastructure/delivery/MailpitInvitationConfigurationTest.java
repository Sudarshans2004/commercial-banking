package com.commercialbanking.user.infrastructure.delivery;

import com.commercialbanking.user.application.port.InvitationDelivery;

import org.junit.jupiter.api.Test;

import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.*;

class MailpitInvitationConfigurationTest {

    private static final String ENABLED_PROPERTY =
            "app.company.invitation.mailpit.enabled";

    /**
     * Use a small isolated Spring context.
     *
     * Do not initialize PostgreSQL, Redis, Keycloak
     * or the entire banking application.
     */
    private ApplicationContextRunner contextRunner(
            String... profiles) {

        return new ApplicationContextRunner()

                .withInitializer(
                        context -> context.getEnvironment()
                                .setActiveProfiles(profiles)
                )

                .withUserConfiguration(
                        MailpitInvitationDelivery.class
                );
    }

    @Test
    void developmentAdapterIsDisabledByDefault() {

        contextRunner("dev")
                .run(context -> {

                    assertTrue(
                            context.getBeansOfType(
                                    InvitationDelivery.class
                            ).isEmpty()
                    );
                });
    }

    @Test
    void explicitFlagEnablesDevelopmentAdapter() {

        contextRunner("dev")
                .withPropertyValues(
                        ENABLED_PROPERTY + "=true"
                )
                .run(context -> {

                    assertEquals(
                            1,

                            context.getBeansOfType(
                                    InvitationDelivery.class
                            ).size()
                    );
                });
    }

    @Test
    void productionProfileCannotEnableDevelopmentAdapter() {

        contextRunner("prod")
                .withPropertyValues(
                        ENABLED_PROPERTY + "=true"
                )
                .run(context -> {

                    assertTrue(
                            context.getBeansOfType(
                                    InvitationDelivery.class
                            ).isEmpty()
                    );
                });
    }

    @Test
    void integrationProfileCannotEnableDevelopmentAdapter() {

        contextRunner("integration")
                .withPropertyValues(
                        ENABLED_PROPERTY + "=true"
                )
                .run(context -> {

                    assertTrue(
                            context.getBeansOfType(
                                    InvitationDelivery.class
                            ).isEmpty()
                    );
                });
    }

    @Test
    void combinedDevelopmentAndTestProfilesRemainDisabled() {

        contextRunner("dev", "test")
                .withPropertyValues(
                        ENABLED_PROPERTY + "=true"
                )
                .run(context -> {

                    assertTrue(
                            context.getBeansOfType(
                                    InvitationDelivery.class
                            ).isEmpty()
                    );
                });
    }
}