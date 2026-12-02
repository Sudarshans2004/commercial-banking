package com.commercialbanking.security;

import org.springframework.web.client.RestClient;

import java.net.URI;
import java.util.Map;
import java.util.Objects;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Optional;

public final class KeycloakSessionTerminationProvider implements SessionTerminationProvider{

    private final RestClient restClient;

    private final Map<String, RealmClient> realmClients;

    public KeycloakSessionTerminationProvider(
            RestClient restClient,
            Map<String, RealmClient> realmClients
    ) {
        this.restClient = Objects.requireNonNull(restClient);

        this.realmClients = Map.copyOf(realmClients);

        if (this.realmClients.isEmpty()) {
            throw new IllegalArgumentException(
                    "Realm configuration is required"
            );
        }
    }
    Optional<String> requestServiceAccountToken(
            RealmClient realmClient
    ) {
        MultiValueMap<String, String> form =
                new LinkedMultiValueMap<>();

        form.add("grant_type", "client_credentials");

        try {
            ResponseEntity<Map<String, Object>> response =
                    restClient.post()
                            .uri(realmClient.tokenEndpoint())
                            .headers(headers -> headers.setBasicAuth(
                                    realmClient.clientId(),
                                    realmClient.clientSecret()
                            ))
                            .contentType(
                                    MediaType.APPLICATION_FORM_URLENCODED
                            )
                            .accept(MediaType.APPLICATION_JSON)
                            .body(form)
                            .retrieve()
                            .toEntity(
                                    new ParameterizedTypeReference<
                                            Map<String, Object>>() {}
                            );

            if (response.getStatusCode().value() != 200) {
                return Optional.empty();
            }

            Map<String, Object> body = response.getBody();

            if (body == null) {
                return Optional.empty();
            }

            if (!(body.get("access_token") instanceof String token)
                    || !token.matches("[A-Za-z0-9._~+/\\-]+=*")) {

                return Optional.empty();
            }

            if (!(body.get("token_type") instanceof String tokenType)
                    || !"Bearer".equalsIgnoreCase(tokenType)) {

                return Optional.empty();
            }

            return Optional.of(token);

        } catch (RestClientException exception) {
            return Optional.empty();
        }
    }

    public record RealmClient(
            URI tokenEndpoint,
            URI sessionsEndpoint,
            String clientId,
            String clientSecret
    ) {

        public RealmClient {

            validateEndpoint(tokenEndpoint);

            validateEndpoint(sessionsEndpoint);

            if (clientId == null || clientId.isBlank()) {
                throw new IllegalArgumentException(
                        "Client ID is required"
                );
            }

            if (clientSecret == null || clientSecret.isBlank()) {
                throw new IllegalArgumentException(
                        "Client secret is required"
                );
            }
        }

        @Override
        public String toString() {
            return "RealmClient[credentials=REDACTED]";
        }
    }

    private static void validateEndpoint(URI endpoint) {

        Objects.requireNonNull(endpoint, "Endpoint is required");

        String scheme = endpoint.getScheme();

        String host = endpoint.getHost();

        boolean localHttp =
                "http".equalsIgnoreCase(scheme)
                        && ("localhost".equalsIgnoreCase(host)
                        || "127.0.0.1".equals(host));

        boolean https = "https".equalsIgnoreCase(scheme);

        if ((!https && !localHttp)
                || host == null
                || endpoint.getUserInfo() != null
                || endpoint.getQuery() != null
                || endpoint.getFragment() != null) {

            throw new IllegalArgumentException(
                    "Invalid session management endpoint"
            );
        }
    }
    @Override
    public SessionTerminationStatus terminate(
            String issuer,
            String sessionId
    ) {

        if (issuer == null || issuer.isBlank()
                || !isValidSessionId(sessionId)) {

            return SessionTerminationStatus.UNAVAILABLE;
        }

        RealmClient realmClient = realmClients.get(issuer);

        if (realmClient == null) {
            return SessionTerminationStatus.UNAVAILABLE;
        }

        Optional<String> serviceAccountToken =
                requestServiceAccountToken(realmClient);

        if (serviceAccountToken.isEmpty()) {
            return SessionTerminationStatus.UNAVAILABLE;
        }

        URI sessionEndpoint = UriComponentsBuilder
                .fromUri(realmClient.sessionsEndpoint())
                .pathSegment(sessionId)
                .build(true)
                .toUri();

        try {

            ResponseEntity<Void> response =
                    restClient.delete()
                            .uri(sessionEndpoint)
                            .headers(headers ->
                                    headers.setBearerAuth(
                                            serviceAccountToken.get()
                                    )
                            )
                            .retrieve()
                            .toBodilessEntity();

            if (response.getStatusCode().value() == 204) {
                return SessionTerminationStatus.TERMINATED;
            }

            return SessionTerminationStatus.UNAVAILABLE;

        } catch (RestClientException exception) {

            return SessionTerminationStatus.UNAVAILABLE;
        }
    }
    private static boolean isValidSessionId(String sessionId) {

        return sessionId != null
                && sessionId.matches("[A-Za-z0-9._~-]{1,512}")
                && !".".equals(sessionId)
                && !"..".equals(sessionId);
    }
}