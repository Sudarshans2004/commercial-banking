package com.commercialbanking.keycloak.events;

import org.junit.jupiter.api.Test;

import org.keycloak.events.Details;
import org.keycloak.events.Event;
import org.keycloak.events.EventType;
import org.keycloak.models.AuthenticationExecutionModel;
import org.keycloak.models.ClientModel;
import org.keycloak.models.KeycloakContext;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakTransactionManager;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.sessions.AuthenticationSessionModel;
import org.keycloak.sessions.RootAuthenticationSessionModel;
import org.keycloak.sessions.CommonClientSessionModel.ExecutionStatus;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CurrentFlowEvidenceProbeTest {

    @Test
    void shouldSkipRefreshTokenEvent() {

        var session = mock(KeycloakSession.class);
        var event = mock(Event.class);

        when(event.getType())
                .thenReturn(EventType.REFRESH_TOKEN);

        String result =
                CurrentFlowEvidenceProbe.inspect(session, event);

        assertEquals(
                " currentFlowStatus=SKIPPED",
                result
        );

        // Refresh must not trigger current-flow inspection.
        verifyNoInteractions(session);
    }

    @Test
    void shouldSkipFailedLogin() {

        var session = mock(KeycloakSession.class);
        var event = mock(Event.class);

        when(event.getType()).thenReturn(EventType.LOGIN);
        when(event.getError()).thenReturn("invalid_credentials");

        String result =
                CurrentFlowEvidenceProbe.inspect(session, event);

        assertEquals(
                " currentFlowStatus=SKIPPED",
                result
        );

        verifyNoInteractions(session);
    }

    @Test
    void shouldRejectInspectionWithoutActiveTransaction() {

        var session = mock(KeycloakSession.class);
        var transaction = mock(KeycloakTransactionManager.class);
        var event = mock(Event.class);

        when(event.getType()).thenReturn(EventType.LOGIN);

        when(session.getTransactionManager())
                .thenReturn(transaction);

        when(transaction.isActive()).thenReturn(false);

        String result =
                CurrentFlowEvidenceProbe.inspect(session, event);

        assertEquals(
                " currentFlowStatus=NO_TRANSACTION",
                result
        );

        verify(session, never()).getContext();
    }

    @Test
    void shouldHandleMissingAuthenticationSession() {

        var session = mock(KeycloakSession.class);
        var transaction = mock(KeycloakTransactionManager.class);
        var context = mock(KeycloakContext.class);
        var event = mock(Event.class);

        when(event.getType()).thenReturn(EventType.LOGIN);

        when(session.getTransactionManager())
                .thenReturn(transaction);

        when(transaction.isActive()).thenReturn(true);

        when(session.getContext()).thenReturn(context);

        when(context.getAuthenticationSession())
                .thenReturn(null);

        String result =
                CurrentFlowEvidenceProbe.inspect(session, event);

        assertEquals(
                " currentFlowStatus=UNAVAILABLE",
                result
        );
    }

    @Test
    void shouldObserveSuccessfulPasswordAndOtpExecutions() {

        var session = mock(KeycloakSession.class);
        var transaction = mock(KeycloakTransactionManager.class);
        var context = mock(KeycloakContext.class);

        var authSession = mock(AuthenticationSessionModel.class);
        var rootSession = mock(RootAuthenticationSessionModel.class);
        var realm = mock(RealmModel.class);
        var user = mock(UserModel.class);
        var client = mock(ClientModel.class);

        var password = mock(AuthenticationExecutionModel.class);
        var otp = mock(AuthenticationExecutionModel.class);

        var event = mock(Event.class);

        when(event.getType()).thenReturn(EventType.LOGIN);
        when(event.getRealmName()).thenReturn("bank-staff");
        when(event.getRealmId()).thenReturn("realm-test");
        when(event.getUserId()).thenReturn("user-test");
        when(event.getClientId()).thenReturn("banking-postman-dev");

        when(event.getDetails()).thenReturn(
                Map.of(Details.CODE_ID, "root-test")
        );

        when(session.getTransactionManager())
                .thenReturn(transaction);

        when(transaction.isActive()).thenReturn(true);

        when(session.getContext()).thenReturn(context);

        when(context.getAuthenticationSession())
                .thenReturn(authSession);

        when(authSession.getRealm()).thenReturn(realm);
        when(authSession.getAuthenticatedUser()).thenReturn(user);
        when(authSession.getClient()).thenReturn(client);
        when(authSession.getParentSession()).thenReturn(rootSession);
        when(authSession.getTabId()).thenReturn("tab-test");

        when(realm.getId()).thenReturn("realm-test");
        when(realm.getName()).thenReturn("bank-staff");
        when(user.getId()).thenReturn("user-test");
        when(client.getClientId()).thenReturn("banking-postman-dev");
        when(rootSession.getId()).thenReturn("root-test");

        // Simulate UUIDs belonging to this environment.
        when(authSession.getExecutionStatus()).thenReturn(
                Map.of(
                        "password-execution", ExecutionStatus.SUCCESS,
                        "otp-execution", ExecutionStatus.SUCCESS
                )
        );

        when(realm.getAuthenticationExecutionById(
                "password-execution"
        )).thenReturn(password);

        when(realm.getAuthenticationExecutionById(
                "otp-execution"
        )).thenReturn(otp);

        when(password.getAuthenticator())
                .thenReturn("auth-username-password-form");

        when(otp.getAuthenticator())
                .thenReturn("auth-otp-form");

        when(authSession.getAuthNote("authn.credentials"))
                .thenReturn("[\"password\",\"otp\"]");

        String result =
                CurrentFlowEvidenceProbe.inspect(session, event);

        assertAll(
                () -> assertTrue(result.contains(
                        "currentFlowStatus=AVAILABLE")),

                () -> assertTrue(result.contains(
                        "executionCount=2")),

                () -> assertTrue(result.contains(
                        "passwordExecutionSuccessful=true")),

                () -> assertTrue(result.contains(
                        "otpExecutionSuccessful=true")),

                () -> assertTrue(result.contains(
                        "credentialNoteValid=true")),

                () -> assertTrue(result.contains(
                        "currentPasswordPresent=true")),

                () -> assertTrue(result.contains(
                        "currentOtpPresent=true")),

                () -> assertTrue(result.contains(
                        "realmMatches=true")),

                () -> assertTrue(result.contains(
                        "userMatches=true")),

                () -> assertTrue(result.contains(
                        "clientMatches=true")),

                () -> assertTrue(result.contains(
                        "rootSessionMatches=true")),

                () -> assertTrue(result.contains(
                        "tabIdPresent=true"))
        );

        // Raw authentication identifiers must not appear
        // in the generated diagnostic message.
        assertFalse(result.contains("user-test"));
        assertFalse(result.contains("root-test"));
        assertFalse(result.contains("tab-test"));
    }

    @Test
    void shouldHandleAuthenticationSessionReadFailure() {

        var session = mock(KeycloakSession.class);
        var transaction = mock(KeycloakTransactionManager.class);
        var context = mock(KeycloakContext.class);
        var event = mock(Event.class);

        when(event.getType()).thenReturn(EventType.LOGIN);

        when(session.getTransactionManager())
                .thenReturn(transaction);

        when(transaction.isActive()).thenReturn(true);

        when(session.getContext()).thenReturn(context);

        when(context.getAuthenticationSession())
                .thenThrow(
                        new IllegalStateException("internal details")
                );

        String result =
                CurrentFlowEvidenceProbe.inspect(session, event);

        assertEquals(
                " currentFlowStatus=ERROR",
                result
        );

        assertFalse(result.contains("internal details"));
    }
}