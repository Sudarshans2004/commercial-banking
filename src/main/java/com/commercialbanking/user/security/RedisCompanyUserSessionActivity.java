package com.commercialbanking.user.security;

import com.commercialbanking.security.CurrentCompanyIdentity;
import com.commercialbanking.security.session.application.SessionActivityService;
import com.commercialbanking.security.session.domain.SessionIdentity;

import com.commercialbanking.user.application.MemberCommandException;
import com.commercialbanking.user.application.port.CompanyUserSessionActivity;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
public class RedisCompanyUserSessionActivity
        implements CompanyUserSessionActivity {

    private final CurrentCompanyIdentity currentIdentity;

    private final boolean sessionIntegrationEnabled;

    private final SessionActivityService activityService;

    public RedisCompanyUserSessionActivity(

            CurrentCompanyIdentity currentIdentity,

            @Value("${app.identity.events.enabled:false}")
            boolean sessionIntegrationEnabled,

            ObjectProvider<SessionActivityService> activityProvider) {

        this.currentIdentity = currentIdentity;

        this.sessionIntegrationEnabled =
                sessionIntegrationEnabled;

        // Follow the existing FoundationSecurity configuration.
        // When session integration is enabled, the required
        // activity service must be available at startup.
        this.activityService = sessionIntegrationEnabled
                ? activityProvider.getObject()
                : null;
    }

    @Override
    public void recordCreationActivity() {

        // Preserve the existing explicitly disabled
        // session integration configuration.
        if (!sessionIntegrationEnabled) {
            return;
        }


        // STEP 1:
        // Resolve the authenticated company identity.
        // This also rejects identities from the bank-staff realm.
        var identity = currentIdentity.requireIdentity();


        // STEP 2:
        // Obtain the authenticated JWT from Spring Security.
        // Never accept session identifiers from request JSON.
        var authentication = SecurityContextHolder
                .getContext()
                .getAuthentication();

        if (!(authentication instanceof JwtAuthenticationToken jwt)
                || !jwt.isAuthenticated()) {

            throw new InvalidBearerTokenException(
                    "Authenticated banking session is required"
            );
        }


        // STEP 3:
        // Extract the existing identity-provider session ID.
        // The sid claim identifies the individual login session.
        Object sessionClaim = jwt.getToken()
                .getClaims()
                .get("sid");

        if (!(sessionClaim instanceof String sessionId)
                || sessionId.isBlank()) {

            throw new InvalidBearerTokenException(
                    "Required banking session identity is missing"
            );
        }


        // STEP 4:
        // Construct the same session identity used during
        // Developer 1's authentication and registration processes.
        SessionIdentity sessionIdentity =
                new SessionIdentity(
                        identity.issuer(),
                        identity.subject(),
                        sessionId
                );


        // STEP 5:
        // Delegate atomic validation and activity recording
        // to the existing shared session-management service.
        var result = activityService.recordActivity(
                sessionIdentity
        );


        // STEP 6:
        // Only an explicit ACTIVE result permits continuation.
        switch (result) {

            case ACTIVE -> {

                // The existing session accepted the activity.
                // Its inactivity deadline has been updated
                // according to the shared timeout policy.
            }

            case UNAVAILABLE, INVALID_STATE -> {

                // Return the existing safe dependency error.
                // Never continue when session state cannot
                // be evaluated reliably.
                throw MemberCommandException.unavailable();
            }

            default -> {

                // Missing, expired, revoked or mismatched
                // sessions must never be recreated or extended.
                throw new InvalidBearerTokenException(
                        "Banking session is inactive"
                );
            }
        }
    }
}