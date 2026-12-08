package com.commercialbanking.user.security;

import com.commercialbanking.security.CurrentCompanyIdentity;

import com.commercialbanking.security.session.application.SessionActivityService;
import com.commercialbanking.security.session.application.port.BankingSessionStore;
import com.commercialbanking.security.session.application.port.BankingSessionStore.AccessResult;
import com.commercialbanking.security.session.domain.SessionIdentity;

import com.commercialbanking.user.application.MemberCommandException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.context.SecurityContextHolder;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RedisCompanyUserSessionActivityTest {

    private static final String ISSUER =
            "http://localhost:8180/realms/company";

    private static final String SUBJECT =
            "company-admin-101";

    private static final String SESSION_ID =
            "session-001";

    private static final SessionIdentity IDENTITY =
            new SessionIdentity(
                    ISSUER,
                    SUBJECT,
                    SESSION_ID
            );

    private final BankingSessionStore store =
            mock(BankingSessionStore.class);

    // Reuse the actual shared session activity service.
    private final SessionActivityService activityService =
            new SessionActivityService(store);

    // Reuse the actual company identity resolver.
    private final CurrentCompanyIdentity currentIdentity =
            new CurrentCompanyIdentity(ISSUER);


    @AfterEach
    void clearAuthentication() {

        // Prevent authentication leaking between tests.
        SecurityContextHolder.clearContext();
    }


    @Test
    void recordsActivityForAuthenticatedCompanySession() {

        authenticate(ISSUER, SESSION_ID);

        when(store.recordActivity(IDENTITY))
                .thenReturn(AccessResult.ACTIVE);

        var adapter = adapter(true);

        assertDoesNotThrow(
                adapter::recordCreationActivity
        );

        // Exactly one activity operation must use the
        // authenticated issuer, subject and session ID.
        verify(store).recordActivity(IDENTITY);

        // Do not perform a separate validation operation.
        // The shared activity operation validates atomically.
        verifyNoMoreInteractions(store);
    }


    @ParameterizedTest
    @EnumSource(
            value = AccessResult.class,
            names = {
                    "IDLE_EXPIRED",
                    "ABSOLUTE_EXPIRED",
                    "REVOKED",
                    "NOT_FOUND",
                    "IDENTITY_MISMATCH"
            }
    )
    void rejectsInactiveSessions(AccessResult result) {

        authenticate(ISSUER, SESSION_ID);

        when(store.recordActivity(IDENTITY))
                .thenReturn(result);

        var adapter = adapter(true);

        // Terminal or missing sessions must not authorize
        // the company administration command.
        assertThrows(
                InvalidBearerTokenException.class,
                adapter::recordCreationActivity
        );

        verify(store).recordActivity(IDENTITY);

        // Confirm that no session registration or
        // additional storage operation occurred.
        verifyNoMoreInteractions(store);
    }


    @ParameterizedTest
    @EnumSource(
            value = AccessResult.class,
            names = {
                    "UNAVAILABLE",
                    "INVALID_STATE"
            }
    )
    void failsClosedWhenSessionStateIsUnavailable(
            AccessResult result) {

        authenticate(ISSUER, SESSION_ID);

        when(store.recordActivity(IDENTITY))
                .thenReturn(result);

        var adapter = adapter(true);

        var exception = assertThrows(
                MemberCommandException.class,
                adapter::recordCreationActivity
        );

        // A storage failure must return a safe HTTP 503
        // rather than being treated as an active session.
        assertEquals(503, exception.getStatus());

        assertEquals(
                "DEPENDENCY_UNAVAILABLE",
                exception.getCode()
        );
    }


    @Test
    void rejectsMissingSessionId() {

        // JWT contains a company identity but no sid claim.
        authenticate(ISSUER, null);

        var adapter = adapter(true);

        assertThrows(
                InvalidBearerTokenException.class,
                adapter::recordCreationActivity
        );

        // Invalid identity must not reach Redis.
        verifyNoInteractions(store);
    }


    @Test
    void rejectsUnauthenticatedRequest() {

        var adapter = adapter(true);

        assertThrows(
                AuthenticationCredentialsNotFoundException.class,
                adapter::recordCreationActivity
        );

        verifyNoInteractions(store);
    }


    @Test
    void rejectsBankStaffIdentity() {

        authenticate(
                "http://localhost:8180/realms/bank-staff",
                SESSION_ID
        );

        var adapter = adapter(true);

        // A bank-staff identity cannot record activity
        // through a company administration command.
        assertThrows(
                AccessDeniedException.class,
                adapter::recordCreationActivity
        );

        verifyNoInteractions(store);
    }


    @Test
    void skipsRedisWhenIntegrationIsExplicitlyDisabled() {

        var adapter = adapter(false);

        assertDoesNotThrow(
                adapter::recordCreationActivity
        );

        verifyNoInteractions(store);
    }


    @Test
    void enabledIntegrationRequiresActivityService() {

        var provider = activityProvider();

        when(provider.getObject())
                .thenThrow(
                        new NoSuchBeanDefinitionException(
                                SessionActivityService.class
                        )
                );

        // Enabling session integration without its required
        // service must fail instead of bypassing security.
        assertThrows(
                NoSuchBeanDefinitionException.class,
                () -> new RedisCompanyUserSessionActivity(
                        currentIdentity,
                        true,
                        provider
                )
        );
    }


    /**
     * Creates the adapter with controlled configuration.
     */
    private RedisCompanyUserSessionActivity adapter(
            boolean enabled) {

        var provider = activityProvider();

        when(provider.getObject())
                .thenReturn(activityService);

        return new RedisCompanyUserSessionActivity(
                currentIdentity,
                enabled,
                provider
        );
    }


    @SuppressWarnings("unchecked")
    private ObjectProvider<SessionActivityService>
    activityProvider() {

        return mock(ObjectProvider.class);
    }


    /**
     * Establishes a test-only authenticated JWT.
     *
     * This does not represent a real signed Keycloak token.
     * Authentication itself is tested separately.
     */
    private void authenticate(
            String issuer,
            String sessionId) {

        var builder = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .issuer(issuer)
                .subject(SUBJECT);

        if (sessionId != null) {

            builder.claim("sid", sessionId);
        }

        var authentication =
                new JwtAuthenticationToken(
                        builder.build(),
                        List.of()
                );

        SecurityContextHolder.getContext()
                .setAuthentication(authentication);
    }
}