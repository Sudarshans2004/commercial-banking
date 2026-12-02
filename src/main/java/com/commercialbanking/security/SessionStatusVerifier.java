package com.commercialbanking.security;

public interface SessionStatusVerifier {

    SessionStatus verify(
            String issuer,
            String accessToken
    );
}