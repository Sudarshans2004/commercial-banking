package com.commercialbanking.security;

import com.commercialbanking.common.web.CorrelationIdFilter;
import com.commercialbanking.user.application.CompanyUserListService;
import com.commercialbanking.user.application.CompanyUserMemberService;
import com.commercialbanking.user.application.CompanyUserSummary;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.*;

import static org.springframework.security.test.web.servlet.setup
        .SecurityMockMvcConfigurers.springSecurity;

import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.get;

import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.*;

@SpringJUnitWebConfig(
        CompanyUserEndpointSecurityTest.TestConfiguration.class
)
@TestPropertySource(properties = {
        "app.identity.audience=commercial-banking-api",

        // Redis validation was tested separately.
        "app.identity.events.enabled=false"
})
@DirtiesContext(
        classMode = DirtiesContext.ClassMode.AFTER_CLASS
)
class CompanyUserSignedTokenSecurityTest {

    private static final String AUDIENCE =
            "commercial-banking-api";

    private static final String USERS_PATH =
            "/api/v1/company/users";

    private static final UUID MEMBER_ID =
            UUID.fromString(
                    "550e8400-e29b-41d4-a716-446655440000");

    private static final String DETAIL_PATH =
            USERS_PATH + "/" + MEMBER_ID;

    private static final String CORRELATION_ID =
            "8c531cbe-a916-4e65-a716-f9ca5a68e816";

    private static final List<String> MFA =
            List.of("pwd", "otp");


    // Local test identity provider infrastructure.
    private static HttpServer server;

    private static RSAKey bankKey;

    private static RSAKey companyKey;

    private static String bankIssuer;

    private static String companyIssuer;


    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CompanyUserListService listService;

    @Autowired
    private CompanyUserMemberService memberService;

    @Autowired
    private SessionStatusVerifier sessionStatusVerifier;

    private MockMvc mvc;


    /**
     * Conditions under which JWT authentication must fail.
     */
    private enum InvalidTokenScenario {

        WRONG_AUDIENCE,

        EXPIRED,

        UNTRUSTED_SIGNING_KEY,

        PASSWORD_ONLY,

        MISSING_MFA,

        UNTRUSTED_ISSUER
    }


    /**
     * Starts a local identity-provider test server before
     * Spring initializes the security configuration.
     *
     * The server exposes discovery metadata and public
     * signing keys, but never exposes private RSA keys.
     */
    @DynamicPropertySource
    static void identityProperties(
            DynamicPropertyRegistry registry) throws Exception {

        bankKey = new RSAKeyGenerator(2048)
                .keyID("bank-test-key")
                .generate();

        companyKey = new RSAKeyGenerator(2048)
                .keyID("company-test-key")
                .generate();


        // Bind only to localhost and use a dynamically
        // allocated port to avoid port conflicts.
        server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0),
                0
        );

        String baseUrl = "http://127.0.0.1:"
                + server.getAddress().getPort();

        bankIssuer = baseUrl + "/realms/bank-staff";

        companyIssuer = baseUrl + "/realms/company";


        registerIssuer(
                "/realms/bank-staff",
                bankIssuer,
                bankKey
        );

        registerIssuer(
                "/realms/company",
                companyIssuer,
                companyKey
        );

        server.start();


        // Configure the actual production security
        // resolver to trust our two local test issuers.
        registry.add(
                "app.identity.bank-staff.issuer-uri",
                () -> bankIssuer
        );

        registry.add(
                "app.identity.company.issuer-uri",
                () -> companyIssuer
        );
    }


    @BeforeEach
    void setup() {

        reset(
                sessionStatusVerifier,
                listService,
                memberService
        );

        // Simulate active provider sessions by default.
        // JWT signature validation itself is not mocked.
        when(sessionStatusVerifier.verify(
                anyString(),
                anyString()
        )).thenReturn(SessionStatus.ACTIVE);


        mvc = MockMvcBuilders
                .webAppContextSetup(context)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
    }


    @AfterAll
    static void stopIdentityServer() {

        // Release the local HTTP server after testing.
        if (server != null) {
            server.stop(0);
        }
    }
    @Test
    void acceptsValidSignedCompanyToken()
            throws Exception {

        // Generate a valid company token containing
        // the correct audience and MFA evidence.
        String token = signedToken(
                companyIssuer,
                AUDIENCE,
                companyKey,
                Instant.now().plusSeconds(300),
                MFA
        );


        when(listService.list(null, null, 25, null))

                .thenReturn(
                        new CompanyUserListService.Result(
                                List.of(),
                                null,
                                25
                        )
                );


        when(memberService.detail(MEMBER_ID))

                .thenReturn(
                        new CompanyUserSummary(
                                MEMBER_ID,
                                "Emma",
                                "Smith",
                                "emma.smith",
                                "INVITED",
                                1L
                        )
                );


        // Send an actual signed JWT through the HTTP header.
        mvc.perform(get(USERS_PATH)

                        .header(
                                "Authorization",
                                "Bearer " + token
                        )

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        ))

                .andExpect(status().isOk())

                .andExpect(jsonPath("$.data").isArray())

                .andExpect(jsonPath("$.meta.correlationId")
                        .value(CORRELATION_ID));


        // Verify the same JWT can access member details.
        mvc.perform(get(DETAIL_PATH)

                        .header(
                                "Authorization",
                                "Bearer " + token
                        )

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        ))

                .andExpect(status().isOk())

                .andExpect(jsonPath("$.data.id")
                        .value(MEMBER_ID.toString()));


        verify(listService)
                .list(null, null, 25, null);

        verify(memberService)
                .detail(MEMBER_ID);


        // Each HTTP request must independently verify
        // the current identity-provider session.
        verify(sessionStatusVerifier, times(2))
                .verify(companyIssuer, token);
    }
    @Test
    void rejectsValidBankStaffTokenFromCompanyEndpoints()
            throws Exception {

        // This token is cryptographically valid,
        // but belongs to the bank-staff realm.
        String token = signedToken(
                bankIssuer,
                AUDIENCE,
                bankKey,
                Instant.now().plusSeconds(300),
                MFA
        );


        assertBothEndpointsRejected(
                token,
                403,
                "ACTION_FORBIDDEN"
        );


        // Authentication succeeds, including provider
        // session verification, before authorization fails.
        verify(sessionStatusVerifier, times(2))
                .verify(bankIssuer, token);


        // Bank-staff identities must never reach
        // company administration business services.
        verifyNoInteractions(
                listService,
                memberService
        );
    }
    @ParameterizedTest
    @EnumSource(InvalidTokenScenario.class)
    void rejectsInvalidSignedTokens(
            InvalidTokenScenario scenario)
            throws Exception {

        // Start with a valid company token configuration.
        String issuer = companyIssuer;

        String audience = AUDIENCE;

        RSAKey signingKey = companyKey;

        Instant expiresAt =
                Instant.now().plusSeconds(300);

        List<String> authenticationMethods = MFA;


        // Modify only the condition being tested.
        switch (scenario) {

            case WRONG_AUDIENCE -> {

                // Token was issued for another application.
                audience = "another-api";
            }

            case EXPIRED -> {

                // Token expired beyond the permitted clock skew.
                expiresAt =
                        Instant.now().minusSeconds(300);
            }

            case UNTRUSTED_SIGNING_KEY -> {

                // Generate a different private key using
                // the same key ID to test signature validation.
                signingKey = new RSAKeyGenerator(2048)

                        .keyID(companyKey.getKeyID())

                        .generate();
            }

            case PASSWORD_ONLY -> {

                // Password authentication without OTP.
                authenticationMethods = List.of("pwd");
            }

            case MISSING_MFA -> {

                // Omit the amr claim entirely.
                authenticationMethods = null;
            }

            case UNTRUSTED_ISSUER -> {

                // Use an issuer outside the configured
                // bank-staff and company issuer allowlist.
                issuer = companyIssuer + "/untrusted";
            }
        }


        // Generate the actual signed JWT with the
        // invalid authentication condition.
        String token = signedToken(
                issuer,
                audience,
                signingKey,
                expiresAt,
                authenticationMethods
        );


        assertBothEndpointsRejected(
                token,
                401,
                "AUTHENTICATION_REQUIRED"
        );


        // Cryptographically invalid or untrusted tokens
        // must never reach provider session verification.
        verifyNoInteractions(sessionStatusVerifier);


        // They must also never reach business execution.
        verifyNoInteractions(
                listService,
                memberService
        );
    }
    @Test
    void rejectsPreviouslyAcceptedTokenAfterRevocation()
            throws Exception {

        String token = signedToken(
                companyIssuer,
                AUDIENCE,
                companyKey,
                Instant.now().plusSeconds(300),
                MFA
        );


        // The first request has an active session.
        // Subsequent requests encounter a revoked session.
        when(sessionStatusVerifier.verify(
                companyIssuer,
                token
        )).thenReturn(
                SessionStatus.ACTIVE,
                SessionStatus.INACTIVE
        );


        when(listService.list(null, null, 25, null))

                .thenReturn(
                        new CompanyUserListService.Result(
                                List.of(),
                                null,
                                25
                        )
                );


        // First request succeeds.
        mvc.perform(get(USERS_PATH)

                        .header(
                                "Authorization",
                                "Bearer " + token
                        ))

                .andExpect(status().isOk());


        verify(listService)
                .list(null, null, 25, null);


        // Clear recorded business invocations before
        // attempting to reuse the revoked token.
        clearInvocations(
                listService,
                memberService
        );


        // The exact same cryptographically valid JWT
        // must now be rejected at both endpoints.
        assertBothEndpointsRejected(
                token,
                401,
                "AUTHENTICATION_REQUIRED"
        );


        // One successful request and two rejected requests.
        verify(sessionStatusVerifier, times(3))
                .verify(companyIssuer, token);


        // The revoked session must not reach
        // either business service again.
        verifyNoInteractions(
                listService,
                memberService
        );
    }
    /**
     * Verifies that both company user read endpoints
     * return consistent security error responses.
     */
    private void assertBothEndpointsRejected(
            String token,
            int expectedStatus,
            String expectedCode) throws Exception {

        for (String path : List.of(
                USERS_PATH,
                DETAIL_PATH
        )) {

            var response = mvc.perform(get(path)

                            .header(
                                    "Authorization",
                                    "Bearer " + token
                            )

                            .header(
                                    "X-Correlation-ID",
                                    CORRELATION_ID
                            ))

                    .andExpect(
                            status().is(expectedStatus)
                    )

                    .andExpect(header().string(
                            "X-Correlation-ID",
                            CORRELATION_ID
                    ))

                    .andExpect(jsonPath("$.error.code")
                            .value(expectedCode))

                    .andExpect(jsonPath("$.error.correlationId")
                            .value(CORRELATION_ID));


            // Invalid or revoked JWTs require the
            // existing invalid-token challenge.
            if (expectedStatus == 401) {

                response.andExpect(header().string(
                        "WWW-Authenticate",
                        "Bearer error=\"invalid_token\""
                ));
            }
        }
    }


    // Add the test methods here.


    /**
     * Generates a real RSA-signed JWT for the supplied
     * issuer, audience and authentication evidence.
     */
    private String signedToken(
            String issuer,
            String audience,
            RSAKey signingKey,
            Instant expiresAt,
            List<String> authenticationMethods)
            throws Exception {

        JWTClaimsSet.Builder claims =
                new JWTClaimsSet.Builder()

                        .issuer(issuer)

                        .subject("company-test-user")

                        .audience(audience)

                        .issueTime(Date.from(
                                Instant.now().minusSeconds(600)))

                        .expirationTime(Date.from(expiresAt))

                        .claim("sid", UUID.randomUUID().toString());


        // Allow tests to simulate missing MFA evidence.
        if (authenticationMethods != null) {

            claims.claim("amr", authenticationMethods);
        }


        JWSHeader header =
                new JWSHeader.Builder(JWSAlgorithm.RS256)

                        .keyID(signingKey.getKeyID())

                        .build();


        SignedJWT jwt = new SignedJWT(
                header,
                claims.build()
        );

        // Sign the JWT using the actual RSA private key.
        jwt.sign(new RSASSASigner(signingKey));

        return jwt.serialize();
    }


    /**
     * Publishes the issuer's discovery metadata and
     * public JSON Web Key Set.
     */
    private static void registerIssuer(
            String path,
            String issuer,
            RSAKey key) {

        String discovery = """
                {
                    "issuer": "%s",
                    "jwks_uri": "%s/certs"
                }
                """.formatted(issuer, issuer);

        serveJson(
                path + "/.well-known/openid-configuration",
                discovery
        );

        serveJson(
                path + "/certs",
                new JWKSet(key.toPublicJWK()).toString()
        );
    }


    /**
     * Serves test identity-provider JSON responses.
     */
    private static void serveJson(
            String path,
            String body) {

        server.createContext(path, exchange -> {

            byte[] bytes =
                    body.getBytes(StandardCharsets.UTF_8);

            exchange.getResponseHeaders()
                    .set(
                            "Content-Type",
                            "application/json"
                    );

            try {

                exchange.sendResponseHeaders(
                        200,
                        bytes.length
                );

                exchange.getResponseBody()
                        .write(bytes);

            } finally {

                exchange.close();
            }
        });
    }
}