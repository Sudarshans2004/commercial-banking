package com.commercialbanking.security;

import java.util.List;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

final class JwtMfaValidator implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2Error MFA_REQUIRED = new OAuth2Error(
            "invalid_token",
            "Password and OTP authentication are required",
            null
    );

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        Object claim = jwt.getClaims().get("amr");

        if (claim instanceof List<?> methods
                && methods.stream().allMatch(String.class::isInstance)
                && methods.contains("pwd")
                && methods.contains("otp")) {
            return OAuth2TokenValidatorResult.success();
        }

        return OAuth2TokenValidatorResult.failure(MFA_REQUIRED);
    }
}