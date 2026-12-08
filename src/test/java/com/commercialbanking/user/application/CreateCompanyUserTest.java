package com.commercialbanking.user.application;

import static org.junit.jupiter.api.Assertions.*;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

class CreateCompanyUserTest {

    private static final ValidatorFactory FACTORY =
            Validation.buildDefaultValidatorFactory();

    @AfterAll
    static void close() {
        FACTORY.close();
    }

    @Test
    void normalizesWhitespaceAndDomainWithoutChangingEmailLocalPart() {

        var request = new CreateCompanyUser(
                " Emma ", " Wilson ", " Emma.Wilson ",
                " Emma@ABC.EXAMPLE ", null);

        assertEquals("Emma", request.firstName());
        assertEquals("Wilson", request.lastName());
        assertEquals("Emma.Wilson", request.username());
        assertEquals("Emma@abc.example", request.email());

        assertTrue(FACTORY.getValidator()
                .validate(request).isEmpty());
    }

    @Test
    void rejectsInvalidRequiredFieldsAndPhone() {

        for (var request : new CreateCompanyUser[]{
                new CreateCompanyUser("", "Wilson", "emma",
                        "e@example.test", null),

                new CreateCompanyUser("Emma", null, "emma",
                        "e@example.test", null),

                new CreateCompanyUser("x".repeat(71), "Wilson",
                        "emma", "e@example.test", null),

                new CreateCompanyUser("Emma", "Wilson", "ab",
                        "e@example.test", null),

                new CreateCompanyUser("Emma", "Wilson",
                        "user name", "e@example.test", null),

                new CreateCompanyUser("Emma", "Wilson", "emma",
                        "invalid", null),

                new CreateCompanyUser("Emma", "Wilson", "emma",
                        "e@example.test", ""),

                new CreateCompanyUser("Emma", "Wilson", "emma",
                        "e@example.test", "+0123"),

                new CreateCompanyUser("Emma", "Wilson", "emma",
                        "e@example.test", "1234567890")
        }) {
            assertFalse(FACTORY.getValidator()
                    .validate(request).isEmpty());
        }
    }

    @Test
    void acceptsUnicodeNamesAndDocumentedBoundaries() {

        var request = new CreateCompanyUser(
                "Émma", "李", "u".repeat(64),
                "e@example.test", "+12025550107");

        assertTrue(FACTORY.getValidator()
                .validate(request).isEmpty());
    }

    @Test
    void canonicalDigestMatchesNormalizationButDistinguishesBodies() {

        var first = new CreateCompanyUser(
                " Emma ", "Wilson", "EMMA",
                "e@EXAMPLE.TEST", null);

        var same = new CreateCompanyUser(
                "Emma", "Wilson", "emma",
                "e@example.test", null);

        assertArrayEquals(
                MemberCreationDigest.body(first),
                MemberCreationDigest.body(same));

        assertFalse(java.util.Arrays.equals(
                MemberCreationDigest.body(first),
                MemberCreationDigest.body(
                        new CreateCompanyUser(
                                "Emma", "Jones", "emma",
                                "e@example.test", null))));
    }
}