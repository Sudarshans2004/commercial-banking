package com.commercialbanking.keycloak.events;

import org.keycloak.Config;
import org.keycloak.events.EventListenerProvider;
import org.keycloak.events.EventListenerProviderFactory;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import java.net.URI;

/**
 * Creates and manages banking event listener providers.
 *
 * Keycloak manages the factory lifecycle. The factory
 * must not retain request-specific or user-specific state.
 */
public final class BankingEventListenerProviderFactory
        implements EventListenerProviderFactory {

    public static final String PROVIDER_ID =
            "banking-session-events";
    private static final String DELIVERY_ENABLED =
            "deliveryEnabled";

    private static final String DELIVERY_URL =
            "deliveryUrl";

    private static final String SIGNING_SECRET =
            "signingSecret";

    private static final String ALLOW_DEVELOPMENT_HTTP =
            "allowDevelopmentHttp";
    private static final String RECOVERY_GENERATION =
            "recoveryGeneration";

    private static final String RECOVERY_CUTOFF =
            "recoveryCutoffEpochSecond";

    // Shared transport owned by the provider factory.
// Null means external event delivery is disabled.
    private BankingEventHttpSender eventSender;

    @Override
    public EventListenerProvider create(
            KeycloakSession session
    ) {

        // Each listener receives its current Keycloak session
        // and the shared factory-owned HTTP sender.
        return new BankingEventListenerProvider(
                session,
                eventSender
        );
    }

    @Override
    public void init(Config.Scope config) {

        // Delivery must be explicitly enabled.
        // Existing diagnostic behavior remains available
        // when no external receiver has been configured.
        if (config == null
                || !Boolean.TRUE.equals(
                config.getBoolean(
                        DELIVERY_ENABLED,
                        false
                )
        )) {

            return;
        }

        String deliveryUrl =
                config.get(DELIVERY_URL);

        String signingSecret =
                config.get(SIGNING_SECRET);

        boolean allowDevelopmentHttp =
                Boolean.TRUE.equals(
                        config.getBoolean(
                                ALLOW_DEVELOPMENT_HTTP,
                                false
                        )
                );

        // Enabled delivery requires complete configuration.
        // Do not silently continue with missing credentials.
        if (deliveryUrl == null
                || deliveryUrl.isBlank()
                || signingSecret == null
                || signingSecret.isBlank()) {

            throw new IllegalStateException(
                    "Banking event delivery configuration is incomplete"
            );
        }

        try {

            // Initialize one reusable HTTP sender
            // for the entire provider factory lifecycle.
            // Recovery metadata must come from explicitly
// provisioned configuration, not an arbitrary default.
            long recoveryGeneration =
                    Long.parseLong(
                            config.get(RECOVERY_GENERATION)
                    );

            long recoveryCutoffEpochSecond =
                    Long.parseLong(
                            config.get(RECOVERY_CUTOFF)
                    );

// Capture recovery metadata when the sender is created.
// Do not look up and attach a newer generation during delivery.
            this.eventSender =
                    new BankingEventHttpSender(
                            URI.create(deliveryUrl),
                            signingSecret,
                            allowDevelopmentHttp,
                            recoveryGeneration,
                            recoveryCutoffEpochSecond
                    );

        } catch (IllegalArgumentException exception) {

            // Never expose the signing secret or configured
            // endpoint contents through startup exceptions.
            throw new IllegalStateException(
                    "Invalid banking event delivery configuration"
            );
        }
    }

    @Override
    public void postInit(
            KeycloakSessionFactory factory
    ) {

        // Called after all provider factories initialize.
        // No cross-provider dependencies are required yet.
    }

    @Override
    public String getId() {

        // Stable identifier used by Keycloak when
        // configuring this event listener.
        return PROVIDER_ID;
    }

    @Override
    public boolean isGlobal() {

        // Require explicit realm-level listener activation.
        // Do not automatically listen across all realms.
        return false;
    }

    @Override
    public void close() {

        // The factory owns the shared sender.
        // Individual listeners must not close this resource.
        if (eventSender != null) {

            eventSender.close();

            eventSender = null;
        }
    }
}