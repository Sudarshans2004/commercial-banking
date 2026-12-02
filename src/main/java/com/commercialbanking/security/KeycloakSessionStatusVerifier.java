package com.commercialbanking.security;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.URI;
import java.util.Map;
import java.util.Objects;

public class KeycloakSessionStatusVerifier
        implements SessionStatusVerifier {

    private final RestClient restClient;

    private final Map<String, RealmClient> realmClients;

    public KeycloakSessionStatusVerifier(
            RestClient restClient,
            Map<String, RealmClient> realmClients) {

        this.restClient = Objects.requireNonNull(restClient);
        this.realmClients = Map.copyOf(realmClients);
    }

    @Override
    public SessionStatus verify(
            String issuer,
            String accessToken) {

        // Step 1: Validate required inputs.
        if (issuer == null || issuer.isBlank()
                || accessToken == null
                || accessToken.isBlank()) {

            return SessionStatus.INACTIVE;
        }

        // Step 2: Resolve trusted realm configuration.
        RealmClient realmClient = realmClients.get(issuer);

        if (realmClient == null) {
            return SessionStatus.INACTIVE;
        }

        // Step 3: Prepare introspection request.
        MultiValueMap<String, String> form =
                new LinkedMultiValueMap<>();

        form.add("token", accessToken);
        form.add("token_type_hint", "access_token");

        try {

            // Step 4: Call Keycloak.
            var response = restClient.post()
                    .uri(realmClient.endpoint())
                    .headers(headers -> headers.setBasicAuth(
                            realmClient.clientId(),
                            realmClient.clientSecret()))
                    .contentType(
                            MediaType.APPLICATION_FORM_URLENCODED)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(form)
                    .retrieve()
                    .toEntity(
                            new ParameterizedTypeReference<
                                    Map<String, Object>>() {});

            // Step 5: Validate response.
            if (response.getStatusCode().value() != 200
                    || response.getBody() == null) {

                return SessionStatus.UNAVAILABLE;
            }

            Object active = response.getBody().get("active");

            // Step 6: Interpret active status.
            if (Boolean.TRUE.equals(active)) {
                return SessionStatus.ACTIVE;
            }

            if (Boolean.FALSE.equals(active)) {
                return SessionStatus.INACTIVE;
            }

            return SessionStatus.UNAVAILABLE;

        } catch (RestClientException exception) {

            // Never log tokens, secrets or raw response bodies.
            return SessionStatus.UNAVAILABLE;
        }
    }

    public record RealmClient(
            URI endpoint,
            String clientId,
            String clientSecret) {

        public RealmClient {

            Objects.requireNonNull(endpoint);

            boolean https =
                    "https".equalsIgnoreCase(endpoint.getScheme());

            boolean localHttp =
                    "http".equalsIgnoreCase(endpoint.getScheme())
                            && ("localhost".equalsIgnoreCase(
                            endpoint.getHost())
                            || "127.0.0.1".equals(
                            endpoint.getHost()));

            if ((!https && !localHttp)
                    || endpoint.getHost() == null
                    || endpoint.getUserInfo() != null
                    || endpoint.getQuery() != null
                    || endpoint.getFragment() != null) {

                throw new IllegalArgumentException(
                        "Invalid introspection endpoint");
            }

            if (clientId == null || clientId.isBlank()
                    || clientSecret == null
                    || clientSecret.isBlank()) {

                throw new IllegalArgumentException(
                        "Introspection credentials are required");
            }
        }

        @Override
        public String toString() {

            return "RealmClient[credentials=REDACTED]";
        }
    }
}