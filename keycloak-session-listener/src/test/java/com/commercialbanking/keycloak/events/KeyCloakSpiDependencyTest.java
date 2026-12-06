package com.commercialbanking.keycloak.events;

import org.junit.jupiter.api.Test;

import org.keycloak.events.EventListenerProvider;
import org.keycloak.events.EventListenerProviderFactory;
import org.keycloak.models.KeycloakSession;
import org.keycloak.provider.Provider;
import org.keycloak.provider.ProviderFactory;

import static org.junit.jupiter.api.Assertions.assertTrue;

class KeycloakSpiDependencyTest {

    @Test
    void eventListenerProviderUsesKeycloakProviderContract() {

        // Verify that the event listener follows
        // Keycloak's standard provider contract.
        assertTrue(
                Provider.class.isAssignableFrom(
                        EventListenerProvider.class
                )
        );
    }

    @Test
    void eventListenerFactoryUsesKeycloakFactoryContract() {

        // Keycloak uses provider factories to create
        // and manage custom provider instances.
        assertTrue(
                ProviderFactory.class.isAssignableFrom(
                        EventListenerProviderFactory.class
                )
        );
    }

    @Test
    void keycloakSessionContractIsAvailable() {

        // Our listener will use this interface to
        // access Keycloak models and transaction context.
        assertTrue(KeycloakSession.class.isInterface());
    }
}