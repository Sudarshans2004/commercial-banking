package com.commercialbanking.keycloak.events;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.keycloak.events.Details;
import org.keycloak.events.Event;
import org.keycloak.events.EventType;
import org.keycloak.models.KeycloakSession;
import org.keycloak.sessions.CommonClientSessionModel.ExecutionStatus;

import java.io.IOException;
import org.keycloak.models.AuthenticationExecutionModel;
import org.keycloak.models.Constants;
import org.keycloak.models.RealmModel;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

final class CurrentFlowEvidenceProbe {

    // Internal authentication note verified against Keycloak 26.8.2.
    // Recheck this contract whenever the Keycloak version changes.
    private static final String AUTHN_CREDENTIALS =
            "authn.credentials";

    private static final String PASSWORD_PROVIDER =
            "auth-username-password-form";

    private static final String OTP_PROVIDER =
            "auth-otp-form";

    private static final int MAX_NOTE_LENGTH = 16_384;

    private static final ObjectMapper JSON =
            new ObjectMapper()
                    .enable(
                            DeserializationFeature
                                    .FAIL_ON_TRAILING_TOKENS
                    );
    private static final String BANK_STAFF_BROWSER_FLOW =
            "bank-staff-browser-mfa";

    private static final String COMPANY_BROWSER_FLOW =
            "company-browser-mfa";

    // Bound authentication-flow traversal so malformed
// configuration cannot cause unbounded recursion.
    private static final int MAX_FLOW_DEPTH = 16;

    private static final int MAX_FLOW_EXECUTIONS = 256;

    private CurrentFlowEvidenceProbe() {
    }

    // Preserve compatibility with existing diagnostic logs
// and previously implemented unit tests.
    static String inspect(
            KeycloakSession session,
            Event event
    ) {

        return observe(session, event).diagnosticMessage();
    }

    // Return structured evidence instead of relying
// only on diagnostic log messages.
    static Observation observe(
            KeycloakSession session,
            Event event
    ) {

        // Only successful LOGIN events are candidates
        // for observing fresh authentication evidence.
        if (event == null
                || event.getType() != EventType.LOGIN
                || event.getError() != null) {

            return new Observation(
                    " currentFlowStatus=SKIPPED",
                    false
            );
        }

        try {

            // Keycloak models must be inspected before
            // their owning transaction completes.
            if (!session.getTransactionManager().isActive()) {

                return new Observation(
                        " currentFlowStatus=NO_TRANSACTION",
                        false
                );
            }

            // Read the current browser authentication session,
            // not historical evidence from the established SSO session.
            var authenticationSession =
                    session.getContext()
                            .getAuthenticationSession();

            if (authenticationSession == null) {

                return new Observation(
                        " currentFlowStatus=UNAVAILABLE",
                        false
                );
            }

            var realm = authenticationSession.getRealm();

            var user =
                    authenticationSession.getAuthenticatedUser();

            var client = authenticationSession.getClient();

            var rootSession =
                    authenticationSession.getParentSession();

            // Verify realm identity.
            boolean realmMatches =
                    realm != null
                            && matches(
                            event.getRealmId(),
                            realm.getId()
                    )
                            && matches(
                            event.getRealmName(),
                            realm.getName()
                    );

            // Verify that the authenticated user matches
            // the user associated with the LOGIN event.
            boolean userMatches =
                    user != null
                            && matches(
                            event.getUserId(),
                            user.getId()
                    );

            // Verify that both refer to the same client.
            boolean clientMatches =
                    client != null
                            && matches(
                            event.getClientId(),
                            client.getClientId()
                    );

            String codeId = event.getDetails() == null
                    ? null
                    : event.getDetails().get(Details.CODE_ID);

            boolean rootSessionMatches =
                    rootSession != null
                            && matches(
                            codeId,
                            rootSession.getId()
                    );

            boolean tabIdPresent =
                    hasText(authenticationSession.getTabId());

            // Inspect execution results belonging to
            // the current browser authentication session.
            var statuses =
                    authenticationSession.getExecutionStatus();

            boolean passwordExecutionSuccessful = false;

            boolean otpExecutionSuccessful = false;

            if (realm != null) {

                for (var entry : statuses.entrySet()) {

                    if (entry.getValue()
                            != ExecutionStatus.SUCCESS) {

                        continue;
                    }

                    // Resolve execution UUIDs dynamically.
                    // Never hardcode environment-specific UUIDs.
                    var execution =
                            realm.getAuthenticationExecutionById(
                                    entry.getKey()
                            );

                    if (execution == null) {

                        continue;
                    }

                    String provider =
                            execution.getAuthenticator();

                    if (PASSWORD_PROVIDER.equals(provider)) {

                        passwordExecutionSuccessful = true;

                    } else if (OTP_PROVIDER.equals(provider)) {

                        otpExecutionSuccessful = true;
                    }
                }
            }

            // Read the credential types recorded during
            // the current authentication attempt.
            var credentials = readCredentialEvidence(
                    authenticationSession.getAuthNote(
                            AUTHN_CREDENTIALS
                    )
            );

            // Preserve our previously verified diagnostic output.
            String diagnosticMessage =
                    " currentFlowStatus=AVAILABLE"
                            + " executionCount=" + statuses.size()
                            + " passwordExecutionSuccessful="
                            + passwordExecutionSuccessful
                            + " otpExecutionSuccessful="
                            + otpExecutionSuccessful
                            + " credentialNoteValid="
                            + credentials.valid()
                            + " currentPasswordPresent="
                            + credentials.passwordPresent()
                            + " currentOtpPresent="
                            + credentials.otpPresent()
                            + " realmMatches=" + realmMatches
                            + " userMatches=" + userMatches
                            + " clientMatches=" + clientMatches
                            + " rootSessionMatches="
                            + rootSessionMatches
                            + " tabIdPresent=" + tabIdPresent;

            // Evaluate the observed evidence directly.
            // Never parse diagnostic logs for security decisions.
            boolean candidate =
                    passwordExecutionSuccessful
                            && otpExecutionSuccessful
                            && credentials.valid()
                            && credentials.passwordPresent()
                            && credentials.otpPresent()
                            && realmMatches
                            && userMatches
                            && clientMatches
                            && rootSessionMatches
                            && tabIdPresent;

            // Return immutable evidence for further processing.
            // Candidate status does not independently authorize
            // application session registration.
            return new Observation(
                    diagnosticMessage,
                    candidate
            );

        } catch (RuntimeException exception) {

            // Evidence inspection failures must fail closed
            // without interrupting Keycloak authentication.
            return new Observation(
                    " currentFlowStatus=ERROR",
                    false
            );
        }
    }
    static Optional<VerifiedExecutions> resolveVerifiedExecutions(
            KeycloakSession session,
            Event event
    ) {

        try {

            // Reuse our existing current-flow observations.
            // Missing evidence or identity mismatches fail closed.
            var observation = observe(session, event);

            if (!observation.candidate()) {

                return Optional.empty();
            }

            var authenticationSession =
                    session.getContext()
                            .getAuthenticationSession();

            var realm = authenticationSession.getRealm();

            var client = authenticationSession.getClient();

            String expectedFlowAlias =
                    switch (event.getRealmName()) {

                        case "bank-staff" ->
                                BANK_STAFF_BROWSER_FLOW;

                        case "company" ->
                                COMPANY_BROWSER_FLOW;

                        default -> null;
                    };

            if (expectedFlowAlias == null) {

                return Optional.empty();
            }

            var browserFlow = realm.getBrowserFlow();

            // Require the explicitly approved browser flow.
            if (browserFlow == null
                    || !expectedFlowAlias.equals(
                    browserFlow.getAlias()
            )) {

                return Optional.empty();
            }

            // Do not accept client-specific browser-flow
            // overrides in this development integration.
            if (client.getAuthenticationFlowBindingOverride(
                    "browser"
            ) != null) {

                return Optional.empty();
            }

            // Reject authentication-flow selections that
            // bypass the configured default browser flow.
            if (authenticationSession.getAuthNote(
                    Constants.REQUESTED_AUTHENTICATION_FLOW
            ) != null

                    || authenticationSession.getClientNote(
                    Constants.REQUESTED_AUTHENTICATION_FLOW
            ) != null) {

                return Optional.empty();
            }

            List<AuthenticationExecutionModel> requiredExecutions =
                    new ArrayList<>();

            // Discover execution identifiers dynamically.
            // Never hardcode environment-specific Keycloak UUIDs.
            if (!collectRequiredExecutions(
                    realm,
                    browserFlow.getId(),
                    requiredExecutions,
                    new HashSet<>(),
                    0
            )) {

                return Optional.empty();
            }

            String passwordExecutionId = null;

            String otpExecutionId = null;

            var statuses =
                    authenticationSession.getExecutionStatus();

            for (var execution : requiredExecutions) {

                // Every enabled execution in our restricted
                // banking flow must have completed successfully.
                if (statuses.get(execution.getId())
                        != ExecutionStatus.SUCCESS) {

                    return Optional.empty();
                }

                // Subflows must succeed, but their IDs are
                // not credential execution identifiers.
                if (execution.isAuthenticatorFlow()) {

                    continue;
                }

                if (PASSWORD_PROVIDER.equals(
                        execution.getAuthenticator()
                )) {

                    // Ambiguous or duplicate password
                    // executions are not supported.
                    if (passwordExecutionId != null) {

                        return Optional.empty();
                    }

                    passwordExecutionId = execution.getId();

                } else if (OTP_PROVIDER.equals(
                        execution.getAuthenticator()
                )) {

                    if (otpExecutionId != null) {

                        return Optional.empty();
                    }

                    otpExecutionId = execution.getId();

                } else {

                    // This development flow supports only
                    // password and OTP authenticators.
                    return Optional.empty();
                }
            }

            if (!hasText(passwordExecutionId)
                    || !hasText(otpExecutionId)) {

                return Optional.empty();
            }

            return Optional.of(
                    new VerifiedExecutions(
                            passwordExecutionId,
                            otpExecutionId
                    )
            );

        } catch (RuntimeException exception) {

            // Configuration or model failures must never
            // produce verified authentication evidence.
            return Optional.empty();
        }
    }
    private static boolean collectRequiredExecutions(
            RealmModel realm,
            String flowId,
            List<AuthenticationExecutionModel> executions,
            Set<String> visitedFlows,
            int depth
    ) {

        // Reject malformed flow hierarchies and cycles.
        if (!hasText(flowId)
                || depth >= MAX_FLOW_DEPTH
                || !visitedFlows.add(flowId)) {

            return false;
        }

        try (var stream =
                     realm.getAuthenticationExecutionsStream(flowId)) {

            var children = stream
                    .limit(MAX_FLOW_EXECUTIONS + 1L)
                    .toList();

            if (children.size() > MAX_FLOW_EXECUTIONS) {

                return false;
            }

            for (var execution : children) {

                // Disabled authenticators do not participate
                // in the approved authentication flow.
                if (execution.isDisabled()) {

                    continue;
                }

                // Reject optional, alternative or conditional
                // authentication paths in this restricted flow.
                if (!execution.isRequired()
                        || !flowId.equals(
                        execution.getParentFlow()
                )
                        || !hasText(execution.getId())) {

                    return false;
                }

                executions.add(execution);

                if (executions.size() > MAX_FLOW_EXECUTIONS) {

                    return false;
                }

                // Recursively verify required subflows,
                // including their required child executions.
                if (execution.isAuthenticatorFlow()
                        && !collectRequiredExecutions(
                        realm,
                        execution.getFlowId(),
                        executions,
                        visitedFlows,
                        depth + 1
                )) {

                    return false;
                }
            }

            return true;
        }
    }

    private static CredentialEvidence readCredentialEvidence(
            String note
    ) {

        if (!hasText(note)
                || note.length() > MAX_NOTE_LENGTH) {

            return new CredentialEvidence(false, false, false);
        }

        try {

            JsonNode credentials = JSON.readTree(note);

            if (credentials == null || !credentials.isArray()) {

                return new CredentialEvidence(false, false, false);
            }

            boolean passwordPresent = false;
            boolean otpPresent = false;

            for (JsonNode credential : credentials) {

                // Only textual credential types are expected.
                // Reject malformed arrays without logging their contents.
                if (!credential.isTextual()) {

                    return new CredentialEvidence(false, false, false);
                }

                if ("password".equals(credential.textValue())) {

                    passwordPresent = true;

                } else if ("otp".equals(credential.textValue())) {

                    otpPresent = true;
                }
            }

            return new CredentialEvidence(
                    true,
                    passwordPresent,
                    otpPresent
            );

        } catch (IOException exception) {

            return new CredentialEvidence(false, false, false);
        }
    }

    private static boolean matches(
            String expected,
            String actual
    ) {

        // Two missing identifiers must never count as a match.
        return hasText(expected)
                && expected.equals(actual);
    }

    private static boolean hasText(String value) {

        return value != null && !value.isBlank();
    }
    /**
     * Exact credential executions belonging to the
     * approved and successfully completed browser flow.
     */
    record VerifiedExecutions(
            String passwordExecutionId,
            String otpExecutionId
    ) {
    }
    /**
     * Immutable current-flow authentication observation.
     *
     * Candidate status indicates that preliminary
     * authentication evidence checks have passed.
     */
    record Observation(
            String diagnosticMessage,
            boolean candidate
    ) {
    }

    private record CredentialEvidence(
            boolean valid,
            boolean passwordPresent,
            boolean otpPresent
    ) {
    }
}