package com.commercialbanking.keycloak.events;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.keycloak.events.Event;
import org.keycloak.events.EventType;
import org.keycloak.models.Constants;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.UserSessionModel;

import java.io.IOException;
import java.util.Objects;
import java.util.Optional;

public final class KeycloakSessionEvidenceReader {

    private static final String BANKING_CLIENT =
            "banking-postman-dev";

    // Limit the size of internal evidence being parsed.
    private static final int MAX_NOTE_LENGTH = 16_384;

    private static final ObjectMapper JSON =
            new ObjectMapper()
                    .enable(
                            DeserializationFeature
                                    .FAIL_ON_READING_DUP_TREE_KEY
                    )
                    .enable(
                            DeserializationFeature
                                    .FAIL_ON_TRAILING_TOKENS
                    );

    private final KeycloakSession session;

    public KeycloakSessionEvidenceReader(
            KeycloakSession session
    ) {
        this.session = Objects.requireNonNull(session);
    }

    public Optional<Evidence> read(Event event) {

        // Preserve existing diagnostic behavior.
        return read(event, null);
    }

    private Optional<Evidence> read(
            Event event,
            CurrentFlowEvidenceProbe.VerifiedExecutions verified
    ) {

        if (!isSupportedEvent(event)) {
            return Optional.empty();
        }

        // Keycloak models must be read while their
        // owning transaction is still active.
        if (!session.getTransactionManager().isActive()) {
            return Optional.empty();
        }

        // Resolve the realm using its internal identifier,
        // rather than trusting only its display name.
        var realm = session.realms()
                .getRealm(event.getRealmId());

        if (realm == null
                || !event.getRealmId().equals(realm.getId())
                || !event.getRealmName().equals(realm.getName())) {

            return Optional.empty();
        }

        var userSession = session.sessions()
                .getUserSession(
                        realm,
                        event.getSessionId()
                );

        if (userSession == null) {
            return Optional.empty();
        }

        // Only inspect an online, logged-in session.
        if (userSession.isOffline()
                || userSession.getState()
                != UserSessionModel.State.LOGGED_IN) {

            return Optional.empty();
        }

        // Verify that the event and session refer
        // to the same realm and session identifier.
        if (!event.getSessionId().equals(userSession.getId())
                || userSession.getRealm() == null
                || !realm.getId().equals(
                userSession.getRealm().getId()
        )) {

            return Optional.empty();
        }

        var user = userSession.getUser();

        // Never associate evidence from one user
        // with another user's authentication event.
        if (user == null
                || !event.getUserId().equals(user.getId())) {

            return Optional.empty();
        }

        int sessionStartedAt = userSession.getStarted();

        if (sessionStartedAt <= 0) {
            return Optional.empty();
        }

        String note = userSession.getNote(
                Constants.AUTHENTICATORS_COMPLETED
        );

        if (!hasText(note)
                || note.length() > MAX_NOTE_LENGTH) {

            return Optional.empty();
        }

        try {

            JsonNode executions = JSON.readTree(note);

            if (executions == null
                    || !executions.isObject()) {

                return Optional.empty();
            }

            int passwordCompletedAt = 0;
            int otpCompletedAt = 0;

            var fields = executions.fields();

            while (fields.hasNext()) {

                var field = fields.next();

                String executionId = field.getKey();

                JsonNode timestamp = field.getValue();

                // Registration evidence must come from the exact
                // approved password and OTP executions.
                //
                // Diagnostic reads continue to inspect all executions.
                if (verified != null
                        && !executionId.equals(
                        verified.passwordExecutionId()
                )
                        && !executionId.equals(
                        verified.otpExecutionId()
                )) {

                    continue;
                }

                // Do not accept decimal, textual, negative
                // or overflowing execution timestamps.
                if (!hasText(executionId)
                        || !timestamp.isIntegralNumber()
                        || !timestamp.canConvertToInt()
                        || timestamp.intValue() <= 0) {

                    return Optional.empty();
                }

                var execution =
                        realm.getAuthenticationExecutionById(
                                executionId
                        );

                if (execution == null
                        || !hasText(
                        execution.getAuthenticatorConfig()
                )) {

                    continue;
                }

                var config = realm.getAuthenticatorConfigById(
                        execution.getAuthenticatorConfig()
                );

                if (config == null
                        || config.getConfig() == null) {

                    continue;
                }

                String reference = config.getConfig().get(
                        Constants
                                .AUTHENTICATION_EXECUTION_REFERENCE_VALUE
                );
                // The execution identifier and configured AMR reference
// must describe the same authentication method.
                if (verified != null) {

                    if (executionId.equals(
                            verified.passwordExecutionId()
                    ) && !"pwd".equals(reference)) {

                        return Optional.empty();
                    }

                    if (executionId.equals(
                            verified.otpExecutionId()
                    ) && !"otp".equals(reference)) {

                        return Optional.empty();
                    }
                }

                int completedAt = timestamp.intValue();

                // Capture the latest recorded timestamp
                // for each configured authentication method.
                //
                // A configured AMR reference alone does
                // not establish fresh MFA.
                if ("pwd".equals(reference)) {

                    passwordCompletedAt = Math.max(
                            passwordCompletedAt,
                            completedAt
                    );

                } else if ("otp".equals(reference)) {

                    otpCompletedAt = Math.max(
                            otpCompletedAt,
                            completedAt
                    );
                }
            }

            return Optional.of(
                    new Evidence(
                            sessionStartedAt,
                            passwordCompletedAt,
                            otpCompletedAt
                    )
            );

        } catch (IOException exception) {

            // Invalid evidence must not become a valid
            // session registration candidate.
            //
            // Do not log the raw session note or
            // parsing exception containing its contents.
            return Optional.empty();
        }
    }
    Optional<LoginEvidenceCandidate> readLoginCandidate(
            Event event
    ) {

        // Only successful interactive LOGIN events may
        // become application session registration candidates.
        if (!isSupportedEvent(event)
                || event.getType() != EventType.LOGIN
                || !hasText(event.getId())
                || event.getTime() <= 0) {

            return Optional.empty();
        }

        try {

            // Read Keycloak models only while their
            // owning transaction is active.
            if (!session.getTransactionManager().isActive()) {

                return Optional.empty();
            }

            // Retrieve current-flow password and OTP observations.
            // Require exact successful executions from
            // the approved banking browser flow.
            var verifiedExecutions =
                    CurrentFlowEvidenceProbe.resolveVerifiedExecutions(
                            session,
                            event
                    );

            if (verifiedExecutions.isEmpty()) {

                return Optional.empty();
            }

            // Read timestamps only for the verified executions.
            var historicalEvidence = read(
                    event,
                    verifiedExecutions.get()
            );
            if (historicalEvidence.isEmpty()) {

                return Optional.empty();
            }

            var evidence = historicalEvidence.get();

            // The established user-session timestamps must
            // agree with evidence from the current authentication session.
            if (!matchesCurrentExecutionTimes(
                    verifiedExecutions.get(),
                    evidence
            )) {

                return Optional.empty();
            }

            // Both authentication methods must be present.
            if (!evidence.passwordPresent()
                    || !evidence.otpPresent()) {

                return Optional.empty();
            }

            // Event time uses milliseconds, while authentication
            // completion timestamps use seconds.
            long eventTimeSeconds =
                    event.getTime() / 1_000L;

            // Proposed development policy:
// Password and OTP must belong to a recent authentication
// attempt, and the established session must be recent.
            if (evidence.passwordCompletedAt()
                    > evidence.otpCompletedAt()

                    || evidence.otpCompletedAt()
                    > evidence.sessionStartedAt()

                    || evidence.sessionStartedAt()
                    > eventTimeSeconds

                    || eventTimeSeconds
                    - evidence.passwordCompletedAt() > 300L

                    || eventTimeSeconds
                    - evidence.otpCompletedAt() > 60L

                    || eventTimeSeconds
                    - evidence.sessionStartedAt() > 60L) {

                return Optional.empty();
            }

            // Capture immutable values before transaction completion.
            // Do not retain mutable Keycloak session or event objects.
            return Optional.of(
                    new LoginEvidenceCandidate(
                            event.getId(),
                            event.getRealmId(),
                            event.getRealmName(),
                            event.getClientId(),
                            event.getUserId(),
                            event.getSessionId(),
                            event.getTime(),
                            evidence.sessionStartedAt(),
                            evidence.passwordCompletedAt(),
                            evidence.otpCompletedAt()
                    )
            );

        } catch (RuntimeException exception) {

            // Unavailable or inconsistent evidence must
            // never establish an application session.
            return Optional.empty();
        }
    }

    private boolean matchesCurrentExecutionTimes(
            CurrentFlowEvidenceProbe.VerifiedExecutions verified,
            Evidence evidence
    ) {

        try {

            var authenticationSession =
                    session.getContext()
                            .getAuthenticationSession();

            if (authenticationSession == null) {

                return false;
            }

            // Read evidence intended for the user session
            // from the current authentication context.
            String note = authenticationSession
                    .getUserSessionNotes()
                    .get(Constants.AUTHENTICATORS_COMPLETED);

            if (!hasText(note)
                    || note.length() > MAX_NOTE_LENGTH) {

                return false;
            }

            JsonNode completed = JSON.readTree(note);

            if (completed == null || !completed.isObject()) {

                return false;
            }

            JsonNode password =
                    completed.get(
                            verified.passwordExecutionId()
                    );

            JsonNode otp =
                    completed.get(
                            verified.otpExecutionId()
                    );

            // Both current execution timestamps must match
            // the established user-session evidence exactly.
            return password != null
                    && password.isIntegralNumber()
                    && password.canConvertToInt()
                    && password.intValue() > 0
                    && password.intValue()
                    == evidence.passwordCompletedAt()

                    && otp != null
                    && otp.isIntegralNumber()
                    && otp.canConvertToInt()
                    && otp.intValue() > 0
                    && otp.intValue()
                    == evidence.otpCompletedAt();

        } catch (IOException | RuntimeException exception) {

            // Missing or inconsistent timestamp evidence
            // must not authorize session registration.
            return false;
        }
    }

    private static boolean isSupportedEvent(Event event) {

        if (event == null || event.getError() != null) {
            return false;
        }

        // Refresh is included only for diagnostic comparison.
        // It must never initiate session registration.
        if (event.getType() != EventType.LOGIN
                && event.getType() != EventType.CODE_TO_TOKEN
                && event.getType() != EventType.REFRESH_TOKEN) {

            return false;
        }

        boolean bankingRealm =
                "bank-staff".equals(event.getRealmName())
                        || "company".equals(event.getRealmName());

        return bankingRealm
                && BANKING_CLIENT.equals(event.getClientId())
                && hasText(event.getRealmId())
                && hasText(event.getUserId())
                && hasText(event.getSessionId());
    }

    private static boolean hasText(String value) {

        return value != null && !value.isBlank();
    }

    /**
     * Immutable diagnostic snapshot.
     *
     * All timestamps are Unix seconds.
     * Zero means that the corresponding method
     * was not found in the recorded evidence.
     */
    public record Evidence(
            int sessionStartedAt,
            int passwordCompletedAt,
            int otpCompletedAt
    ) {

        public boolean passwordPresent() {

            return passwordCompletedAt > 0;
        }

        public boolean otpPresent() {

            return otpCompletedAt > 0;
        }
    }
    /**
     * Immutable snapshot of a successful LOGIN candidate.
     *
     * Contains only the information required for subsequent
     * trusted event processing and session registration.
     */
    record LoginEvidenceCandidate(
            String eventId,
            String realmId,
            String realmName,
            String clientId,
            String subject,
            String sessionId,
            long eventTimeMs,
            long sessionStartedAt,
            long passwordCompletedAt,
            long otpCompletedAt
    ) {

        @Override
        public String toString() {

            // Prevent accidental exposure of user,
            // session and event identifiers in logs.
            return "LoginEvidenceCandidate[redacted]";
        }
    }
}