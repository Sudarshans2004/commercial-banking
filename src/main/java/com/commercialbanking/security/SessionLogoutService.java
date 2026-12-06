package com.commercialbanking.security;

import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import com.commercialbanking.security.session.application.port.BankingSessionStore;
import com.commercialbanking.security.session.domain.SessionIdentity;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import java.util.Objects;
import java.util.Optional;

@Service
public class SessionLogoutService {

    private final SessionTerminationProvider
            sessionTerminationProvider;
    private final Optional<BankingSessionStore>
            bankingSessionStore;

    public SessionLogoutService(
            SessionTerminationProvider sessionTerminationProvider
    ) {

        // Preserve compatibility with existing isolated tests
        // and the provider-only development configuration.
        this(
                sessionTerminationProvider,
                Optional.empty()
        );
    }

    @Autowired
    public SessionLogoutService(
            SessionTerminationProvider sessionTerminationProvider,

            @Value("${app.identity.events.enabled:false}")
            boolean sessionIntegrationEnabled,

            ObjectProvider<BankingSessionStore> sessionStoreProvider
    ) {

        // Redis revocation is mandatory when session
        // integration is enabled.
        //
        // Missing Redis infrastructure must cause startup
        // failure rather than silently bypassing revocation.
        this(
                sessionTerminationProvider,
                sessionIntegrationEnabled
                        ? Optional.of(sessionStoreProvider.getObject())
                        : Optional.empty()
        );
    }

    SessionLogoutService(
            SessionTerminationProvider sessionTerminationProvider,
            Optional<BankingSessionStore> bankingSessionStore
    ) {

        this.sessionTerminationProvider =
                Objects.requireNonNull(sessionTerminationProvider);

        this.bankingSessionStore =
                Objects.requireNonNull(bankingSessionStore);
    }

    public void logout(
            JwtAuthenticationToken authentication
    ) {

        if (authentication == null
                || !authentication.isAuthenticated()) {

            throw new InvalidBearerTokenException(
                    "Authenticated session is required"
            );
        }

        Jwt jwt = authentication.getToken();

        var issuer = jwt.getIssuer();

        String subject = jwt.getSubject();

        Object sessionClaim = jwt.getClaims().get("sid");

        if (issuer == null
                || subject == null
                || subject.isBlank()
                || !(sessionClaim instanceof String sessionId)
                || sessionId.isBlank()) {

            throw new InvalidBearerTokenException(
                    "Required session claims are missing or invalid"
            );
        }

        // Construct the banking session identity using only
// claims from the authenticated JWT.
        SessionIdentity identity = new SessionIdentity(
                issuer.toString(),
                subject,
                sessionId
        );

// When Redis integration is disabled, preserve the
// existing provider-only logout behavior.
        boolean localRevocationConfirmed = true;

        if (bankingSessionStore.isPresent()) {

            // Revoke the banking session before contacting Keycloak.
            // This prevents further banking access even if provider
            // termination subsequently fails.
            BankingSessionStore.RevocationResult result =
                    bankingSessionStore.get().revoke(identity);

            // Never terminate a session when its stored ownership
            // conflicts with the authenticated identity.
            if (result ==
                    BankingSessionStore.RevocationResult.IDENTITY_MISMATCH) {

                throw new InvalidBearerTokenException(
                        "Banking session identity mismatch"
                );
            }

            // An already terminal session must remain terminal.
            // Unexpected or unavailable responses are not success.
            localRevocationConfirmed =
                    result == BankingSessionStore.RevocationResult.REVOKED
                            || result ==
                            BankingSessionStore.RevocationResult.ALREADY_TERMINAL;
        }

// Attempt provider termination even if Redis revocation
// could not be confirmed.
//
// Successful provider termination can still prevent
// further access through provider session verification.
        SessionTerminationStatus status =
                sessionTerminationProvider.terminate(
                        issuer.toString(),
                        sessionId
                );

// Report successful logout only when all required
// session termination operations are confirmed.
        if (!localRevocationConfirmed
                || status != SessionTerminationStatus.TERMINATED) {

            throw new AuthenticationServiceException(
                    "Session termination could not be confirmed"
            );
        }

        if (status != SessionTerminationStatus.TERMINATED) {

            throw new AuthenticationServiceException(
                    "Session termination could not be confirmed"
            );
        }
    }
}