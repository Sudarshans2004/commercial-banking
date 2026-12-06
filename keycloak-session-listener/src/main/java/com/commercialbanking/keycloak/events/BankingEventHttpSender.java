package com.commercialbanking.keycloak.events;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;

final class BankingEventHttpSender implements AutoCloseable {

    // Proposed internal endpoint.
    // Spring Boot will implement the matching receiver.
    static final String EVENT_PATH =
            "/internal/identity/session-events";

    private static final String HMAC_ALGORITHM =
            "HmacSHA256";

    private static final int MAX_PAYLOAD_BYTES =
            16_384;

    private final HttpClient httpClient;

    private final URI endpoint;

    private final SecretKeySpec signingKey;
    // Recovery information remains fixed throughout
// the lifetime of this sender.
    private final long recoveryGeneration;

    private final long recoveryCutoffEpochSecond;

    BankingEventHttpSender(
            URI endpoint,
            String base64Secret,
            boolean allowDevelopmentHttp,
            long recoveryGeneration,
            long recoveryCutoffEpochSecond
    )  {
        // Never assume a default recovery generation.
        if (recoveryGeneration <= 0
                || recoveryCutoffEpochSecond <= 0) {

            throw new IllegalArgumentException(
                    "Invalid session recovery configuration"
            );
        }

        this.recoveryGeneration = recoveryGeneration;

        this.recoveryCutoffEpochSecond =
                recoveryCutoffEpochSecond;

        this.endpoint = Objects.requireNonNull(
                endpoint,
                "endpoint"
        );

        validateEndpoint(
                endpoint,
                allowDevelopmentHttp
        );

        if (base64Secret == null
                || base64Secret.isBlank()) {

            throw new IllegalArgumentException(
                    "Event signing secret is required"
            );
        }

        byte[] secretBytes;

        try {

            secretBytes = Base64.getDecoder()
                    .decode(base64Secret);

        } catch (IllegalArgumentException exception) {

            // Never include the configured secret
            // in an exception message.
            throw new IllegalArgumentException(
                    "Invalid event signing secret encoding"
            );
        }

        // Require at least 256 bits of key material.
        if (secretBytes.length < 32) {

            throw new IllegalArgumentException(
                    "Event signing secret is too short"
            );
        }

        this.signingKey = new SecretKeySpec(
                secretBytes,
                HMAC_ALGORITHM
        );

        // Reuse the HTTP client instead of creating
        // a separate connection pool for every event.
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }
    long recoveryGeneration() {

        return recoveryGeneration;
    }

    long recoveryCutoffEpochSecond() {

        return recoveryCutoffEpochSecond;
    }

    DeliveryResult send(byte[] payload) {

        if (payload == null
                || payload.length == 0
                || payload.length > MAX_PAYLOAD_BYTES) {

            return DeliveryResult.REJECTED;
        }

        // Sign and transmit the same byte sequence.
        // Do not allow caller-side mutation during delivery.
        byte[] body = payload.clone();

        try {

            // Delivery time is separate from the original
            // authentication timestamp contained in the event.
            String timestamp = Long.toString(
                    Instant.now().getEpochSecond()
            );

            String signature = sign(timestamp, body);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(endpoint)
                    .timeout(Duration.ofSeconds(5))
                    .header(
                            "Content-Type",
                            "application/json"
                    )
                    .header(
                            "X-Banking-Event-Timestamp",
                            timestamp
                    )
                    .header(
                            "X-Banking-Event-Signature",
                            signature
                    )
                    .POST(
                            HttpRequest.BodyPublishers
                                    .ofByteArray(body)
                    )
                    .build();

            HttpResponse<Void> response =
                    httpClient.send(
                            request,
                            HttpResponse.BodyHandlers.discarding()
                    );

            int status = response.statusCode();

            // Transport success does not independently
            // prove successful session registration.
            if (status >= 200 && status < 300) {

                return DeliveryResult.ACCEPTED;
            }

            if (status >= 500
                    || status == 408
                    || status == 429) {

                return DeliveryResult.UNAVAILABLE;
            }

            return DeliveryResult.REJECTED;

        } catch (InterruptedException exception) {

            // Preserve the interruption signal.
            Thread.currentThread().interrupt();

            return DeliveryResult.UNAVAILABLE;

        } catch (IOException
                 | GeneralSecurityException
                 | RuntimeException exception) {

            // Do not expose event payloads, signatures,
            // secrets or raw exception messages.
            return DeliveryResult.UNAVAILABLE;
        }
    }

    private String sign(
            String timestamp,
            byte[] body
    ) throws GeneralSecurityException {

        // Mac instances are not shared between concurrent
        // requests because they hold mutable signing state.
        Mac mac = Mac.getInstance(HMAC_ALGORITHM);

        mac.init(signingKey);

        // Bind the signature to the protocol version,
        // HTTP method, destination path and delivery timestamp.
        String prefix =
                "v1\n"
                        + "POST\n"
                        + EVENT_PATH + "\n"
                        + timestamp + "\n";

        mac.update(
                prefix.getBytes(StandardCharsets.UTF_8)
        );

        // Sign the exact JSON bytes transmitted to Spring Boot.
        byte[] signature = mac.doFinal(body);

        return HexFormat.of().formatHex(signature);
    }

    private static void validateEndpoint(
            URI endpoint,
            boolean allowDevelopmentHttp
    ) {

        // Reject ambiguous URLs and unexpected destinations.
        if (endpoint.getHost() == null
                || endpoint.getUserInfo() != null
                || endpoint.getRawQuery() != null
                || endpoint.getRawFragment() != null
                || !EVENT_PATH.equals(endpoint.getRawPath())) {

            throw new IllegalArgumentException(
                    "Invalid banking event endpoint"
            );
        }

        // HTTPS is required by default.
        if ("https".equalsIgnoreCase(endpoint.getScheme())) {

            return;
        }

        String host = endpoint.getHost();

        boolean developmentHost =
                "host.docker.internal".equalsIgnoreCase(host)
                        || "localhost".equalsIgnoreCase(host)
                        || "127.0.0.1".equals(host);

        // Plain HTTP is permitted only when explicitly
        // enabled for a recognized local development host.
        if (allowDevelopmentHttp
                && developmentHost
                && "http".equalsIgnoreCase(endpoint.getScheme())) {

            return;
        }

        throw new IllegalArgumentException(
                "HTTPS required for banking event delivery"
        );
    }

    @Override
    public void close() {

        // The provider factory will own this sender
        // and close it during Keycloak shutdown.
        httpClient.close();
    }

    enum DeliveryResult {

        ACCEPTED,

        REJECTED,

        UNAVAILABLE
    }
}