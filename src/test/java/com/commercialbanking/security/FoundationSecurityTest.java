package com.commercialbanking.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtAudienceValidator;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class FoundationSecurityTest {

    @Test
    void rejectsMalformedBearerToken() {
        FoundationSecurity configuration =
                new FoundationSecurity();

        SessionStatusVerifier sessionStatusVerifier =
                mock(SessionStatusVerifier.class);

        var resolver = configuration.trustedIssuers(
                "https://identity.example/bank-staff",
                "https://identity.example/company",
                "commercial-banking-api",
                sessionStatusVerifier,
                false,
                null
        );

        var authenticationManager =
                resolver.resolve(new MockHttpServletRequest());

        var authentication =
                new BearerTokenAuthenticationToken("invalid-token");

        assertThrows(
                InvalidBearerTokenException.class,
                () -> authenticationManager.authenticate(authentication)
        );

        verifyNoInteractions(sessionStatusVerifier);
    }

    @Test
    void rejectsTokenFromMasterRealm() {
        FoundationSecurity configuration = new FoundationSecurity();
        SessionStatusVerifier sessionStatusVerifier =
                mock(SessionStatusVerifier.class);

        var resolver = configuration.trustedIssuers(
                "https://identity.example/bank-staff",
                "https://identity.example/company",
                "commercial-banking-api",sessionStatusVerifier,
                false,
                null
        );
        String header = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                        "{\"alg\":\"RS256\"}".getBytes(StandardCharsets.UTF_8)
                );

        String payload = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                        """
                        {
                            "iss": "https://identity.example/master",
                            "sub": "local-admin"
                        }
                        """.getBytes(StandardCharsets.UTF_8)
                );

        String token = header + "." + payload + ".c2lnbmF0dXJl";

        var authenticationManager =
                resolver.resolve(new MockHttpServletRequest());

        var authentication = new BearerTokenAuthenticationToken(token);

        assertThrows(
                InvalidBearerTokenException.class,
                () -> authenticationManager.authenticate(authentication)
        );
        verifyNoInteractions(sessionStatusVerifier);
    }
    @Test
    void acceptsRequiredAudienceAmongMultipleAudiences() {
        var validator = new JwtAudienceValidator("commercial-banking-api");

        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject("bank-test-user")
                .audience(List.of("account", "commercial-banking-api"))
                .build();

        assertFalse(validator.validate(jwt).hasErrors());
    }

    @Test
    void rejectsWrongAudience() {
        var validator = new JwtAudienceValidator("commercial-banking-api");

        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject("bank-test-user")
                .audience(List.of("another-api"))
                .build();

        assertTrue(validator.validate(jwt).hasErrors());
    }

    @Test
    void rejectsMissingAudience() {

        var validator = new JwtAudienceValidator("commercial-banking-api");

        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject("bank-test-user")
                .build();

        assertTrue(validator.validate(jwt).hasErrors());
    }
}