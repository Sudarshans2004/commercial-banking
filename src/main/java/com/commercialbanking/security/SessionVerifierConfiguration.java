
package com.commercialbanking.security;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
public class SessionVerifierConfiguration {

    @Bean
    public SessionStatusVerifier sessionStatusVerifier(
            @Qualifier("introspectionRestClient")
            RestClient restClient,
            Environment environment) {

        String bankStaffIssuer = environment.getRequiredProperty(
                "app.identity.bank-staff.issuer-uri"
        );

        String companyIssuer = environment.getRequiredProperty(
                "app.identity.company.issuer-uri"
        );

        Map<String, KeycloakSessionStatusVerifier.RealmClient>
                realmClients = Map.of(
                bankStaffIssuer,
                createRealmClient(
                        environment,
                        "app.identity.bank-staff"
                ),
                companyIssuer,
                createRealmClient(
                        environment,
                        "app.identity.company"
                )
        );

        return new KeycloakSessionStatusVerifier(
                restClient,
                realmClients
        );
    }

    private KeycloakSessionStatusVerifier.RealmClient createRealmClient(
            Environment environment,
            String prefix) {

        URI endpoint = URI.create(
                environment.getRequiredProperty(
                        prefix + ".introspection-uri"
                )
        );

        String clientId = environment.getRequiredProperty(
                prefix + ".introspection-client-id"
        );

        String clientSecret = environment.getRequiredProperty(
                prefix + ".introspection-client-secret"
        );

        return new KeycloakSessionStatusVerifier.RealmClient(
                endpoint,
                clientId,
                clientSecret
        );
    }
}
