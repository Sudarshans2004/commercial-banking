package com.commercialbanking.security;

public interface SessionTerminationProvider {

    SessionTerminationStatus terminate(
            String issuer,
            String sessionId
    );
}