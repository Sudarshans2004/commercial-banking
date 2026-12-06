package com.commercialbanking.security.session.domain;

/**
 * Uniquely identifies an authenticated banking session.
 *
 * The issuer separates identity providers and realms,
 * the subject identifies the user, and the session ID
 * distinguishes individual login sessions.
 */
public record SessionIdentity(
        String issuer,
        String subject,
        String sessionId
) {

    public SessionIdentity {

        // All three identity components are mandatory.
        // Incomplete session identities must never enter
        // the session management domain.
        requireNonBlank(issuer, "issuer");
        requireNonBlank(subject, "subject");
        requireNonBlank(sessionId, "sessionId");
    }

    private static void requireNonBlank(
            String value,
            String fieldName
    ) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    fieldName + " must not be blank"
            );
        }
    }

    /**
     * Avoid exposing raw identity and session identifiers
     * when the object is accidentally written to logs.
     */
    @Override
    public String toString() {
        return "SessionIdentity[redacted]";
    }
}