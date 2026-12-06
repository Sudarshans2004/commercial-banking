package com.commercialbanking.security.session.infrastructure.redis;

import com.commercialbanking.security.session.domain.SessionIdentity;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class RedisSessionKeyFactoryTest {

    private static final String BANK_ISSUER =
            "http://localhost:8180/realms/bank-staff";

    private static final String COMPANY_ISSUER =
            "http://localhost:8180/realms/company";

    private static final String SUBJECT = "user-101";

    private static final String SESSION_ID = "session-001";

    private final RedisSessionKeyFactory factory =
            new RedisSessionKeyFactory();

    @Test
    void generatesDeterministicSessionKeys() {

        String first = factory.sessionKey(
                BANK_ISSUER,
                SESSION_ID
        );

        String second = factory.sessionKey(
                BANK_ISSUER,
                SESSION_ID
        );

        assertEquals(first, second);
    }

    @Test
    void generatesSameKeyForIdentityAndProviderEvent() {

        SessionIdentity identity = new SessionIdentity(
                BANK_ISSUER,
                SUBJECT,
                SESSION_ID
        );

        // Registration, validation and provider revocation
        // must locate exactly the same Redis record.
        assertEquals(
                factory.sessionKey(identity),
                factory.sessionKey(
                        BANK_ISSUER,
                        SESSION_ID
                )
        );
    }

    @Test
    void differentIssuersProduceDifferentKeys() {

        // Identical session IDs across realms must
        // not share application session state.
        assertNotEquals(
                factory.sessionKey(BANK_ISSUER, SESSION_ID),
                factory.sessionKey(COMPANY_ISSUER, SESSION_ID)
        );
    }

    @Test
    void differentSessionsProduceDifferentKeys() {

        assertNotEquals(
                factory.sessionKey(
                        COMPANY_ISSUER,
                        "session-001"
                ),
                factory.sessionKey(
                        COMPANY_ISSUER,
                        "session-002"
                )
        );
    }

    @Test
    void subjectDoesNotChangeSessionKey() {

        SessionIdentity first = new SessionIdentity(
                COMPANY_ISSUER,
                "user-101",
                SESSION_ID
        );

        SessionIdentity second = new SessionIdentity(
                COMPANY_ISSUER,
                "user-102",
                SESSION_ID
        );

        // Ownership is verified from stored session data,
        // not by creating a separate key for each subject.
        assertEquals(
                factory.sessionKey(first),
                factory.sessionKey(second)
        );
    }

    @Test
    void delimiterCharactersDoNotCreateAmbiguousKeys() {

        assertNotEquals(
                factory.sessionKey("a:b", "c"),
                factory.sessionKey("a", "b:c")
        );
    }

    @Test
    void generatesVersionedKeyWithoutRawIdentifiers() {

        String key = factory.sessionKey(
                COMPANY_ISSUER,
                SESSION_ID
        );

        assertAll(
                () -> assertTrue(
                        key.matches(
                                "banking:session:v1:"
                                        + "[0-9a-f]{64}:"
                                        + "[0-9a-f]{64}"
                        )
                ),
                () -> assertEquals(148, key.length()),
                () -> assertFalse(
                        key.contains(COMPANY_ISSUER)
                ),
                () -> assertFalse(
                        key.contains(SESSION_ID)
                )
        );
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void rejectsMissingOrBlankIdentifiers(String invalid) {

        assertAll(
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> factory.sessionKey(
                                invalid,
                                SESSION_ID
                        )
                ),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> factory.sessionKey(
                                COMPANY_ISSUER,
                                invalid
                        )
                )
        );
    }

    @Test
    void rejectsOversizedIdentifiers() {

        assertAll(
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> factory.sessionKey(
                                "a".repeat(2049),
                                SESSION_ID
                        )
                ),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> factory.sessionKey(
                                COMPANY_ISSUER,
                                "a".repeat(513)
                        )
                )
        );
    }

    @Test
    void enforcesUtf8ByteLengthInsteadOfCharacterCount() {

        // Each of these characters occupies two UTF-8 bytes.
        String oversizedSessionId = "\u00E9".repeat(257);

        assertThrows(
                IllegalArgumentException.class,
                () -> factory.sessionKey(
                        COMPANY_ISSUER,
                        oversizedSessionId
                )
        );
    }

    @Test
    void rejectsMalformedUnicode() {

        String malformed = "\uD800";

        assertAll(
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> factory.sessionKey(
                                malformed,
                                SESSION_ID
                        )
                ),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> factory.sessionKey(
                                COMPANY_ISSUER,
                                malformed
                        )
                )
        );
    }

    @Test
    void acceptsIdentifiersAtMaximumLength() {

        assertDoesNotThrow(
                () -> factory.sessionKey(
                        "a".repeat(2048),
                        "b".repeat(512)
                )
        );
    }

    @Test
    void rejectsMissingSessionIdentity() {

        assertThrows(
                NullPointerException.class,
                () -> factory.sessionKey(null)
        );
    }
}