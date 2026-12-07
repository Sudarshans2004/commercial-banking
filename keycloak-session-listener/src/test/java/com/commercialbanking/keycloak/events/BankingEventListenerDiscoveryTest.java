package com.commercialbanking.keycloak.events;

import org.junit.jupiter.api.Test;
import org.keycloak.events.EventListenerProviderFactory;

import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.*;

class BankingEventListenerDiscoveryTest {

    @Test
    void discoversBankingEventListenerFactory() {

        // Load available implementations registered
        // through META-INF/services.
        ServiceLoader<EventListenerProviderFactory> loader =
                ServiceLoader.load(
                        EventListenerProviderFactory.class,
                        BankingEventListenerProviderFactory.class
                                .getClassLoader()
                );

        // Verify that our factory is discoverable
        // without explicitly constructing it.
        long matchingProviders = loader.stream()
                .filter(provider ->
                        provider.type().equals(
                                BankingEventListenerProviderFactory.class
                        )
                )
                .count();

        // Exactly one registration is expected.
        assertEquals(1L, matchingProviders);
    }

    @Test
    void discoveredFactoryExposesExpectedProviderId() {

        ServiceLoader<EventListenerProviderFactory> loader =
                ServiceLoader.load(
                        EventListenerProviderFactory.class,
                        BankingEventListenerProviderFactory.class
                                .getClassLoader()
                );

        EventListenerProviderFactory factory = loader.stream()
                .filter(provider ->
                        provider.type().equals(
                                BankingEventListenerProviderFactory.class
                        )
                )
                .findFirst()
                .orElseThrow()
                .get();

        try {

            assertInstanceOf(
                    BankingEventListenerProviderFactory.class,
                    factory
            );

            // Realm configuration will reference this ID.
            assertEquals(
                    "banking-session-events",
                    factory.getId()
            );

            // Discovery must not imply automatic
            // activation across all Keycloak realms.
            assertFalse(factory.isGlobal());

        } finally {

            factory.close();
        }
    }
}