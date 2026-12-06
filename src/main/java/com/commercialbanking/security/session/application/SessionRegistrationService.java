package com.commercialbanking.security.session.application;

import com.commercialbanking.security.session.application.port.BankingSessionStore;
import com.commercialbanking.security.session.domain.SessionIdentity;
import com.commercialbanking.security.session.domain.SessionTimeoutPolicy;

import java.time.Instant;
import java.util.Objects;

/**
 * Coordinates registration of application-managed banking sessions.
 *
 * Only a trusted registration adapter may invoke this service
 * after verifying fresh authentication and MFA evidence.
 */
public final class SessionRegistrationService {

    private final BankingSessionStore sessionStore;

    private final SessionTimeoutPolicy timeoutPolicy;

    public SessionRegistrationService(
            BankingSessionStore sessionStore,
            SessionTimeoutPolicy timeoutPolicy
    ) {
        this.sessionStore = Objects.requireNonNull(
                sessionStore,
                "sessionStore"
        );

        this.timeoutPolicy = Objects.requireNonNull(
                timeoutPolicy,
                "timeoutPolicy"
        );
    }

    /**
     * Registers a session established through trusted authentication.
     *
     * This method does not independently authenticate the event sender.
     * That responsibility belongs to the trusted registration adapter.
     */
    public BankingSessionStore.RegistrationResult register(
            SessionIdentity identity,
            Instant authenticatedAt,
            String registrationEventId,
            long generation
    ) {

        // Reject structurally incomplete registration requests
        // before accessing the session store.
        if (identity == null
                || authenticatedAt == null
                || registrationEventId == null
                || registrationEventId.isBlank()
                || generation <= 0) {

            return BankingSessionStore
                    .RegistrationResult.REJECTED;
        }

        // Preserve the original authentication timestamp.
        // Using the current time could incorrectly extend
        // the maximum lifetime of a delayed registration.
        //
        // Freshness, replay protection and recovery-generation
        // validation must be enforced atomically by the store.
        BankingSessionStore.RegistrationResult result =
                sessionStore.register(
                        identity,
                        timeoutPolicy,
                        authenticatedAt,
                        registrationEventId,
                        generation
                );

        // An unexpected storage response must never be
        // interpreted as successful session registration.
        return result == null
                ? BankingSessionStore.RegistrationResult.UNAVAILABLE
                : result;
    }
}