package com.commercialbanking.security;

import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.*;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import java.util.Map;
import java.util.Optional;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;


class KeycloakSessionTerminationProviderTest {

    private static final URI TOKEN_ENDPOINT =
            URI.create("http://localhost:8180/realms/company"
                    + "/protocol/openid-connect/token");

    private static final URI SESSIONS_ENDPOINT =
            URI.create("http://localhost:8180/admin"
                    + "/realms/company/sessions");

    @Test
    void shouldAcceptValidRealmConfiguration() {

        assertDoesNotThrow(() ->
                new KeycloakSessionTerminationProvider.RealmClient(
                        TOKEN_ENDPOINT,
                        SESSIONS_ENDPOINT,
                        "banking-session-management",
                        "test-secret"
                )
        );
    }

    @Test
    void shouldRejectBlankClientSecret() {

        assertThrows(IllegalArgumentException.class, () ->
                new KeycloakSessionTerminationProvider.RealmClient(
                        TOKEN_ENDPOINT,
                        SESSIONS_ENDPOINT,
                        "banking-session-management",
                        ""
                )
        );
    }

    @Test
    void shouldRejectBlankClientId() {

        assertThrows(IllegalArgumentException.class, () ->
                new KeycloakSessionTerminationProvider.RealmClient(
                        TOKEN_ENDPOINT,
                        SESSIONS_ENDPOINT,
                        "",
                        "test-secret"
                )
        );
    }

    @Test
    void shouldRejectRemoteHttpEndpoint() {

        assertThrows(IllegalArgumentException.class, () ->
                new KeycloakSessionTerminationProvider.RealmClient(
                        URI.create("http://identity.example.com/token"),
                        SESSIONS_ENDPOINT,
                        "banking-session-management",
                        "test-secret"
                )
        );
    }

    @Test
    void shouldNotExposeClientSecretInToString() {

        var client =
                new KeycloakSessionTerminationProvider.RealmClient(
                        TOKEN_ENDPOINT,
                        SESSIONS_ENDPOINT,
                        "banking-session-management",
                        "test-secret"
                );

        assertFalse(client.toString().contains("test-secret"));

        assertTrue(client.toString().contains("REDACTED"));
    }
    private KeycloakSessionTerminationProvider.RealmClient
    createRealmClient() {

        return new KeycloakSessionTerminationProvider.RealmClient(
                TOKEN_ENDPOINT,
                SESSIONS_ENDPOINT,
                "banking-session-management",
                "test-secret"
        );
    }
    @Test
    void shouldRequestServiceAccountToken() {

        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        var realmClient = createRealmClient();

        var provider = new KeycloakSessionTerminationProvider(
                builder.build(),
                Map.of("company-issuer", realmClient)
        );

        server.expect(requestTo(TOKEN_ENDPOINT.toString()))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(
                        HttpHeaders.AUTHORIZATION,
                        "Basic " + HttpHeaders.encodeBasicAuth(
                                "banking-session-management",
                                "test-secret",
                                null
                        )
                ))
                .andExpect(content().contentType(
                        MediaType.APPLICATION_FORM_URLENCODED
                ))
                .andExpect(content().string(
                        "grant_type=client_credentials"
                ))
                .andRespond(withSuccess(
                        """
                        {
                            "access_token": "test-access-token",
                            "token_type": "Bearer",
                            "expires_in": 300
                        }
                        """,
                        MediaType.APPLICATION_JSON
                ));

        Optional<String> result =
                provider.requestServiceAccountToken(realmClient);

        assertEquals(Optional.of("test-access-token"), result);

        server.verify();
    }
    @Test
    void shouldRejectResponseWithoutAccessToken() {

        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        var realmClient = createRealmClient();

        var provider = new KeycloakSessionTerminationProvider(
                builder.build(),
                Map.of("company-issuer", realmClient)
        );

        server.expect(requestTo(TOKEN_ENDPOINT.toString()))
                .andRespond(withSuccess(
                        """
                        {
                            "token_type": "Bearer"
                        }
                        """,
                        MediaType.APPLICATION_JSON
                ));

        assertTrue(
                provider.requestServiceAccountToken(realmClient)
                        .isEmpty()
        );

        server.verify();
    }
    @Test
    void shouldRejectInvalidTokenType() {

        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        var realmClient = createRealmClient();

        var provider = new KeycloakSessionTerminationProvider(
                builder.build(),
                Map.of("company-issuer", realmClient)
        );

        server.expect(requestTo(TOKEN_ENDPOINT.toString()))
                .andRespond(withSuccess(
                        """
                        {
                            "access_token": "test-access-token",
                            "token_type": "Unknown"
                        }
                        """,
                        MediaType.APPLICATION_JSON
                ));

        assertTrue(
                provider.requestServiceAccountToken(realmClient)
                        .isEmpty()
        );

        server.verify();
    }
    @Test
    void shouldReturnEmptyWhenCredentialsAreRejected() {

        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        var realmClient = createRealmClient();

        var provider = new KeycloakSessionTerminationProvider(
                builder.build(),
                Map.of("company-issuer", realmClient)
        );

        server.expect(requestTo(TOKEN_ENDPOINT.toString()))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertTrue(
                provider.requestServiceAccountToken(realmClient)
                        .isEmpty()
        );

        server.verify();
    }
    @Test
    void shouldReturnEmptyWhenKeycloakIsUnavailable() {

        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        var realmClient = createRealmClient();

        var provider = new KeycloakSessionTerminationProvider(
                builder.build(),
                Map.of("company-issuer", realmClient)
        );

        server.expect(requestTo(TOKEN_ENDPOINT.toString()))
                .andRespond(
                        withStatus(HttpStatus.SERVICE_UNAVAILABLE)
                );

        assertTrue(
                provider.requestServiceAccountToken(realmClient)
                        .isEmpty()
        );

        server.verify();
    }

    private void expectSuccessfulTokenRequest(
            MockRestServiceServer server,
            URI tokenEndpoint
    ) {
        server.expect(requestTo(tokenEndpoint.toString()))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        """
                        {
                            "access_token": "test-admin-token",
                            "token_type": "Bearer",
                            "expires_in": 300
                        }
                        """,
                        MediaType.APPLICATION_JSON
                ));
    }
    @Test
    void shouldTerminateCompanySession() {

        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        var provider = new KeycloakSessionTerminationProvider(
                builder.build(),
                Map.of("company-issuer", createRealmClient())
        );

        expectSuccessfulTokenRequest(server, TOKEN_ENDPOINT);

        server.expect(requestTo(
                        SESSIONS_ENDPOINT + "/test-session-123"
                ))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header(
                        HttpHeaders.AUTHORIZATION,
                        "Bearer test-admin-token"
                ))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        SessionTerminationStatus result =
                provider.terminate(
                        "company-issuer",
                        "test-session-123"
                );

        assertEquals(
                SessionTerminationStatus.TERMINATED,
                result
        );

        server.verify();
    }
    @Test
    void shouldUseBankStaffRealmConfiguration() {

        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        URI bankTokenEndpoint = URI.create(
                "http://localhost:8180/realms/bank-staff"
                        + "/protocol/openid-connect/token"
        );

        URI bankSessionsEndpoint = URI.create(
                "http://localhost:8180/admin"
                        + "/realms/bank-staff/sessions"
        );

        var bankRealmClient =
                new KeycloakSessionTerminationProvider.RealmClient(
                        bankTokenEndpoint,
                        bankSessionsEndpoint,
                        "banking-session-management",
                        "bank-test-secret"
                );

        var provider = new KeycloakSessionTerminationProvider(
                builder.build(),
                Map.of(
                        "bank-issuer", bankRealmClient,
                        "company-issuer", createRealmClient()
                )
        );

        server.expect(requestTo(bankTokenEndpoint.toString()))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(
                        HttpHeaders.AUTHORIZATION,
                        "Basic " + HttpHeaders.encodeBasicAuth(
                                "banking-session-management",
                                "bank-test-secret",
                                null
                        )
                ))
                .andRespond(withSuccess(
                        """
                        {
                            "access_token": "bank-admin-token",
                            "token_type": "Bearer"
                        }
                        """,
                        MediaType.APPLICATION_JSON
                ));

        server.expect(requestTo(
                        bankSessionsEndpoint + "/bank-session-123"
                ))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header(
                        HttpHeaders.AUTHORIZATION,
                        "Bearer bank-admin-token"
                ))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        assertEquals(
                SessionTerminationStatus.TERMINATED,
                provider.terminate(
                        "bank-issuer",
                        "bank-session-123"
                )
        );

        server.verify();
    }
    @Test
    void shouldRejectUnknownIssuerWithoutHttpRequest() {

        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        var provider = new KeycloakSessionTerminationProvider(
                builder.build(),
                Map.of("company-issuer", createRealmClient())
        );

        assertEquals(
                SessionTerminationStatus.UNAVAILABLE,
                provider.terminate(
                        "unknown-issuer",
                        "test-session-123"
                )
        );

        server.verify();
    }
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            " ",
            "../users",
            "session/123",
            "session?admin=true",
            "%2Fusers",
            ".",
            ".."
    })
    void shouldRejectInvalidSessionId(String sessionId) {

        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        var provider = new KeycloakSessionTerminationProvider(
                builder.build(),
                Map.of("company-issuer", createRealmClient())
        );

        assertEquals(
                SessionTerminationStatus.UNAVAILABLE,
                provider.terminate("company-issuer", sessionId)
        );

        server.verify();
    }
    @Test
    void shouldNotTerminateWhenTokenGenerationFails() {

        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        var provider = new KeycloakSessionTerminationProvider(
                builder.build(),
                Map.of("company-issuer", createRealmClient())
        );

        server.expect(requestTo(TOKEN_ENDPOINT.toString()))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertEquals(
                SessionTerminationStatus.UNAVAILABLE,
                provider.terminate(
                        "company-issuer",
                        "test-session-123"
                )
        );

        server.verify();
    }
    @ParameterizedTest
    @ValueSource(ints = {
            200,
            302,
            401,
            403,
            404,
            500,
            503
    })
    void shouldReturnUnavailableWhenTerminationNotConfirmed(
            int statusCode
    ) {

        RestClient.Builder builder = RestClient.builder();

        MockRestServiceServer server =
                MockRestServiceServer.bindTo(builder).build();

        var provider = new KeycloakSessionTerminationProvider(
                builder.build(),
                Map.of("company-issuer", createRealmClient())
        );

        expectSuccessfulTokenRequest(server, TOKEN_ENDPOINT);

        server.expect(requestTo(
                        SESSIONS_ENDPOINT + "/test-session-123"
                ))
                .andExpect(method(HttpMethod.DELETE))
                .andRespond(withStatus(
                        HttpStatus.valueOf(statusCode)
                ));

        assertEquals(
                SessionTerminationStatus.UNAVAILABLE,
                provider.terminate(
                        "company-issuer",
                        "test-session-123"
                )
        );

        server.verify();
    }


}