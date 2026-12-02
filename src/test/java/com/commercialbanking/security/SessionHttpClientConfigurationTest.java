
package com.commercialbanking.security;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SessionHttpClientConfigurationTest {

    private final SessionHttpClientConfiguration configuration =
            new SessionHttpClientConfiguration();

    @Test
    void shouldCreateRestClientWithValidTimeouts() {

        RestClient restClient =
                configuration.introspectionRestClient(2000, 3000);

        assertNotNull(restClient);
    }

    @Test
    void shouldRejectZeroConnectionTimeout() {

        assertThrows(
                IllegalArgumentException.class,
                () -> configuration.introspectionRestClient(0, 3000)
        );
    }

    @Test
    void shouldRejectNegativeConnectionTimeout() {

        assertThrows(
                IllegalArgumentException.class,
                () -> configuration.introspectionRestClient(-1, 3000)
        );
    }

    @Test
    void shouldRejectZeroReadTimeout() {

        assertThrows(
                IllegalArgumentException.class,
                () -> configuration.introspectionRestClient(2000, 0)
        );
    }

    @Test
    void shouldRejectNegativeReadTimeout() {

        assertThrows(
                IllegalArgumentException.class,
                () -> configuration.introspectionRestClient(2000, -1)
        );
    }

    @Test
    void shouldNotFollowRedirects() throws Exception {

        AtomicInteger redirectedRequests = new AtomicInteger();

        HttpServer server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0
        );

        server.createContext("/introspect", exchange -> {
            exchange.getResponseHeaders()
                    .set("Location", "/redirected");

            exchange.sendResponseHeaders(307, -1);
            exchange.close();
        });

        server.createContext("/redirected", exchange -> {
            redirectedRequests.incrementAndGet();

            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });

        server.start();

        try {
            RestClient client =
                    configuration.introspectionRestClient(2000, 3000);

            String url = "http://127.0.0.1:"
                    + server.getAddress().getPort()
                    + "/introspect";

            var response = client.post()
                    .uri(url)
                    .retrieve()
                    .toBodilessEntity();

            assertEquals(
                    HttpStatus.TEMPORARY_REDIRECT,
                    response.getStatusCode()
            );

            assertEquals(0, redirectedRequests.get());

        } finally {
            server.stop(0);
        }
    }

    @Test
    void shouldTimeoutWhenServerRespondsTooSlowly() throws Exception {

        HttpServer server = HttpServer.create(
                new InetSocketAddress("127.0.0.1", 0), 0
        );

        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(1000);
                exchange.sendResponseHeaders(200, -1);

            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();

            } finally {
                exchange.close();
            }
        });

        server.start();

        try {
            RestClient client =
                    configuration.introspectionRestClient(2000, 200);

            String url = "http://127.0.0.1:"
                    + server.getAddress().getPort()
                    + "/slow";

            assertThrows(
                    ResourceAccessException.class,
                    () -> client.post()
                            .uri(url)
                            .retrieve()
                            .toBodilessEntity()
            );

        } finally {
            server.stop(0);
        }
    }
}
