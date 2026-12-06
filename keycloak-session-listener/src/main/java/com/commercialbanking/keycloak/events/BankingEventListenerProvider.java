package com.commercialbanking.keycloak.events;

import org.keycloak.events.Event;
import org.keycloak.events.EventListenerProvider;
import org.keycloak.events.EventType;
import org.keycloak.events.admin.AdminEvent;
import org.keycloak.events.admin.OperationType;
import org.keycloak.events.admin.ResourceType;
import org.keycloak.models.AbstractKeycloakTransaction;
import org.keycloak.models.KeycloakSession;

import java.util.Objects;
import java.util.function.Consumer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Trusted identity-provider event adapter for
 * banking session lifecycle management.
 *
 * Captures verified authentication and successful
 * session termination events.
 *
 * External event delivery occurs only after the
 * corresponding Keycloak transaction commits.
 */
public final class BankingEventListenerProvider
        implements EventListenerProvider {

    private static final System.Logger LOGGER =
            System.getLogger(
                    BankingEventListenerProvider.class.getName()
            );
    // Shared JSON serializer for immutable event snapshots.
    private static final ObjectMapper JSON =
            new ObjectMapper();

    private static final String BANK_STAFF_REALM = "bank-staff";

    private static final String COMPANY_REALM = "company";

    private static final String BANKING_CLIENT =
            "banking-postman-dev";

    private static final String USER_LOGOUT =
            "USER_LOGOUT";

    private static final String ADMIN_SESSION_TERMINATED =
            "ADMIN_SESSION_TERMINATED";

    private static final int MAX_IDENTIFIER_LENGTH = 256;

    private final KeycloakSession session;

    private final Consumer<String> diagnosticSink;

    private final KeycloakSessionEvidenceReader evidenceReader;
    // Shared sender supplied by the provider factory.
// Null indicates that external event delivery is disabled.
    private final BankingEventHttpSender eventSender;

    // Preserve the existing diagnostic-only constructor.
    public BankingEventListenerProvider(
            KeycloakSession session
    ) {

        this(session, null);
    }

    // Used by the provider factory to inject the shared HTTP sender.
    BankingEventListenerProvider(
            KeycloakSession session,
            BankingEventHttpSender eventSender
    ) {

        this(
                session,
                message -> LOGGER.log(
                        System.Logger.Level.INFO,
                        message
                ),
                new KeycloakSessionEvidenceReader(session),
                eventSender
        );
    }

    // Preserve compatibility with our existing unit tests.
// Existing tests do not require an external HTTP sender.
    BankingEventListenerProvider(
            KeycloakSession session,
            Consumer<String> diagnosticSink,
            KeycloakSessionEvidenceReader evidenceReader
    ) {

        this(
                session,
                diagnosticSink,
                evidenceReader,
                null
        );
    }

    // Central constructor responsible for initializing
// all dependencies of the event listener.
    BankingEventListenerProvider(
            KeycloakSession session,
            Consumer<String> diagnosticSink,
            KeycloakSessionEvidenceReader evidenceReader,
            BankingEventHttpSender eventSender
    ) {

        this.session =
                Objects.requireNonNull(session);

        this.diagnosticSink =
                Objects.requireNonNull(diagnosticSink);

        this.evidenceReader =
                Objects.requireNonNull(evidenceReader);

        // Null is permitted because HTTP event delivery
        // is disabled until explicitly configured.
        this.eventSender = eventSender;
    }

    @Override
    public void onEvent(Event event) {

        if (event == null
                || event.getType() == null
                || !isBankingRealm(event.getRealmName())) {

            return;
        }

        // Failed authentication or logout must not be
        // interpreted as a successful lifecycle event.
        if (event.getError() != null) {
            return;
        }

        EventType type = event.getType();

        if (!isRelevantUserEvent(type)) {
            return;
        }

        // Authentication and refresh observations are
        // restricted to the approved interactive client.
        //
        // Realm-level logout may have no client identifier.
        if (type != EventType.LOGOUT
                && !BANKING_CLIENT.equals(event.getClientId())) {

            return;
        }

        // Capture only sanitized metadata.
        // Never retain or log the complete event object.
        String message =
                "BANKING_USER_EVENT"
                        + " realm=" + event.getRealmName()
                        + " type=" + type.name()
                        + " eventTimeMs=" + event.getTime()
                        + " userIdPresent="
                        + hasText(event.getUserId())
                        + " sessionIdPresent="
                        + hasText(event.getSessionId());

        // Capture authentication evidence before the
        // Keycloak transaction completes.
        //
        // Logout does not require authentication evidence
        // because the corresponding session may be removed.
        if (type != EventType.LOGOUT) {

            message += readEvidenceMessage(event);
        }

        // Inspect current-flow evidence only for successful LOGIN events.
        //
        // CODE_TO_TOKEN and REFRESH_TOKEN must not be interpreted
        // as newly completed password and OTP authentication.
        if (type == EventType.LOGIN) {

            message += CurrentFlowEvidenceProbe.inspect(
                    session,
                    event
            );
        }

        // Only the sanitized, immutable message is retained
        // by the after-completion callback.
                // Prepare external delivery only when explicitly enabled.
        //
        // Refresh-token and authorization-code exchange events
        // must never initiate new application session registration.
        byte[] payload = null;

        if (eventSender != null) {

            // Only verified login may establish a new session.
            //
            // Successful logout terminates an existing session.
            // Token refresh and code exchange must never
            // create or reactivate banking sessions.
            payload = switch (type) {

                case LOGIN ->
                        prepareLoginCandidatePayload(event);

                case LOGOUT ->
                        prepareUserLogoutPayload(event);

                default -> null;
            };
        }

// External communication must occur only after
// the Keycloak transaction commits successfully.
        logAfterCommit(message, payload);
    }

    @Override
    public void onEvent(
            AdminEvent event,
            boolean includeRepresentation
    ) {

        if (event == null
                || !isBankingRealm(event.getRealmName())
                || event.getError() != null) {

            return;
        }

        // Observe only administrative deletion of
        // user sessions, not unrelated admin actions.
        if (event.getResourceType()
                != ResourceType.USER_SESSION
                || event.getOperationType()
                != OperationType.DELETE) {

            return;
        }
        // Extract only an individual target session ID.
        // Never use the administrator's identity as
        // the identity of the terminated session.
        var targetSessionId =
                AdminSessionPathParser.extractSessionId(
                        event.getResourcePath()
                );

        // Never inspect or log the admin representation,
        // raw resource path or administrator identifiers.
        String message =
                "BANKING_ADMIN_EVENT"
                        + " realm=" + event.getRealmName()
                        + " resource=USER_SESSION"
                        + " operation=DELETE"
                        + " eventTimeMs=" + event.getTime()
                        + " resourcePathPresent="
                        + hasText(event.getResourcePath())
                        + " resourcePathValid="
                        + targetSessionId.isPresent()
                        + " targetSessionIdExtracted="
                        + targetSessionId.isPresent();

        byte[] payload = null;

// Only successful administrative deletion of an
// individual session is eligible for delivery.
//
// Never use the administrator's identity as the
// identity of the terminated user.
        if (eventSender != null && targetSessionId.isPresent()) {

            payload = prepareAdminTerminationPayload(
                    event,
                    targetSessionId.get()
            );
        }

// Deliver the termination event only after commit.
        logAfterCommit(message, payload);
    }
    /**
     * Captures a successful user logout event.
     *
     * Authentication evidence is not required for
     * termination because the corresponding Keycloak
     * session may already have been removed.
     */
    private byte[] prepareUserLogoutPayload(Event event) {

        return prepareTerminationPayload(
                USER_LOGOUT,
                event.getRealmId(),
                event.getRealmName(),
                event.getSessionId(),
                event.getUserId(),
                event.getTime()
        );
    }
    /**
     * Captures successful administrative termination
     * of an individual Keycloak session.
     *
     * The administrator's subject must never be used
     * as the subject of the terminated session.
     */
    private byte[] prepareAdminTerminationPayload(
            AdminEvent event,
            String targetSessionId
    ) {

        return prepareTerminationPayload(
                ADMIN_SESSION_TERMINATED,
                event.getRealmId(),
                event.getRealmName(),
                targetSessionId,
                null,
                event.getTime()
        );
    }
    /**
     * Builds an immutable session termination event
     * matching the Spring Boot receiver's contract.
     *
     * All required identifiers must be available before
     * the event can be delivered.
     */
    private byte[] prepareTerminationPayload(
            String eventType,
            String realmId,
            String realmName,
            String sessionId,
            String subject,
            long eventTimeMs
    ) {

        try {

            boolean userLogout =
                    USER_LOGOUT.equals(eventType);

            boolean adminTermination =
                    ADMIN_SESSION_TERMINATED.equals(eventType);

            // Accept only explicitly supported termination
            // event types from the banking realms.
            if (eventSender == null

                    || (!userLogout && !adminTermination)

                    || !isBankingRealm(realmName)

                    || !validEventIdentifier(realmId)

                    || !validEventIdentifier(sessionId)

                    || eventTimeMs <= 0) {

                return null;
            }

            // User logout must identify the session owner.
            //
            // Administrative termination must not contain
            // the administrator's subject.
            if ((userLogout && !validEventIdentifier(subject))

                    || (adminTermination && subject != null)) {

                return null;
            }

            var payload = JSON.createObjectNode();

            payload.put("schemaVersion", 1);

            // Preserve the recovery generation associated
            // with this configured event producer.
            payload.put(
                    "generation",
                    eventSender.recoveryGeneration()
            );

            payload.put("eventType", eventType);

            payload.put("realmId", realmId);

            payload.put("realmName", realmName);

            payload.put("sessionId", sessionId);

            payload.put("eventTimeMs", eventTimeMs);

            // User logout contains eight fields.
            // Administrative termination contains seven.
            if (userLogout) {

                payload.put("subject", subject);
            }

            // Serialize before transaction completion.
            // The after-commit callback must not access
            // mutable Keycloak event or session models.
            return JSON.writeValueAsBytes(payload);

        } catch (JsonProcessingException | RuntimeException exception) {

            // Never expose raw payloads, user identifiers
            // or session identifiers in application logs.
            LOGGER.log(
                    System.Logger.Level.WARNING,
                    "BANKING_TERMINATION_PAYLOAD_UNAVAILABLE"
            );

            return null;
        }
    }
    private byte[] prepareLoginCandidatePayload(Event event) {

        try {

            // Reuse the existing structured evidence reader.
            var candidate = evidenceReader.readLoginCandidate(event);

            if (candidate.isEmpty()) {

                // Missing authentication evidence must never
                // become an application session registration request.
                return null;
            }

            var evidence = candidate.get();
            // Reject authentication evidence recorded before
            // or during the recovery cutoff second.
            //
            // Keycloak's authentication timestamps have
            // second-level precision, so equality is rejected
            // to avoid accepting ambiguous recovery-boundary evidence.
            long recoveryCutoff =
                    eventSender.recoveryCutoffEpochSecond();

            if (evidence.passwordCompletedAt() <= recoveryCutoff
                    || evidence.otpCompletedAt() <= recoveryCutoff
                    || evidence.sessionStartedAt() <= recoveryCutoff) {

                LOGGER.log(
                        System.Logger.Level.WARNING,
                        "BANKING_EVENT_PRE_RECOVERY_EVIDENCE_REJECTED"
                );

                return null;
            }

            var payload = JSON.createObjectNode();

            payload.put("schemaVersion", 1);
            // Preserve the generation associated with this
            // event producer when the payload is captured.
            payload.put(
                    "generation",
                    eventSender.recoveryGeneration()
            );

            // Emit a registration-eligible event only after
            // approved-flow, execution, timestamp and
            // recovery-cutoff checks have passed.
            payload.put("eventType", "LOGIN_VERIFIED");

            payload.put("eventId", evidence.eventId());

            payload.put("realmId", evidence.realmId());

            payload.put("realmName", evidence.realmName());

            payload.put("clientId", evidence.clientId());

            payload.put("subject", evidence.subject());

            payload.put("sessionId", evidence.sessionId());

            payload.put("eventTimeMs", evidence.eventTimeMs());

            payload.put(
                    "sessionStartedAt",
                    evidence.sessionStartedAt()
            );

            payload.put(
                    "passwordCompletedAt",
                    evidence.passwordCompletedAt()
            );

            payload.put(
                    "otpCompletedAt",
                    evidence.otpCompletedAt()
            );

            // Serialize while the Keycloak transaction is active.
            // The callback will not access mutable Keycloak models.
            return JSON.writeValueAsBytes(payload);

        } catch (JsonProcessingException | RuntimeException exception) {

            // Never log raw payloads, session identifiers
            // or authentication evidence.
            LOGGER.log(
                    System.Logger.Level.WARNING,
                    "BANKING_EVENT_PAYLOAD_UNAVAILABLE"
            );

            return null;
        }

    }
    private String readEvidenceMessage(Event event) {

        try {

            return evidenceReader.read(event)
                    .map(evidence ->
                            " evidenceStatus=AVAILABLE"
                                    + " sessionStartedAt="
                                    + evidence.sessionStartedAt()
                                    + " passwordCompletedAt="
                                    + evidence.passwordCompletedAt()
                                    + " otpCompletedAt="
                                    + evidence.otpCompletedAt()
                                    + " passwordPresent="
                                    + evidence.passwordPresent()
                                    + " otpPresent="
                                    + evidence.otpPresent()
                    )
                    .orElse(" evidenceStatus=UNAVAILABLE");

        } catch (RuntimeException exception) {

            // Evidence inspection is diagnostic-only.
            // Do not propagate an evidence-reader exception
            // into the authentication event handler.
            //
            // Never log raw exception messages or session notes,
            // as they may contain sensitive authentication data.
            return " evidenceStatus=ERROR";
        }
    }

    // Preserve compatibility with existing administrative
// events that currently require diagnostic logging only.
    private void logAfterCommit(String message) {

        logAfterCommit(message, null);
    }

    private void logAfterCommit(
            String message,
            byte[] payload
    ) {

        var transactionManager =
                session.getTransactionManager();

        // Do not publish an event without an active
        // Keycloak transaction.
        if (!transactionManager.isActive()) {

            return;
        }

        // Capture an independent copy for after-commit delivery.
        // Do not retain mutable Keycloak event or session models.
        byte[] committedPayload =
                payload == null ? null : payload.clone();

        transactionManager.enlistAfterCompletion(
                new AbstractKeycloakTransaction() {

                    @Override
                    protected void commitImpl() {

                        // Preserve existing diagnostic behavior.
                        try {

                            diagnosticSink.accept(message);

                        } catch (RuntimeException ignored) {

                            // Diagnostic failure must not prevent
                            // processing of a committed event.
                        }

                        // Communication is permitted only after
                        // successful authentication commit.
                        deliverCommittedEvent(committedPayload);
                    }

                    @Override
                    protected void rollbackImpl() {

                        // Authentication was not committed.
                        // Never transmit the captured payload.
                    }
                }
        );
    }

    private void deliverCommittedEvent(byte[] payload) {

        // Delivery is optional and must be explicitly configured.
        if (eventSender == null || payload == null) {

            return;
        }

        try {

            var result = eventSender.send(payload);

            // Log delivery status only.
            // Never include the JSON body or HMAC signature.
            switch (result) {

                case ACCEPTED -> LOGGER.log(
                        System.Logger.Level.INFO,
                        "BANKING_EVENT_DELIVERY_ACCEPTED"
                );

                case REJECTED -> LOGGER.log(
                        System.Logger.Level.WARNING,
                        "BANKING_EVENT_DELIVERY_REJECTED"
                );

                case UNAVAILABLE -> LOGGER.log(
                        System.Logger.Level.WARNING,
                        "BANKING_EVENT_DELIVERY_UNAVAILABLE"
                );
            }

        } catch (RuntimeException exception) {

            // Authentication has already committed.
            // Do not propagate an external delivery failure.
            LOGGER.log(
                    System.Logger.Level.WARNING,
                    "BANKING_EVENT_DELIVERY_ERROR"
            );
        }
    }

    private static boolean isBankingRealm(
            String realmName
    ) {

        return BANK_STAFF_REALM.equals(realmName)
                || COMPANY_REALM.equals(realmName);
    }

    private static boolean isRelevantUserEvent(
            EventType type
    ) {

        return switch (type) {

            case LOGIN,
                 CODE_TO_TOKEN,
                 REFRESH_TOKEN,
                 LOGOUT -> true;

            default -> false;
        };
    }
    /**
     * Validates identifiers against the receiver's
     * event payload requirements.
     *
     * Preserve identifiers exactly as supplied by
     * Keycloak. Never normalize or silently trim them.
     */
    private static boolean validEventIdentifier(
            String value
    ) {

        return value != null

                && !value.isBlank()

                && value.length() <= MAX_IDENTIFIER_LENGTH

                && value.equals(value.strip())

                && value.codePoints()
                .noneMatch(Character::isISOControl);
    }

    private static boolean hasText(String value) {

        return value != null && !value.isBlank();
    }

    @Override
    public void close() {

        // No external connections, threads or resources
        // are owned by this diagnostic provider.
    }
}