package com.commercialbanking.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match
        .MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response
        .MockRestResponseCreators.*;

class KeycloakSessionStatusVerifierTest {

    private static final String BANK_ISSUER =
            "http://localhost:8180/realms/bank-staff";

    private static final String COMPANY_ISSUER =
            "http://localhost:8180/realms/company";

    private static final String INTROSPECTION_PATH =
            "/protocol/openid-connect/token/introspect";

    private static final String CLIENT_ID =
            "commercial-banking-api";

    private static final String BANK_SECRET =
            "test-bank-secret";

    private static final String COMPANY_SECRET =
            "test-company-secret";

    private static final String TOKEN =
            "test-access-token";

    private MockRestServiceServer server;

    private KeycloakSessionStatusVerifier verifier;

    @BeforeEach
    void setUp() {

        RestClient.Builder builder = RestClient.builder();

        server = MockRestServiceServer
                .bindTo(builder)
                .build();

        verifier = new KeycloakSessionStatusVerifier(
                builder.build(),
                Map.of(
                        BANK_ISSUER,
                        new KeycloakSessionStatusVerifier.RealmClient(
                                URI.create(BANK_ISSUER
                                        + INTROSPECTION_PATH),
                                CLIENT_ID,
                                BANK_SECRET
                        ),

                        COMPANY_ISSUER,
                        new KeycloakSessionStatusVerifier.RealmClient(
                                URI.create(COMPANY_ISSUER
                                        + INTROSPECTION_PATH),
                                CLIENT_ID,
                                COMPANY_SECRET
                        )
                )
        );
    }

    @AfterEach
    void verifyRequests() {
        server.verify();
    }

    @Test
    void acceptsActiveCompanyToken() {

        expectIntrospectionRequest(
                COMPANY_ISSUER, COMPANY_SECRET)
                .andRespond(withSuccess(
                        """
                        {"active": true}
                        """,
                        MediaType.APPLICATION_JSON));

        assertEquals(
                SessionStatus.ACTIVE,
                verifier.verify(COMPANY_ISSUER, TOKEN));
    }

    @Test
    void acceptsActiveBankStaffToken() {

        expectIntrospectionRequest(
                BANK_ISSUER, BANK_SECRET)
                .andRespond(withSuccess(
                        """
                        {"active": true}
                        """,
                        MediaType.APPLICATION_JSON));

        assertEquals(
                SessionStatus.ACTIVE,
                verifier.verify(BANK_ISSUER, TOKEN));
    }

    @Test
    void rejectsInactiveToken() {

        expectIntrospectionRequest(
                COMPANY_ISSUER, COMPANY_SECRET)
                .andRespond(withSuccess(
                        """
                        {"active": false}
                        """,
                        MediaType.APPLICATION_JSON));

        assertEquals(
                SessionStatus.INACTIVE,
                verifier.verify(COMPANY_ISSUER, TOKEN));
    }

    @Test
    void rejectsUnknownIssuer() {

        assertEquals(
                SessionStatus.INACTIVE,
                verifier.verify(
                        "https://untrusted.example/realm",
                        TOKEN));
    }

    @Test
    void rejectsBlankToken() {

        assertEquals(
                SessionStatus.INACTIVE,
                verifier.verify(COMPANY_ISSUER, " "));
    }

    @Test
    void rejectsMissingActiveStatus() {

        expectIntrospectionRequest(
                COMPANY_ISSUER, COMPANY_SECRET)
                .andRespond(withSuccess(
                        "{}",
                        MediaType.APPLICATION_JSON));

        assertEquals(
                SessionStatus.UNAVAILABLE,
                verifier.verify(COMPANY_ISSUER, TOKEN));
    }

    @Test
    void rejectsNonBooleanActiveStatus() {

        expectIntrospectionRequest(
                COMPANY_ISSUER, COMPANY_SECRET)
                .andRespond(withSuccess(
                        """
                        {"active": "true"}
                        """,
                        MediaType.APPLICATION_JSON));

        assertEquals(
                SessionStatus.UNAVAILABLE,
                verifier.verify(COMPANY_ISSUER, TOKEN));
    }

    @Test
    void rejectsMalformedJsonResponse() {

        expectIntrospectionRequest(
                COMPANY_ISSUER, COMPANY_SECRET)
                .andRespond(withSuccess(
                        "{invalid-json",
                        MediaType.APPLICATION_JSON));

        assertEquals(
                SessionStatus.UNAVAILABLE,
                verifier.verify(COMPANY_ISSUER, TOKEN));
    }

    @Test
    void failsClosedWhenClientCredentialsAreRejected() {

        expectIntrospectionRequest(
                COMPANY_ISSUER, COMPANY_SECRET)
                .andRespond(withStatus(
                        HttpStatus.UNAUTHORIZED));

        assertEquals(
                SessionStatus.UNAVAILABLE,
                verifier.verify(COMPANY_ISSUER, TOKEN));
    }

    @Test
    void failsClosedWhenKeycloakIsUnavailable() {

        expectIntrospectionRequest(
                COMPANY_ISSUER, COMPANY_SECRET)
                .andRespond(withStatus(
                        HttpStatus.SERVICE_UNAVAILABLE));

        assertEquals(
                SessionStatus.UNAVAILABLE,
                verifier.verify(COMPANY_ISSUER, TOKEN));
    }

    @Test
    void failsClosedWhenRequestTimesOut() {

        expectIntrospectionRequest(
                COMPANY_ISSUER, COMPANY_SECRET)
                .andRespond(withException(
                        new SocketTimeoutException(
                                "Simulated timeout")));

        assertEquals(
                SessionStatus.UNAVAILABLE,
                verifier.verify(COMPANY_ISSUER, TOKEN));
    }

    @Test
    void rejectsUnexpectedRedirectResponse() {

        expectIntrospectionRequest(
                COMPANY_ISSUER, COMPANY_SECRET)
                .andRespond(withStatus(HttpStatus.FOUND)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("""
                              {"active": true}
                              """));

        assertEquals(
                SessionStatus.UNAVAILABLE,
                verifier.verify(COMPANY_ISSUER, TOKEN));
    }

    private org.springframework.test.web.client
            .ResponseActions expectIntrospectionRequest(
            String issuer,
            String secret) {

        String credentials = CLIENT_ID + ":" + secret;

        String basicAuth = "Basic "
                + Base64.getEncoder().encodeToString(
                credentials.getBytes(
                        StandardCharsets.UTF_8));

        return server.expect(
                        requestTo(issuer + INTROSPECTION_PATH))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(
                        HttpHeaders.AUTHORIZATION,
                        basicAuth))
                .andExpect(content().contentTypeCompatibleWith(
                        MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string(
                        "token=" + TOKEN
                                + "&token_type_hint=access_token"));
    }
}