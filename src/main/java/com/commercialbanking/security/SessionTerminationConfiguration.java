package com.commercialbanking.security;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
public class SessionTerminationConfiguration {

    @Bean
    public SessionTerminationProvider sessionTerminationProvider(
            @Qualifier("introspectionRestClient")
            RestClient restClient,
            Environment environment
    ) {

        String bankIssuer = environment.getRequiredProperty(
                "app.identity.bank-staff.issuer-uri"
        );

        String companyIssuer = environment.getRequiredProperty(
                "app.identity.company.issuer-uri"
        );

        Map<String, KeycloakSessionTerminationProvider.RealmClient>
                realmClients = Map.of(

                bankIssuer,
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

        return new KeycloakSessionTerminationProvider(
                restClient,
                realmClients
        );
    }

    private KeycloakSessionTerminationProvider.RealmClient
    createRealmClient(
            Environment environment,
            String prefix
    ) {

        URI tokenEndpoint = URI.create(
                environment.getRequiredProperty(
                        prefix + ".session-management-token-uri"
                )
        );

        URI sessionsEndpoint = URI.create(
                environment.getRequiredProperty(
                        prefix + ".session-management-sessions-uri"
                )
        );

        String clientId = environment.getRequiredProperty(
                prefix + ".session-management-client-id"
        );

        String clientSecret = environment.getRequiredProperty(
                prefix + ".session-management-client-secret"
        );

        return new KeycloakSessionTerminationProvider.RealmClient(
                tokenEndpoint,
                sessionsEndpoint,
                clientId,
                clientSecret
        );
    }
}