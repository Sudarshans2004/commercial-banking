
package com.commercialbanking.security;

import com.commercialbanking.security.session.application.SessionRegistrationService;
import com.commercialbanking.security.session.application.port.BankingSessionStore;
import com.commercialbanking.security.session.domain.SessionIdentity;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;

@RestController
@ConditionalOnProperty(
        prefix = "app.identity.events",
        name = "enabled",
        havingValue = "true"
)
public final class IdentitySessionEventController {

    private static final System.Logger LOGGER =
            System.getLogger(
                    IdentitySessionEventController.class.getName()
            );

    private static final String EVENT_PATH =
            "/internal/identity/session-events";

    private static final String HMAC_ALGORITHM =
            "HmacSHA256";

    private static final String TIMESTAMP_HEADER =
            "X-Banking-Event-Timestamp";

    private static final String SIGNATURE_HEADER =
            "X-Banking-Event-Signature";

    // Must match the maximum payload size supported
    // by BankingEventHttpSender.
    private static final int MAX_PAYLOAD_BYTES = 16_384;

    // Delivery timestamp tolerance.
    // This is not the user's MFA freshness window.
    private static final long MAX_CLOCK_SKEW_SECONDS = 60L;

    private static final String BANK_STAFF_REALM =
            "bank-staff";

    private static final String COMPANY_REALM =
            "company";

    private static final String BANKING_CLIENT =
            "banking-postman-dev";

    private static final int SUPPORTED_SCHEMA_VERSION = 1;

    private static final int EXPECTED_FIELD_COUNT = 13;

    private static final String LOGIN_VERIFIED =
            "LOGIN_VERIFIED";

    private static final String USER_LOGOUT =
            "USER_LOGOUT";

    private static final String ADMIN_SESSION_TERMINATED =
            "ADMIN_SESSION_TERMINATED";

    private static final int USER_LOGOUT_FIELD_COUNT = 8;

    private static final int ADMIN_TERMINATION_FIELD_COUNT = 7;

    private static final int MAX_IDENTIFIER_LENGTH = 256;

    private final SecretKeySpec signingKey;

    private final SessionRegistrationService
            sessionRegistrationService;

    private final BankingSessionStore bankingSessionStore;

    // Reuse the trusted issuers used by JWT authentication.
    private final String bankStaffIssuer;

    private final String companyIssuer;

    // Bind realm names to their actual Keycloak realm IDs.
    private final String bankStaffRealmId;

    private final String companyRealmId;

    // Recovery configuration must agree with the event producer.
    private final long recoveryGeneration;

    private final long recoveryCutoffEpochSecond;

    // Reject duplicate JSON fields and trailing content.
    // Ambiguous payloads must never initiate session operations.
    private static final JsonMapper JSON =
            JsonMapper.builder()
                    .enable(
                            DeserializationFeature
                                    .FAIL_ON_READING_DUP_TREE_KEY
                    )
                    .enable(
                            DeserializationFeature
                                    .FAIL_ON_TRAILING_TOKENS
                    )
                    .build();

    public IdentitySessionEventController(

            @Value("${app.identity.events.signing-secret:}")
            String base64Secret,

            SessionRegistrationService sessionRegistrationService,

            BankingSessionStore bankingSessionStore,

            @Value("${app.identity.bank-staff.issuer-uri}")
            String bankStaffIssuer,

            @Value("${app.identity.company.issuer-uri}")
            String companyIssuer,

            @Value("${app.identity.events.bank-staff-realm-id:}")
            String bankStaffRealmId,

            @Value("${app.identity.events.company-realm-id:}")
            String companyRealmId,

            @Value("${app.identity.events.recovery-generation:0}")
            long recoveryGeneration,

            @Value("${app.identity.events.recovery-cutoff-epoch-second:0}")
            long recoveryCutoffEpochSecond
    ) {

        if (base64Secret == null || base64Secret.isBlank()) {

            throw new IllegalStateException(
                    "Identity event signing secret is required"
            );
        }

        byte[] secretBytes;

        try {

            secretBytes = Base64.getDecoder()
                    .decode(base64Secret);

        } catch (IllegalArgumentException exception) {

            // Never expose secret contents in startup errors.
            throw new IllegalStateException(
                    "Invalid identity event signing secret encoding"
            );
        }

        // Require at least 256 bits of signing key material.
        if (secretBytes.length < 32) {

            throw new IllegalStateException(
                    "Identity event signing secret is too short"
            );
        }

        this.signingKey = new SecretKeySpec(
                secretBytes,
                HMAC_ALGORITHM
        );

        // Fail startup when trusted identity configuration
        // is incomplete or ambiguous.
        if (bankStaffIssuer.isBlank()
                || companyIssuer.isBlank()
                || bankStaffIssuer.equals(companyIssuer)
                || bankStaffRealmId.isBlank()
                || companyRealmId.isBlank()
                || bankStaffRealmId.equals(companyRealmId)
                || recoveryGeneration <= 0
                || recoveryCutoffEpochSecond <= 0) {

            throw new IllegalStateException(
                    "Invalid identity event registration configuration"
            );
        }

        this.sessionRegistrationService =
                Objects.requireNonNull(sessionRegistrationService);

        this.bankingSessionStore =
                Objects.requireNonNull(bankingSessionStore);

        this.bankStaffIssuer = bankStaffIssuer;

        this.companyIssuer = companyIssuer;

        this.bankStaffRealmId = bankStaffRealmId;

        this.companyRealmId = companyRealmId;

        this.recoveryGeneration = recoveryGeneration;

        this.recoveryCutoffEpochSecond =
                recoveryCutoffEpochSecond;
    }

    /**
     * Receives trusted session lifecycle events from
     * the identity-provider adapter.
     *
     * Event processing is permitted only after successful
     * HMAC signature verification.
     */
    @PostMapping(
            path = EVENT_PATH,
            consumes = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<Void> receive(
            HttpServletRequest request
    ) {

        // Reject missing or ambiguous authentication headers.
        String timestamp = readSingleHeader(
                request,
                TIMESTAMP_HEADER
        );

        String signature = readSingleHeader(
                request,
                SIGNATURE_HEADER
        );

        if (!isFreshTimestamp(timestamp)
                || signature == null
                || !signature.matches("[0-9a-f]{64}")) {

            return ResponseEntity.status(401).build();
        }

        // Reject oversized requests before reading their body.
        if (request.getContentLengthLong() > MAX_PAYLOAD_BYTES) {

            return ResponseEntity.status(413).build();
        }

        byte[] payload;

        try {

            // Read the exact bytes signed by Keycloak.
            // Never deserialize and reserialize JSON before
            // verifying its signature.
            //
            // Read one additional byte to detect oversized
            // requests without a content-length header.
            payload = request.getInputStream()
                    .readNBytes(MAX_PAYLOAD_BYTES + 1);

        } catch (IOException exception) {

            return ResponseEntity.badRequest().build();
        }

        if (payload.length > MAX_PAYLOAD_BYTES) {

            return ResponseEntity.status(413).build();
        }

        if (payload.length == 0) {

            return ResponseEntity.badRequest().build();
        }

        // Recheck freshness after reading the request body.
        if (!isFreshTimestamp(timestamp)) {

            return ResponseEntity.status(401).build();
        }

        try {

            // Never process unauthenticated event contents.
            if (!verifySignature(
                    timestamp,
                    signature,
                    payload
            )) {

                return ResponseEntity.status(401).build();
            }

        } catch (GeneralSecurityException exception) {

            // Cryptographic verification failure must never
            // allow session lifecycle processing.
            LOGGER.log(
                    System.Logger.Level.ERROR,
                    "IDENTITY_EVENT_VERIFICATION_UNAVAILABLE"
            );

            return ResponseEntity.status(503).build();
        }

        // Transport authentication has succeeded.
        // Route only authenticated event payloads.
        return processAuthenticatedEvent(payload);
    }

    /**
     * Routes authenticated identity-provider events.
     *
     * Registration and termination have different
     * payload contracts and business rules.
     */
    private ResponseEntity<Void> processAuthenticatedEvent(
            byte[] payload
    ) {

        JsonNode root;
        String eventType;

        try {

            // Parse only after successful HMAC verification.
            root = JSON.readTree(payload);

            if (root == null || !root.isObject()) {

                return ResponseEntity.badRequest().build();
            }

            eventType = requiredText(
                    root,
                    "eventType"
            );

        } catch (RuntimeException exception) {

            // Never expose raw event payloads or parsing errors.
            return ResponseEntity.badRequest().build();
        }

        // Only explicitly supported event types may
        // initiate banking session lifecycle operations.
        return switch (eventType) {

            case LOGIN_VERIFIED -> {

                var candidate = parseLoginCandidate(root);

                if (candidate.isEmpty()) {

                    LOGGER.log(
                            System.Logger.Level.WARNING,
                            "IDENTITY_EVENT_PAYLOAD_REJECTED"
                    );

                    yield ResponseEntity.badRequest().build();
                }

                yield registerSession(candidate.get());
            }

            case USER_LOGOUT,
                 ADMIN_SESSION_TERMINATED ->

                    revokeSession(root, eventType);

            default -> ResponseEntity.badRequest().build();
        };
    }

    /**
     * Validates the LOGIN_VERIFIED event contract.
     *
     * Structural validation does not independently establish
     * registration eligibility. Trusted realm and recovery
     * checks are performed before session registration.
     */
    private Optional<LoginCandidate> parseLoginCandidate(
            JsonNode root
    ) {

        try {

            // Require exactly the fields defined by
            // schema version 1 of LOGIN_VERIFIED.
            if (root == null
                    || !root.isObject()
                    || root.size() != EXPECTED_FIELD_COUNT) {

                return Optional.empty();
            }

            long schemaVersion = requiredPositiveLong(
                    root,
                    "schemaVersion"
            );

            if (schemaVersion != SUPPORTED_SCHEMA_VERSION) {

                return Optional.empty();
            }

            // Preserve the signed recovery generation.
            // Never replace it with the current Redis generation.
            long generation = requiredPositiveLong(
                    root,
                    "generation"
            );

            String eventType = requiredText(
                    root,
                    "eventType"
            );

            // Diagnostic events cannot establish sessions.
            if (!LOGIN_VERIFIED.equals(eventType)) {

                return Optional.empty();
            }

            String eventId = requiredText(
                    root,
                    "eventId"
            );

            String realmId = requiredText(
                    root,
                    "realmId"
            );

            String realmName = requiredText(
                    root,
                    "realmName"
            );

            String clientId = requiredText(
                    root,
                    "clientId"
            );

            String subject = requiredText(
                    root,
                    "subject"
            );

            String sessionId = requiredText(
                    root,
                    "sessionId"
            );

            // Accept only supported banking realms.
            if (!BANK_STAFF_REALM.equals(realmName)
                    && !COMPANY_REALM.equals(realmName)) {

                return Optional.empty();
            }

            // Reject authentication from unrelated clients.
            if (!BANKING_CLIENT.equals(clientId)) {

                return Optional.empty();
            }

            long eventTimeMs = requiredPositiveLong(
                    root,
                    "eventTimeMs"
            );

            long sessionStartedAt = requiredPositiveLong(
                    root,
                    "sessionStartedAt"
            );

            long passwordCompletedAt = requiredPositiveLong(
                    root,
                    "passwordCompletedAt"
            );

            long otpCompletedAt = requiredPositiveLong(
                    root,
                    "otpCompletedAt"
            );

            // Keycloak authentication timestamps use seconds.
            long eventTimeSeconds = eventTimeMs / 1_000L;

            // Reject internally inconsistent evidence.
            // This does not replace MFA freshness validation.
            if (passwordCompletedAt > otpCompletedAt
                    || otpCompletedAt > eventTimeSeconds
                    || sessionStartedAt > eventTimeSeconds) {

                return Optional.empty();
            }

            return Optional.of(
                    new LoginCandidate(
                            eventId,
                            realmId,
                            realmName,
                            clientId,
                            subject,
                            sessionId,
                            eventTimeMs,
                            sessionStartedAt,
                            passwordCompletedAt,
                            otpCompletedAt,
                            generation
                    )
            );

        } catch (RuntimeException exception) {

            // Malformed evidence must never produce
            // an eligible registration candidate.
            return Optional.empty();
        }
    }

    /**
     * Extracts and validates a required textual JSON field.
     */
    private static String requiredText(
            JsonNode root,
            String fieldName
    ) {

        JsonNode field = root.get(fieldName);

        // Reject missing fields, nulls, numbers,
        // booleans and other non-textual values.
        if (field == null || !field.isTextual()) {

            throw new IllegalArgumentException(
                    "Invalid event field"
            );
        }

        String value = field.asText();

        // Preserve the exact identifier.
        // Never silently trim or normalize identities.
        if (value.isBlank()
                || value.length() > MAX_IDENTIFIER_LENGTH
                || !value.equals(value.strip())
                || value.codePoints()
                .anyMatch(Character::isISOControl)) {

            throw new IllegalArgumentException(
                    "Invalid event identifier"
            );
        }

        return value;
    }

    /**
     * Extracts a required positive integer from JSON.
     */
    private static long requiredPositiveLong(
            JsonNode root,
            String fieldName
    ) {

        JsonNode field = root.get(fieldName);

        // Reject decimal numbers, numeric strings
        // and numbers exceeding Java's long range.
        if (field == null
                || !field.isIntegralNumber()
                || !field.canConvertToLong()) {

            throw new IllegalArgumentException(
                    "Invalid numeric event field"
            );
        }

        long value = field.longValue();

        if (value <= 0) {

            throw new IllegalArgumentException(
                    "Invalid event timestamp or version"
            );
        }

        return value;
    }

    /**
     * Maps an authenticated provider event to its
     * configured banking issuer.
     *
     * Both the realm name and its internal identifier
     * must match trusted application configuration.
     */
    private Optional<String> resolveTrustedIssuer(
            String realmName,
            String realmId
    ) {

        if (BANK_STAFF_REALM.equals(realmName)
                && bankStaffRealmId.equals(realmId)) {

            return Optional.of(bankStaffIssuer);
        }

        if (COMPANY_REALM.equals(realmName)
                && companyRealmId.equals(realmId)) {

            return Optional.of(companyIssuer);
        }

        // Unknown or mismatched realms cannot register
        // or terminate banking sessions.
        return Optional.empty();
    }

    /**
     * Registers a session following verified
     * password and OTP authentication.
     */
    private ResponseEntity<Void> registerSession(
            LoginCandidate candidate
    ) {

        // Verify that the event belongs to a trusted realm.
        var issuer = resolveTrustedIssuer(
                candidate.realmName(),
                candidate.realmId()
        );

        if (issuer.isEmpty()) {

            return ResponseEntity.status(403).build();
        }

        // Reject authentication evidence recorded before
        // or during the configured recovery cutoff second.
        //
        // Redis independently verifies the recovery
        // generation during atomic registration.
        if (candidate.generation() != recoveryGeneration

                || candidate.passwordCompletedAt()
                <= recoveryCutoffEpochSecond

                || candidate.otpCompletedAt()
                <= recoveryCutoffEpochSecond

                || candidate.sessionStartedAt()
                <= recoveryCutoffEpochSecond) {

            return ResponseEntity.status(409).build();
        }

        long nowMs = Instant.now().toEpochMilli();

        // Reject excessively future-dated events.
        if (candidate.eventTimeMs()
                > nowMs + MAX_CLOCK_SKEW_SECONDS * 1_000L) {

            return ResponseEntity.badRequest().build();
        }

        // Construct identity using the authenticated event.
        SessionIdentity identity = new SessionIdentity(
                issuer.get(),
                candidate.subject(),
                candidate.sessionId()
        );

        // Preserve the original authentication timestamp.
        // Delivery delays must not extend session lifetime.
        Instant authenticatedAt = Instant.ofEpochSecond(
                Math.min(
                        candidate.sessionStartedAt(),
                        candidate.otpCompletedAt()
                )
        );

        // Delegate session registration to the existing
        // application service and atomic Redis operation.
        var result = sessionRegistrationService.register(
                identity,
                authenticatedAt,
                candidate.eventId(),
                candidate.generation()
        );

        return switch (result) {

            case CREATED -> {

                LOGGER.log(
                        System.Logger.Level.INFO,
                        "IDENTITY_EVENT_SESSION_CREATED"
                );

                yield ResponseEntity.noContent().build();
            }

            case ALREADY_REGISTERED -> {

                // Duplicate deliveries must not extend
                // the existing session deadlines.
                LOGGER.log(
                        System.Logger.Level.INFO,
                        "IDENTITY_EVENT_ALREADY_REGISTERED"
                );

                yield ResponseEntity.noContent().build();
            }

            case REJECTED -> {

                LOGGER.log(
                        System.Logger.Level.WARNING,
                        "IDENTITY_EVENT_REGISTRATION_REJECTED"
                );

                yield ResponseEntity.status(409).build();
            }

            case UNAVAILABLE -> {

                LOGGER.log(
                        System.Logger.Level.WARNING,
                        "IDENTITY_EVENT_REGISTRATION_UNAVAILABLE"
                );

                yield ResponseEntity.status(503).build();
            }
        };
    }

    /**
     * Processes authenticated session termination events.
     *
     * User logout verifies session ownership.
     * Administrative termination uses the target session ID
     * supplied by the authenticated identity provider.
     */
    private ResponseEntity<Void> revokeSession(
            JsonNode root,
            String eventType
    ) {

        boolean userLogout = USER_LOGOUT.equals(eventType);

        int expectedFieldCount = userLogout
                ? USER_LOGOUT_FIELD_COUNT
                : ADMIN_TERMINATION_FIELD_COUNT;

        // Reject additional or missing fields.
        if (root.size() != expectedFieldCount) {

            return ResponseEntity.badRequest().build();
        }

        String realmName;
        String realmId;
        String sessionId;
        String subject;

        long generation;
        long eventTimeMs;

        try {

            long schemaVersion = requiredPositiveLong(
                    root,
                    "schemaVersion"
            );

            if (schemaVersion != SUPPORTED_SCHEMA_VERSION) {

                return ResponseEntity.badRequest().build();
            }

            generation = requiredPositiveLong(
                    root,
                    "generation"
            );

            realmName = requiredText(
                    root,
                    "realmName"
            );

            realmId = requiredText(
                    root,
                    "realmId"
            );

            sessionId = requiredText(
                    root,
                    "sessionId"
            );

            eventTimeMs = requiredPositiveLong(
                    root,
                    "eventTimeMs"
            );

            // Never mistake the administrator's identity
            // for the identity of the terminated user.
            subject = userLogout
                    ? requiredText(root, "subject")
                    : null;

        } catch (RuntimeException exception) {

            return ResponseEntity.badRequest().build();
        }

        // Both the realm name and internal ID must match.
        var issuer = resolveTrustedIssuer(
                realmName,
                realmId
        );

        if (issuer.isEmpty()) {

            return ResponseEntity.status(403).build();
        }

        // Reject events from a differently configured
        // recovery generation.
        if (generation != recoveryGeneration) {

            return ResponseEntity.status(409).build();
        }

        long nowMs = Instant.now().toEpochMilli();

        // Reject excessively future-dated events.
        //
        // Delayed termination does not grant access
        // or extend session lifetime.
        if (eventTimeMs
                > nowMs + MAX_CLOCK_SKEW_SECONDS * 1_000L) {

            return ResponseEntity.badRequest().build();
        }

        BankingSessionStore.RevocationResult result;

        if (userLogout) {

            // User logout must verify the stored session owner.
            SessionIdentity identity = new SessionIdentity(
                    issuer.get(),
                    subject,
                    sessionId
            );

            result = bankingSessionStore.revoke(identity);

        } else {

            // Only the authenticated provider adapter may
            // revoke a target session without its subject.
            result = bankingSessionStore.revokeProviderSession(
                    issuer.get(),
                    sessionId
            );
        }

        // Unexpected storage responses are not success.
        if (result == null) {

            return ResponseEntity.status(503).build();
        }

        return switch (result) {

            case REVOKED -> {

                LOGGER.log(
                        System.Logger.Level.INFO,
                        "IDENTITY_EVENT_SESSION_REVOKED"
                );

                yield ResponseEntity.noContent().build();
            }

            case ALREADY_TERMINAL -> {

                // Duplicate termination events must preserve
                // the existing terminal session state.
                LOGGER.log(
                        System.Logger.Level.INFO,
                        "IDENTITY_EVENT_SESSION_ALREADY_TERMINAL"
                );

                yield ResponseEntity.noContent().build();
            }

            case IDENTITY_MISMATCH -> {

                LOGGER.log(
                        System.Logger.Level.WARNING,
                        "IDENTITY_EVENT_REVOCATION_REJECTED"
                );

                yield ResponseEntity.status(409).build();
            }

            case UNAVAILABLE -> {

                LOGGER.log(
                        System.Logger.Level.WARNING,
                        "IDENTITY_EVENT_REVOCATION_UNAVAILABLE"
                );

                yield ResponseEntity.status(503).build();
            }
        };
    }

    /**
     * Verifies the HMAC signature over the exact received
     * HTTP request payload.
     */
    private boolean verifySignature(
            String timestamp,
            String receivedSignature,
            byte[] payload
    ) throws GeneralSecurityException {

        // Mac contains mutable state and must not be shared
        // between concurrent controller requests.
        Mac mac = Mac.getInstance(HMAC_ALGORITHM);

        mac.init(signingKey);

        // Must exactly match BankingEventHttpSender.sign().
        String prefix =
                "v1\n"
                        + "POST\n"
                        + EVENT_PATH + "\n"
                        + timestamp + "\n";

        mac.update(
                prefix.getBytes(StandardCharsets.UTF_8)
        );

        byte[] expectedSignature = mac.doFinal(payload);

        byte[] actualSignature =
                HexFormat.of().parseHex(receivedSignature);

        // Constant-time comparison prevents ordinary
        // signature-comparison timing leakage.
        return MessageDigest.isEqual(
                expectedSignature,
                actualSignature
        );
    }

    /**
     * Validates the signed HTTP delivery timestamp.
     */
    private static boolean isFreshTimestamp(
            String timestamp
    ) {

        // Require a canonical positive Unix timestamp.
        if (timestamp == null
                || !timestamp.matches("[1-9][0-9]{0,10}")) {

            return false;
        }

        long deliveredAt = Long.parseLong(timestamp);

        long now = Instant.now().getEpochSecond();

        // Reject stale requests and requests excessively
        // ahead of the application's trusted clock.
        return deliveredAt >= now - MAX_CLOCK_SKEW_SECONDS
                && deliveredAt <= now + MAX_CLOCK_SKEW_SECONDS;
    }

    /**
     * Reads exactly one HTTP header value.
     */
    private static String readSingleHeader(
            HttpServletRequest request,
            String headerName
    ) {

        var values = request.getHeaders(headerName);

        if (values == null || !values.hasMoreElements()) {

            return null;
        }

        String value = values.nextElement();

        // Multiple timestamp or signature headers
        // introduce ambiguity and must be rejected.
        if (values.hasMoreElements()) {

            return null;
        }

        return value;
    }

    /**
     * Structurally validated LOGIN candidate received
     * from the authenticated identity-provider transport.
     *
     * This record does not independently authorize
     * application session registration.
     */
    private record LoginCandidate(
            String eventId,
            String realmId,
            String realmName,
            String clientId,
            String subject,
            String sessionId,
            long eventTimeMs,
            long sessionStartedAt,
            long passwordCompletedAt,
            long otpCompletedAt,
            long generation
    ) {

        @Override
        public String toString() {

            // Prevent accidental disclosure of identifiers.
            return "LoginCandidate[redacted]";
        }
    }
}
