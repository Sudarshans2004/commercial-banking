
package com.commercialbanking.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration(proxyBeanMethods = false)
public class SessionHttpClientConfiguration {

    @Bean("introspectionRestClient")
    public RestClient introspectionRestClient(
            @Value("${app.identity.introspection.connect-timeout-ms:2000}")
            int connectTimeoutMs,

            @Value("${app.identity.introspection.read-timeout-ms:3000}")
            int readTimeoutMs) {

        if (connectTimeoutMs <= 0 || readTimeoutMs <= 0) {
            throw new IllegalArgumentException(
                    "Introspection HTTP timeouts must be positive"
            );
        }

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(
                        Duration.ofMillis(connectTimeoutMs)
                )
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();

        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(httpClient);

        requestFactory.setReadTimeout(
                Duration.ofMillis(readTimeoutMs)
        );

        return RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }
}
