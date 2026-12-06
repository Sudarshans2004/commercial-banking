package com.commercialbanking.security.session.application;

import com.commercialbanking.security.session.application.port.BankingSessionStore;
import com.commercialbanking.security.session.application.port.BankingSessionStore.AccessResult;
import com.commercialbanking.security.session.domain.SessionIdentity;

import java.util.Objects;

/**
 * Validates existing application-managed banking sessions.
 *
 * Validation does not create sessions or extend
 * their inactivity deadlines.
 */
public final class SessionValidationService {

    private final BankingSessionStore sessionStore;

    public SessionValidationService(
            BankingSessionStore sessionStore
    ) {

        this.sessionStore = Objects.requireNonNull(
                sessionStore,
                "sessionStore"
        );
    }

    /**
     * Determines whether an existing banking session
     * is eligible for further application authorization.
     *
     * The caller must establish a trusted authenticated
     * identity before invoking this method.
     */
    public AccessResult validate(SessionIdentity identity) {

        // An incomplete authenticated identity must
        // never be allowed to access banking resources.
        if (identity == null) {
            return AccessResult.IDENTITY_MISMATCH;
        }

        // The store atomically checks session ownership,
        // terminal status, deadlines and recovery generation.
        //
        // Validation must not update last activity.
        AccessResult result = sessionStore.validate(identity);

        // Unexpected storage responses must fail closed.
        // Only an explicit ACTIVE result permits further access.
        return result == null
                ? AccessResult.UNAVAILABLE
                : result;
    }
}