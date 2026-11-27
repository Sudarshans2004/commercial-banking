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

class SignedTokenAuthenticationTest {

    private static final String API_AUDIENCE = "commercial-banking-api";

    private HttpServer server;
    private RSAKey bankKey;
    private RSAKey companyKey;
    private String bankIssuer;
    private String companyIssuer;
    private JwtIssuerAuthenticationManagerResolver resolver;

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

        resolver = new FoundationSecurity().trustedIssuers(
                bankIssuer,
                companyIssuer,
                API_AUDIENCE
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
    }
}