package com.commercialbanking.security.session.infrastructure.redis;

import com.commercialbanking.security.session.application.port.BankingSessionStore;
import com.commercialbanking.security.session.domain.SessionIdentity;
import com.commercialbanking.security.session.domain.SessionTimeoutPolicy;

import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Redis implementation of the banking session storage contract.
 *
 * Atomic lifecycle transitions are delegated to application-owned
 * Lua scripts. This adapter handles keys, arguments and results.
 */
public final class RedisBankingSessionStore
        implements BankingSessionStore {

    private static final String RECOVERY_GATE_KEY =
            "banking:session:v1:recovery-gate";
    private static final String MODE_VALIDATE = "VALIDATE";

    private static final String MODE_ACTIVITY = "ACTIVITY";

    private final RedisSessionScriptExecutor executor;

    private final RedisSessionKeyFactory keyFactory;

    private final RedisScript<String> registerScript;

    private final RedisScript<String> validateScript;

    private final RedisScript<String> revokeScript;

    RedisBankingSessionStore(
            RedisSessionScriptExecutor executor,
            RedisSessionKeyFactory keyFactory,
            RedisScript<String> registerScript,
            RedisScript<String> validateScript,
            RedisScript<String> revokeScript
    ) {

        this.executor = Objects.requireNonNull(executor);
        this.keyFactory = Objects.requireNonNull(keyFactory);

        this.registerScript =
                Objects.requireNonNull(registerScript);

        this.validateScript =
                Objects.requireNonNull(validateScript);



        this.revokeScript =
                Objects.requireNonNull(revokeScript);
    }

    @Override
    public RegistrationResult register(
            SessionIdentity identity,
            SessionTimeoutPolicy policy,
            Instant authenticatedAt,
            String registrationEventId,
            long generation
    ) {

        if (identity == null
                || policy == null
                || authenticatedAt == null
                || registrationEventId == null
                || registrationEventId.isBlank()
                || generation <= 0) {

            return RegistrationResult.REJECTED;
        }

        String authenticatedAtMs;
        String idleTimeoutMs;
        String absoluteTimeoutMs;
        String terminalRetentionMs;

        try {

            // The Redis schema uses epoch milliseconds.
            // Reject precision loss rather than silently
            // changing authentication timestamps or policies.
            long timestamp = authenticatedAt.toEpochMilli();

            if (timestamp < 0
                    || !Instant.ofEpochMilli(timestamp)
                    .equals(authenticatedAt)) {

                return RegistrationResult.REJECTED;
            }

            authenticatedAtMs = Long.toString(timestamp);

            idleTimeoutMs =
                    durationToMilliseconds(policy.idleTimeout());

            absoluteTimeoutMs =
                    durationToMilliseconds(policy.absoluteTimeout());

            terminalRetentionMs =
                    durationToMilliseconds(policy.terminalRetention());

        } catch (ArithmeticException | IllegalArgumentException ex) {

            return RegistrationResult.REJECTED;
        }

        return execute(
                registerScript,
                identity.issuer(),
                identity.sessionId(),
                RegistrationResult.class,
                RegistrationResult.REJECTED,
                RegistrationResult.UNAVAILABLE,

                identity.issuer(),
                identity.sessionId(),
                identity.subject(),
                authenticatedAtMs,
                registrationEventId,
                Long.toString(generation),
                idleTimeoutMs,
                absoluteTimeoutMs,
                terminalRetentionMs
        );
    }

    @Override
    public AccessResult validate(SessionIdentity identity) {

        // Validation checks the existing session without
        // extending its inactivity deadline.
        return executeAccessOperation(
                identity,
                MODE_VALIDATE
        );
    }

    @Override
    public AccessResult recordActivity(SessionIdentity identity) {

        // Reuse the same validation rules before atomically
        // extending the session's inactivity deadline.
        return executeAccessOperation(
                identity,
                MODE_ACTIVITY
        );
    }

    @Override
    public RevocationResult revoke(SessionIdentity identity) {

        if (identity == null) {
            return RevocationResult.IDENTITY_MISMATCH;
        }

        // Ordinary logout must verify the authenticated
        // subject against the stored session owner.
        return execute(
                revokeScript,
                identity.issuer(),
                identity.sessionId(),
                RevocationResult.class,
                RevocationResult.IDENTITY_MISMATCH,
                RevocationResult.UNAVAILABLE,

                identity.issuer(),
                identity.sessionId(),
                identity.subject(),
                "USER"
        );
    }

    @Override
    public RevocationResult revokeProviderSession(
            String issuer,
            String sessionId
    ) {

        // Trusted administrative events may not contain
        // the terminated user's subject.
        //
        // Only the authenticated provider adapter may
        // invoke this operation.
        return execute(
                revokeScript,
                issuer,
                sessionId,
                RevocationResult.class,
                RevocationResult.IDENTITY_MISMATCH,
                RevocationResult.UNAVAILABLE,

                issuer,
                sessionId,
                "",
                "PROVIDER"
        );
    }

    private AccessResult executeAccessOperation(
            SessionIdentity identity,
            String mode
    ) {

        if (identity == null) {
            return AccessResult.IDENTITY_MISMATCH;
        }

        // Both access operations execute the same script.
        // The internally selected mode determines whether
        // qualifying activity should update the deadline.
        return execute(
                validateScript,
                identity.issuer(),
                identity.sessionId(),
                AccessResult.class,
                AccessResult.IDENTITY_MISMATCH,
                AccessResult.UNAVAILABLE,

                identity.issuer(),
                identity.sessionId(),
                identity.subject(),
                mode
        );
    }

    /**
     * Centralizes script execution and defensive result mapping.
     *
     * Unknown responses and Redis dependency failures must
     * never authorize session access.
     */
    private <T extends Enum<T>> T execute(
            RedisScript<String> script,
            String issuer,
            String sessionId,
            Class<T> resultType,
            T invalidInputResult,
            T unavailableResult,
            String... arguments
    ) {

        String sessionKey;

        try {

            sessionKey = keyFactory.sessionKey(
                    issuer,
                    sessionId
            );

        } catch (IllegalArgumentException ex) {

            // Invalid identifiers must not reach Redis.
            return invalidInputResult;
        }

        String response;

        try {

            response = executor.execute(
                    script,
                    List.of(
                            sessionKey,
                            RECOVERY_GATE_KEY
                    ),
                    arguments
            );

        } catch (DataAccessException ex) {

            // A Redis failure cannot establish that
            // the requested operation completed safely.
            //
            // Do not blindly retry a state-changing script.
            return unavailableResult;
        }

        if (response == null) {
            return unavailableResult;
        }

        try {

            // Accept only explicitly defined result codes.
            return Enum.valueOf(resultType, response);

        } catch (IllegalArgumentException ex) {

            return unavailableResult;
        }
    }

    /**
     * Converts positive durations without silently
     * truncating sub-millisecond precision.
     */
    private static String durationToMilliseconds(
            Duration duration
    ) {

        long milliseconds = duration.toMillis();

        if (milliseconds <= 0
                || !Duration.ofMillis(milliseconds)
                .equals(duration)) {

            throw new IllegalArgumentException(
                    "Duration must use positive millisecond precision"
            );
        }

        return Long.toString(milliseconds);
    }
}