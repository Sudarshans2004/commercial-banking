package com.commercialbanking.keycloak.events;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.keycloak.events.Event;
import org.keycloak.events.EventType;
import org.keycloak.models.AuthenticationExecutionModel;
import org.keycloak.models.AuthenticatorConfigModel;
import org.keycloak.models.Constants;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakTransactionManager;
import org.keycloak.models.RealmModel;
import org.keycloak.models.RealmProvider;
import org.keycloak.models.UserModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.models.UserSessionProvider;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class KeycloakSessionEvidenceReaderTest {

    private KeycloakSession session;
    private KeycloakTransactionManager transactionManager;
    private RealmProvider realms;
    private UserSessionProvider sessions;
    private RealmModel realm;
    private UserSessionModel userSession;
    private UserModel user;

    private KeycloakSessionEvidenceReader reader;

    private Event event;

    @BeforeEach
    void setUp() {

        session = mock(KeycloakSession.class);

        transactionManager =
                mock(KeycloakTransactionManager.class);

        realms = mock(RealmProvider.class);

        sessions = mock(UserSessionProvider.class);

        realm = mock(RealmModel.class);

        userSession = mock(UserSessionModel.class);

        user = mock(UserModel.class);

        reader = new KeycloakSessionEvidenceReader(session);

        event = new Event();

        event.setType(EventType.LOGIN);
        event.setRealmId("realm-1");
        event.setRealmName("company");
        event.setClientId("banking-postman-dev");
        event.setUserId("user-1");
        event.setSessionId("session-1");

        when(session.getTransactionManager())
                .thenReturn(transactionManager);

        when(transactionManager.isActive())
                .thenReturn(true);

        when(session.realms()).thenReturn(realms);

        when(session.sessions()).thenReturn(sessions);

        when(realms.getRealm("realm-1"))
                .thenReturn(realm);

        when(realm.getId()).thenReturn("realm-1");

        when(realm.getName()).thenReturn("company");

        when(sessions.getUserSession(realm, "session-1"))
                .thenReturn(userSession);

        when(userSession.getId()).thenReturn("session-1");

        when(userSession.getRealm()).thenReturn(realm);

        when(userSession.getUser()).thenReturn(user);

        when(userSession.getState())
                .thenReturn(UserSessionModel.State.LOGGED_IN);

        when(userSession.getStarted())
                .thenReturn(1000);

        when(user.getId()).thenReturn("user-1");
    }

    @Test
    void extractsPasswordAndOtpEvidence() {

        setNote("""
                {
                    "password-execution": 998,
                    "otp-execution": 1000
                }
                """);

        configureExecution(
                "password-execution",
                "pwd"
        );

        configureExecution(
                "otp-execution",
                "otp"
        );

        var evidence = reader.read(event).orElseThrow();

        // The reader preserves actual execution timestamps.
        assertEquals(1000, evidence.sessionStartedAt());

        assertEquals(998, evidence.passwordCompletedAt());

        assertEquals(1000, evidence.otpCompletedAt());

        assertTrue(evidence.passwordPresent());

        assertTrue(evidence.otpPresent());
    }

    @Test
    void doesNotInventMissingOtpEvidence() {

        setNote("""
                {
                    "password-execution": 998
                }
                """);

        configureExecution("password-execution", "pwd");

        var evidence = reader.read(event).orElseThrow();

        assertTrue(evidence.passwordPresent());

        assertFalse(evidence.otpPresent());

        assertEquals(0, evidence.otpCompletedAt());
    }

    @Test
    void rejectsMissingUserSession() {

        when(sessions.getUserSession(realm, "session-1"))
                .thenReturn(null);

        assertTrue(reader.read(event).isEmpty());
    }

    @Test
    void rejectsDifferentUser() {

        when(user.getId()).thenReturn("another-user");

        assertTrue(reader.read(event).isEmpty());
    }

    @Test
    void rejectsDifferentSession() {

        when(userSession.getId())
                .thenReturn("another-session");

        assertTrue(reader.read(event).isEmpty());
    }

    @Test
    void rejectsOfflineSession() {

        when(userSession.isOffline()).thenReturn(true);

        assertTrue(reader.read(event).isEmpty());
    }

    @Test
    void rejectsLoggedOutSession() {

        when(userSession.getState())
                .thenReturn(
                        UserSessionModel.State.LOGGED_OUT
                );

        assertTrue(reader.read(event).isEmpty());
    }

    @Test
    void rejectsMissingAuthenticationNote() {

        setNote(null);

        assertTrue(reader.read(event).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "invalid-json",
            "[]",
            "{\"execution\": -100}",
            "{\"execution\": \"1000\"}",
            "{\"execution\": 1000.5}",
            "{\"execution\": 1000, \"execution\": 2000}"
    })
    void rejectsMalformedAuthenticationEvidence(String note) {

        setNote(note);

        assertTrue(reader.read(event).isEmpty());
    }

    @Test
    void rejectsMasterRealm() {

        event.setRealmName("master");

        assertTrue(reader.read(event).isEmpty());

        verifyNoInteractions(realms, sessions);
    }

    @Test
    void rejectsUnapprovedClient() {

        event.setClientId("another-client");

        assertTrue(reader.read(event).isEmpty());

        verifyNoInteractions(realms, sessions);
    }

    @Test
    void rejectsInactiveTransaction() {

        when(transactionManager.isActive())
                .thenReturn(false);

        assertTrue(reader.read(event).isEmpty());

        verifyNoInteractions(realms, sessions);
    }

    @Test
    void ignoresLogoutEvent() {

        event.setType(EventType.LOGOUT);

        assertTrue(reader.read(event).isEmpty());

        verifyNoInteractions(realms, sessions);
    }

    @Test
    void readsRefreshEvidenceWithoutChangingSession() {

        event.setType(EventType.REFRESH_TOKEN);

        setNote("""
                {
                    "password-execution": 998,
                    "otp-execution": 1000
                }
                """);

        configureExecution("password-execution", "pwd");

        configureExecution("otp-execution", "otp");

        var evidence = reader.read(event).orElseThrow();

        assertEquals(1000, evidence.sessionStartedAt());

        assertTrue(evidence.passwordPresent());

        assertTrue(evidence.otpPresent());

        // Evidence extraction must remain read-only.
        verify(userSession, never())
                .setNote(anyString(), anyString());

        verify(userSession, never())
                .setLastSessionRefresh(anyInt());
    }

    private void setNote(String note) {

        when(userSession.getNote(
                Constants.AUTHENTICATORS_COMPLETED
        )).thenReturn(note);
    }

    private void configureExecution(
            String executionId,
            String reference
    ) {

        var execution =
                mock(AuthenticationExecutionModel.class);

        var config =
                mock(AuthenticatorConfigModel.class);

        String configId = executionId + "-config";

        when(realm.getAuthenticationExecutionById(executionId))
                .thenReturn(execution);

        when(execution.getAuthenticatorConfig())
                .thenReturn(configId);

        when(realm.getAuthenticatorConfigById(configId))
                .thenReturn(config);

        when(config.getConfig())
                .thenReturn(
                        Map.of(
                                Constants
                                        .AUTHENTICATION_EXECUTION_REFERENCE_VALUE,
                                reference
                        )
                );
    }
}