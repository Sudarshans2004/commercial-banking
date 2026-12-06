package com.commercialbanking.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtIssuerAuthenticationManagerResolver;
import java.util.List;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import org.springframework.security.authentication.AuthenticationServiceException;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;

class SignedTokenAuthenticationTest {

    private static final String API_AUDIENCE = "commercial-banking-api";

    private HttpServer server;
    private RSAKey bankKey;
    private RSAKey companyKey;
    private String bankIssuer;
    private String companyIssuer;
    private JwtIssuerAuthenticationManagerResolver resolver;

    private final SessionStatusVerifier sessionStatusVerifier =
            mock(SessionStatusVerifier.class);


    @BeforeEach
    void setUp() throws Exception {

        bankKey = new RSAKeyGenerator(2048)
                .keyID("bank-test-key")
                .generate();

        companyKey = new RSAKeyGenerator(2048)
                .keyID("company-test-key")
                .generate();

        server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0),
                0
        );

        String baseUrl = "http://127.0.0.1:"
                + server.getAddress().getPort();

        bankIssuer = baseUrl + "/realms/bank-staff";
        companyIssuer = baseUrl + "/realms/company";

        registerIssuer("/realms/bank-staff", bankIssuer, bankKey);
        registerIssuer("/realms/company", companyIssuer, companyKey);

        server.start();
        when(sessionStatusVerifier.verify(
                anyString(),
                anyString()
        )).thenReturn(SessionStatus.ACTIVE);

        resolver = new FoundationSecurity().trustedIssuers(
                bankIssuer,
                companyIssuer,
                API_AUDIENCE,
                sessionStatusVerifier,
                false,
                null
        );
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void acceptsValidBankStaffToken() throws Exception {
        String token = signedToken(
                bankIssuer, API_AUDIENCE, bankKey,
                Instant.now().plusSeconds(300)
        );

        Authentication result = authenticate(token);

        assertTrue(result.isAuthenticated());
        assertEquals("test-user", result.getName());
    }

    @Test
    void acceptsValidCompanyToken() throws Exception {
        String token = signedToken(
                companyIssuer, API_AUDIENCE, companyKey,
                Instant.now().plusSeconds(300)
        );

        Authentication result = authenticate(token);

        assertTrue(result.isAuthenticated());
        assertEquals("test-user", result.getName());
    }

    @Test
    void rejectsSignedTokenWithWrongAudience() throws Exception {
        String token = signedToken(
                bankIssuer, "another-api", bankKey,
                Instant.now().plusSeconds(300)
        );

        assertThrows(
                InvalidBearerTokenException.class,
                () -> authenticate(token)
        );
        verifyNoInteractions(sessionStatusVerifier);
    }

    @Test
    void rejectsExpiredSignedToken() throws Exception {
        String token = signedToken(
                bankIssuer, API_AUDIENCE, bankKey,
                Instant.now().minusSeconds(300)
        );

        assertThrows(
                InvalidBearerTokenException.class,
                () -> authenticate(token)
        );
    }

    @Test
    void rejectsTokenSignedWithUntrustedKey() throws Exception {
        RSAKey untrustedKey = new RSAKeyGenerator(2048)
                .keyID(bankKey.getKeyID())
                .generate();

        String token = signedToken(
                bankIssuer, API_AUDIENCE, untrustedKey,
                Instant.now().plusSeconds(300)
        );

        assertThrows(
                InvalidBearerTokenException.class,
                () -> authenticate(token)
        );
        verifyNoInteractions(sessionStatusVerifier);
    }

    private Authentication authenticate(String token) {
        var manager = resolver.resolve(new MockHttpServletRequest());

        return manager.authenticate(
                new BearerTokenAuthenticationToken(token)
        );
    }

    private String signedToken(
            String issuer,
            String audience,
            RSAKey signingKey,
            Instant expiresAt) throws JOSEException {

        return signedToken(
                issuer,
                audience,
                signingKey,
                expiresAt,
                List.of("pwd", "otp")
        );
    }

    private String signedToken(
            String issuer,
            String audience,
            RSAKey signingKey,
            Instant expiresAt,
            List<String> authenticationMethods) throws JOSEException {

        JWTClaimsSet.Builder claimsBuilder = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject("test-user")
                .audience(audience)
                .issueTime(Date.from(Instant.now().minusSeconds(600)))
                .expirationTime(Date.from(expiresAt));

        if (authenticationMethods != null) {
            claimsBuilder.claim("amr", authenticationMethods);
        }

        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID(signingKey.getKeyID())
                .build();

        SignedJWT jwt = new SignedJWT(header, claimsBuilder.build());
        jwt.sign(new RSASSASigner(signingKey));

        return jwt.serialize();
    }

    private void registerIssuer(
            String path,
            String issuer,
            RSAKey key) {

        String discovery = """
                {
                    "issuer": "%s",
                    "jwks_uri": "%s/certs"
                }
                """.formatted(issuer, issuer);

        serveJson(path + "/.well-known/openid-configuration", discovery);
        serveJson(
                path + "/certs",
                new JWKSet(key.toPublicJWK()).toString()
        );
    }

    private void serveJson(String path, String body) {
        server.createContext(path, exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);

            exchange.getResponseHeaders()
                    .set("Content-Type", "application/json");

            try {
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            } finally {
                exchange.close();
            }
        });
    }
    @Test
    void rejectsSignedTokenWithoutMfaEvidence() throws Exception {
        String token = signedToken(
                bankIssuer,
                API_AUDIENCE,
                bankKey,
                Instant.now().plusSeconds(300),
                null
        );

        assertThrows(
                InvalidBearerTokenException.class,
                () -> authenticate(token)
        );
        verifyNoInteractions(sessionStatusVerifier);
    }

    @Test
    void rejectsSignedCompanyTokenWithPasswordOnly() throws Exception {
        String token = signedToken(
                companyIssuer,
                API_AUDIENCE,
                companyKey,
                Instant.now().plusSeconds(300),
                List.of("pwd")
        );

        assertThrows(
                InvalidBearerTokenException.class,
                () -> authenticate(token)
        );
        verifyNoInteractions(sessionStatusVerifier);
    }
    /**
     * Verifies that a cryptographically valid bank staff JWT
     * is rejected when its associated session has been revoked.
     */
    @Test
    void rejectsValidBankTokenWithRevokedSession()
            throws Exception {

        String token = signedToken(
                bankIssuer,
                API_AUDIENCE,
                bankKey,
                Instant.now().plusSeconds(300)
        );

        when(sessionStatusVerifier.verify(bankIssuer, token))
                .thenReturn(SessionStatus.INACTIVE);

        assertThrows(
                InvalidBearerTokenException.class,
                () -> authenticate(token)
        );

        verify(sessionStatusVerifier)
                .verify(bankIssuer, token);
    }
    /**
     * Verifies that company users cannot reuse valid JWTs
     * associated with inactive or revoked identity sessions.
     */
    @Test
    void rejectsValidCompanyTokenWithRevokedSession()
            throws Exception {

        String token = signedToken(
                companyIssuer,
                API_AUDIENCE,
                companyKey,
                Instant.now().plusSeconds(300)
        );

        when(sessionStatusVerifier.verify(companyIssuer, token))
                .thenReturn(SessionStatus.INACTIVE);

        assertThrows(
                InvalidBearerTokenException.class,
                () -> authenticate(token)
        );

        verify(sessionStatusVerifier)
                .verify(companyIssuer, token);
    }
    /**
     * Verifies fail-closed authentication when the identity
     * provider cannot confirm the current session status.
     *
     * A valid JWT alone is insufficient to grant access.
     */
    @Test
    void rejectsValidTokenWhenSessionVerifierIsUnavailable()
            throws Exception {

        String token = signedToken(
                companyIssuer,
                API_AUDIENCE,
                companyKey,
                Instant.now().plusSeconds(300)
        );

        when(sessionStatusVerifier.verify(companyIssuer, token))
                .thenReturn(SessionStatus.UNAVAILABLE);

        assertThrows(
                AuthenticationServiceException.class,
                () -> authenticate(token)
        );

        verify(sessionStatusVerifier)
                .verify(companyIssuer, token);
    }
    /**
     * Verifies that session status is checked again on each
     * authentication attempt, even when the same valid JWT
     * was successfully authenticated earlier.
     *
     * Prevents stale authentication decisions from allowing
     * continued access after session revocation.
     */
    @Test
    void rejectsPreviouslyAcceptedTokenAfterSessionRevocation()
            throws Exception {

        String token = signedToken(
                companyIssuer,
                API_AUDIENCE,
                companyKey,
                Instant.now().plusSeconds(300)
        );

        // Simulate an active session followed by revocation.
        when(sessionStatusVerifier.verify(companyIssuer, token))
                .thenReturn(
                        SessionStatus.ACTIVE,
                        SessionStatus.INACTIVE
                );

        // First authentication attempt must succeed.
        Authentication firstResult = authenticate(token);

        assertTrue(firstResult.isAuthenticated());

        // Second attempt uses exactly the same JWT.
        // Authentication must now fail.
        assertThrows(
                InvalidBearerTokenException.class,
                () -> authenticate(token)
        );

        // Prove that session verification occurred twice.
        verify(sessionStatusVerifier, times(2))
                .verify(companyIssuer, token);
    }
}