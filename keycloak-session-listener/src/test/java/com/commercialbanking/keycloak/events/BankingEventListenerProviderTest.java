package com.commercialbanking.keycloak.events;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.keycloak.events.Event;
import org.keycloak.events.EventType;
import org.keycloak.events.admin.AdminEvent;
import org.keycloak.events.admin.OperationType;
import org.keycloak.events.admin.ResourceType;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakTransaction;
import org.keycloak.models.KeycloakTransactionManager;

import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.Optional;

@ExtendWith(MockitoExtension.class)
class BankingEventListenerProviderTest {

    @Mock
    private KeycloakSession session;

    @Mock
    private KeycloakTransactionManager transactionManager;

    @Mock
    private Consumer<String> diagnosticSink;
    @Mock
    private KeycloakSessionEvidenceReader evidenceReader;

    private BankingEventListenerProvider provider;

    @BeforeEach
    void setUp() {

        provider = new BankingEventListenerProvider(
                session,
                diagnosticSink,
                evidenceReader
        );
    }

    @ParameterizedTest
    @EnumSource(
            value = EventType.class,
            names = {
                    "LOGIN",
                    "CODE_TO_TOKEN",
                    "REFRESH_TOKEN"
            }
    )
    void logsRelevantUserEventsAfterCommit(
            EventType type
    ) {

        enableTransaction();

        Event event = userEvent(type, "bank-staff");

        provider.onEvent(event);

        // No diagnostic output before the transaction commits.
        verifyNoInteractions(diagnosticSink);

        KeycloakTransaction callback = captureCallback();

        callback.begin();
        callback.commit();

        ArgumentCaptor<String> message =
                ArgumentCaptor.forClass(String.class);

        verify(diagnosticSink).accept(message.capture());

        String output = message.getValue();

        assertTrue(output.contains("type=" + type.name()));
        assertTrue(output.contains("realm=bank-staff"));
        assertTrue(output.contains("userIdPresent=true"));
        assertTrue(output.contains("sessionIdPresent=true"));

        // Ensure sensitive identifiers and event details
        // are never included in diagnostic output.
        assertFalse(output.contains("test-user-id"));
        assertFalse(output.contains("test-session-id"));
        assertFalse(output.contains("test-secret-token"));
    }

    @Test
    void observesCompanyLogoutWithoutClientId() {

        enableTransaction();

        Event event = userEvent(
                EventType.LOGOUT,
                "company"
        );

        event.setClientId(null);

        provider.onEvent(event);

        KeycloakTransaction callback = captureCallback();

        callback.begin();
        callback.commit();

        verify(diagnosticSink).accept(
                argThat(message ->
                        message.contains("type=LOGOUT")
                                && message.contains(
                                "realm=company"
                        )
                )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "master",
            "unknown-realm"
    })
    void ignoresUnapprovedRealms(String realm) {

        provider.onEvent(
                userEvent(EventType.LOGIN, realm)
        );

        verifyNoInteractions(session, diagnosticSink);
    }

    @Test
    void ignoresUnapprovedAuthenticationClient() {

        Event event = userEvent(
                EventType.LOGIN,
                "company"
        );

        event.setClientId("unapproved-client");

        provider.onEvent(event);

        verifyNoInteractions(session, diagnosticSink);
    }

    @Test
    void ignoresFailedLogin() {

        Event event = userEvent(
                EventType.LOGIN_ERROR,
                "company"
        );

        event.setError("invalid_credentials");

        provider.onEvent(event);

        verifyNoInteractions(session, diagnosticSink);
    }

    @Test
    void ignoresUnrelatedUserEvent() {

        provider.onEvent(
                userEvent(
                        EventType.UPDATE_PASSWORD,
                        "company"
                )
        );

        verifyNoInteractions(session, diagnosticSink);
    }

    @Test
    void doesNotLogWhenTransactionRollsBack() {

        enableTransaction();

        provider.onEvent(
                userEvent(
                        EventType.LOGIN,
                        "company"
                )
        );

        KeycloakTransaction callback = captureCallback();

        callback.begin();
        callback.rollback();

        // Rolled-back authentication must not be
        // reported as a committed observation.
        verifyNoInteractions(diagnosticSink);
    }

    @Test
    void observesAdministrativeSessionDeletion() {

        enableTransaction();

        AdminEvent event = new AdminEvent();

        event.setRealmName("company");
        event.setResourceType(ResourceType.USER_SESSION);
        event.setOperationType(OperationType.DELETE);
        event.setResourcePath("sessions/test-session-id");
        event.setRepresentation("sensitive-representation");

        provider.onEvent(event, true);

        verifyNoInteractions(diagnosticSink);

        KeycloakTransaction callback = captureCallback();

        callback.begin();
        callback.commit();

        ArgumentCaptor<String> message =
                ArgumentCaptor.forClass(String.class);

        verify(diagnosticSink).accept(message.capture());

        String output = message.getValue();

        assertTrue(output.contains("BANKING_ADMIN_EVENT"));
        assertTrue(output.contains("resource=USER_SESSION"));
        assertTrue(output.contains("operation=DELETE"));

        assertFalse(output.contains("test-session-id"));
        assertFalse(output.contains("sensitive-representation"));
        assertTrue(
                output.contains("resourcePathValid=true")
        );

        assertTrue(
                output.contains("targetSessionIdExtracted=true")
        );
    }

    @Test
    void ignoresUnrelatedAdministrativeOperation() {

        AdminEvent event = new AdminEvent();

        event.setRealmName("company");
        event.setResourceType(ResourceType.USER);
        event.setOperationType(OperationType.UPDATE);

        provider.onEvent(event, true);

        verifyNoInteractions(session, diagnosticSink);
    }

    @Test
    void ignoresEventWithoutActiveTransaction() {

        when(session.getTransactionManager())
                .thenReturn(transactionManager);

        when(transactionManager.isActive())
                .thenReturn(false);

        provider.onEvent(
                userEvent(
                        EventType.LOGIN,
                        "company"
                )
        );

        verify(transactionManager, never())
                .enlistAfterCompletion(any());

        verifyNoInteractions(diagnosticSink);
    }
    @Test
    void includesAuthenticationEvidenceAfterCommit() {

        enableTransaction();

        Event event = userEvent(
                EventType.LOGIN,
                "company"
        );

        var evidence =
                new KeycloakSessionEvidenceReader.Evidence(
                        1000,
                        998,
                        1000
                );

        when(evidenceReader.read(event))
                .thenReturn(Optional.of(evidence));

        provider.onEvent(event);

        // Evidence must be captured before the transaction
        // completes, but logging must wait until commit.
        verify(evidenceReader).read(event);

        verifyNoInteractions(diagnosticSink);

        KeycloakTransaction callback = captureCallback();

        callback.begin();
        callback.commit();

        ArgumentCaptor<String> message =
                ArgumentCaptor.forClass(String.class);

        verify(diagnosticSink).accept(message.capture());

        String output = message.getValue();

        assertTrue(output.contains("evidenceStatus=AVAILABLE"));

        assertTrue(output.contains("sessionStartedAt=1000"));

        assertTrue(output.contains("passwordCompletedAt=998"));

        assertTrue(output.contains("otpCompletedAt=1000"));

        assertTrue(output.contains("passwordPresent=true"));

        assertTrue(output.contains("otpPresent=true"));

        // The callback must not read transaction-scoped
        // authentication evidence a second time.
        verifyNoMoreInteractions(evidenceReader);
    }
    @Test
    void logsUnavailableAuthenticationEvidence() {

        enableTransaction();

        Event event = userEvent(
                EventType.CODE_TO_TOKEN,
                "company"
        );

        when(evidenceReader.read(event))
                .thenReturn(Optional.empty());

        provider.onEvent(event);

        KeycloakTransaction callback = captureCallback();

        callback.begin();
        callback.commit();

        verify(diagnosticSink).accept(
                argThat(message ->
                        message.contains(
                                "evidenceStatus=UNAVAILABLE"
                        )
                )
        );
    }
    @Test
    void handlesEvidenceReaderFailureWithoutLeakingDetails() {

        enableTransaction();

        Event event = userEvent(
                EventType.LOGIN,
                "company"
        );

        when(evidenceReader.read(event))
                .thenThrow(
                        new IllegalStateException(
                                "sensitive-session-information"
                        )
                );

        // Diagnostic extraction errors must not propagate
        // through our event listener.
        assertDoesNotThrow(() -> provider.onEvent(event));

        KeycloakTransaction callback = captureCallback();

        callback.begin();
        callback.commit();

        ArgumentCaptor<String> message =
                ArgumentCaptor.forClass(String.class);

        verify(diagnosticSink).accept(message.capture());

        String output = message.getValue();

        assertTrue(output.contains("evidenceStatus=ERROR"));

        assertFalse(
                output.contains(
                        "sensitive-session-information"
                )
        );
    }
    @Test
    void doesNotReadAuthenticationEvidenceDuringLogout() {

        enableTransaction();

        Event event = userEvent(
                EventType.LOGOUT,
                "company"
        );

        provider.onEvent(event);

        // A terminated session does not need authentication
        // evidence inspection.
        verifyNoInteractions(evidenceReader);

        KeycloakTransaction callback = captureCallback();

        callback.begin();
        callback.commit();

        verify(diagnosticSink).accept(
                argThat(message ->
                        message.contains("type=LOGOUT")
                                && !message.contains(
                                "evidenceStatus="
                        )
                )
        );
    }
    @Test
    void doesNotExtractSessionIdFromMalformedAdminPath() {

        enableTransaction();

        AdminEvent event = new AdminEvent();

        event.setRealmName("company");

        event.setResourceType(ResourceType.USER_SESSION);

        event.setOperationType(OperationType.DELETE);

        event.setResourcePath("sessions/invalid/extra");

        provider.onEvent(event, false);

        verifyNoInteractions(diagnosticSink);

        KeycloakTransaction callback = captureCallback();

        callback.begin();
        callback.commit();

        verify(diagnosticSink).accept(
                argThat(message ->
                        message.contains("resourcePathValid=false")
                                && message.contains(
                                "targetSessionIdExtracted=false"
                        )
                                && !message.contains(
                                "sessions/invalid/extra"
                        )
                )
        );
    }

    private void enableTransaction() {

        when(session.getTransactionManager())
                .thenReturn(transactionManager);

        when(transactionManager.isActive())
                .thenReturn(true);
    }

    private KeycloakTransaction captureCallback() {

        ArgumentCaptor<KeycloakTransaction> captor =
                ArgumentCaptor.forClass(
                        KeycloakTransaction.class
                );

        verify(transactionManager)
                .enlistAfterCompletion(captor.capture());

        return captor.getValue();
    }

    private Event userEvent(
            EventType type,
            String realm
    ) {

        Event event = new Event();

        event.setType(type);
        event.setRealmName(realm);
        event.setClientId("banking-postman-dev");
        event.setUserId("test-user-id");
        event.setSessionId("test-session-id");

        event.setDetails(
                Map.of("token", "test-secret-token")
        );

        return event;
    }
}