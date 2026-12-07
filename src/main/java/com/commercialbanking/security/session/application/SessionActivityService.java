package com.commercialbanking.security.session.application;

import com.commercialbanking.security.session.application.port.BankingSessionStore;
import com.commercialbanking.security.session.application.port.BankingSessionStore.AccessResult;
import com.commercialbanking.security.session.domain.SessionIdentity;

import java.util.Objects;

/**
 * Coordinates qualifying activity updates for existing
 * application-managed banking sessions.
 *
 * This service must never create or reactivate a session.
 */
public final class SessionActivityService {

    private final BankingSessionStore sessionStore;

    public SessionActivityService(
            BankingSessionStore sessionStore
    ) {

        this.sessionStore = Objects.requireNonNull(
                sessionStore,
                "sessionStore"
        );
    }

    /**
     * Records qualifying activity for an authenticated session.
     *
     * The caller must establish authentication, business
     * authorization and activity eligibility before invocation.
     *
     * Automatic refresh and background polling must not
     * invoke this operation.
     */
    public AccessResult recordActivity(
            SessionIdentity identity
    ) {

        // Reject missing session identity before attempting
        // to modify session state.
        if (identity == null) {
            return AccessResult.IDENTITY_MISMATCH;
        }

        // Validation and activity update must occur within
        // one atomic storage operation.
        //
        // A separate validate-then-update sequence could
        // introduce a race condition with logout or expiration.
        AccessResult result =
                sessionStore.recordActivity(identity);

        // Unexpected storage responses must fail closed.
        // Only an explicit ACTIVE result confirms that
        // the activity operation was accepted.
        return result == null
                ? AccessResult.UNAVAILABLE
                : result;
    }
}