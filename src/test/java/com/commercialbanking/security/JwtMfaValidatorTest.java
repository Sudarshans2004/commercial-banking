package com.commercialbanking.security;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtMfaValidatorTest {

    private final JwtMfaValidator validator = new JwtMfaValidator();

    @Test
    void acceptsPasswordAndOtpWithAdditionalMethods() {
        assertFalse(validator.validate(
                token(List.of("otp", "pwd", "hwk"))
        ).hasErrors());
    }

    @Test
    void rejectsMissingAmr() {
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject("test-user")
                .build();

        assertTrue(validator.validate(jwt).hasErrors());
    }

    @Test
    void rejectsEmptyAmr() {
        assertTrue(validator.validate(token(List.of())).hasErrors());
    }

    @Test
    void rejectsPasswordOnly() {
        assertTrue(validator.validate(token(List.of("pwd"))).hasErrors());
    }

    @Test
    void rejectsOtpOnly() {
        assertTrue(validator.validate(token(List.of("otp"))).hasErrors());
    }

    @Test
    void rejectsStringInsteadOfArray() {
        assertTrue(validator.validate(token("pwd otp")).hasErrors());
    }

    @Test
    void rejectsNonStringArrayElement() {
        assertTrue(validator.validate(
                token(List.of("pwd", "otp", 123))
        ).hasErrors());
    }

    private Jwt token(Object amr) {
        return Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject("test-user")
                .claim("amr", amr)
                .build();
    }
}