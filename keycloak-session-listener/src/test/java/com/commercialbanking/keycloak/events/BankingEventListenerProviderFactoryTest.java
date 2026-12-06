package com.commercialbanking.keycloak.events;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.keycloak.Config;
import org.keycloak.events.EventListenerProvider;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BankingEventListenerProviderFactoryTest {

    private BankingEventListenerProviderFactory factory;

    @BeforeEach
    void setUp() {

        factory =
                new BankingEventListenerProviderFactory();
    }

    @Test
    void returnsExpectedProviderIdentifier() {

        // The identifier must remain stable because
        // Keycloak realm configuration depends on it.
        assertEquals(
                "banking-session-events",
                factory.getId()
        );
    }

    @Test
    void createsExpectedProviderImplementation() {

        KeycloakSession session =
                mock(KeycloakSession.class);

        EventListenerProvider provider =
                factory.create(session);

        assertInstanceOf(
                BankingEventListenerProvider.class,
                provider
        );

        provider.close();
    }

    @Test
    void createsIndependentProviderInstances() {

        KeycloakSession firstSession =
                mock(KeycloakSession.class);

        KeycloakSession secondSession =
                mock(KeycloakSession.class);

        EventListenerProvider first =
                factory.create(firstSession);

        EventListenerProvider second =
                factory.create(secondSession);

        // The factory must not reuse a provider
        // containing another execution context.
        assertNotSame(first, second);

        first.close();
        second.close();
    }

    @Test
    void rejectsMissingKeycloakSession() {

        // The provider cannot safely operate without
        // a valid Keycloak execution context.
        assertThrows(
                NullPointerException.class,
                () -> factory.create(null)
        );
    }

    @Test
    void doesNotEnableGlobalEventListening() {

        // Listener activation must remain explicitly
        // controlled through realm configuration.
        assertFalse(factory.isGlobal());
    }

    @Test
    void supportsFactoryLifecycleWithoutExternalResources() {

        Config.Scope config =
                mock(Config.Scope.class);

        KeycloakSessionFactory sessionFactory =
                mock(KeycloakSessionFactory.class);

        assertDoesNotThrow(() -> {

            factory.init(config);

            factory.postInit(sessionFactory);

            factory.close();
        });
    }
}