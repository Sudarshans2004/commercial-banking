package com.commercialbanking.security.session.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class SessionIdentityTest {

    private static final String BANK_ISSUER =
            "http://localhost:8180/realms/bank-staff";

    private static final String COMPANY_ISSUER =
            "http://localhost:8180/realms/company";

    private static final String SUBJECT = "user-101";

    private static final String SESSION_ID = "session-001";

    @Test
    void createsValidSessionIdentity() {

        SessionIdentity identity = new SessionIdentity(
                BANK_ISSUER,
                SUBJECT,
                SESSION_ID
        );

        assertEquals(BANK_ISSUER, identity.issuer());
        assertEquals(SUBJECT, identity.subject());
        assertEquals(SESSION_ID, identity.sessionId());
    }

    @Test
    void identicalValuesRepresentSameIdentity() {

        SessionIdentity first = new SessionIdentity(
                BANK_ISSUER, SUBJECT, SESSION_ID
        );

        SessionIdentity second = new SessionIdentity(
                BANK_ISSUER, SUBJECT, SESSION_ID
        );

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
    }

    @Test
    void differentIssuersRepresentDifferentIdentities() {

        // Identical user and session IDs must not cause
        // collisions between the bank and company realms.
        SessionIdentity bankSession = new SessionIdentity(
                BANK_ISSUER, SUBJECT, SESSION_ID
        );

        SessionIdentity companySession = new SessionIdentity(
                COMPANY_ISSUER, SUBJECT, SESSION_ID
        );

        assertNotEquals(bankSession, companySession);
    }

    @Test
    void sameUserCanHaveDifferentSessions() {

        // Logging in from multiple devices must produce
        // independently identifiable banking sessions.
        SessionIdentity first = new SessionIdentity(
                COMPANY_ISSUER, SUBJECT, "session-001"
        );

        SessionIdentity second = new SessionIdentity(
                COMPANY_ISSUER, SUBJECT, "session-002"
        );

        assertNotEquals(first, second);
    }

    @Test
    void differentSubjectsRepresentDifferentIdentities() {

        // A different subject must never be treated as
        // the owner of an existing session.
        SessionIdentity first = new SessionIdentity(
                COMPANY_ISSUER, "user-101", SESSION_ID
        );

        SessionIdentity second = new SessionIdentity(
                COMPANY_ISSUER, "user-102", SESSION_ID
        );

        assertNotEquals(first, second);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void rejectsInvalidIdentityComponents(String invalidValue) {

        // Missing or blank identity components must
        // be rejected before session storage is accessed.
        assertAll(
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> new SessionIdentity(
                                invalidValue, SUBJECT, SESSION_ID
                        )
                ),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> new SessionIdentity(
                                BANK_ISSUER, invalidValue, SESSION_ID
                        )
                ),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> new SessionIdentity(
                                BANK_ISSUER, SUBJECT, invalidValue
                        )
                )
        );
    }

    @Test
    void doesNotExposeIdentityInToString() {

        SessionIdentity identity = new SessionIdentity(
                BANK_ISSUER, SUBJECT, SESSION_ID
        );

        // Prevent accidental disclosure through logging
        // of the complete domain object.
        assertEquals(
                "SessionIdentity[redacted]",
                identity.toString()
        );
    }
}