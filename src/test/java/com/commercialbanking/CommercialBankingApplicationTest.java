package com.commercialbanking;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

import static org.junit.jupiter.api.Assertions.assertTrue;

class CommercialBankingApplicationTest {

    @Test
    void startsApplicationContext() {
        try (ConfigurableApplicationContext context =
                     SpringApplication.run(
                             CommercialBankingApplication.class,
                             "--server.port=0",
                             "--spring.profiles.active=test",
                             "--app.identity.bank-staff.issuer-uri=https://keycloak/realms/bank-staff",
                             "--app.identity.company.issuer-uri=https://keycloak/realms/company",
                             "--app.identity.audience=commercial-banking-api"
                     )) {
            assertTrue(context.isActive());
            assertTrue(context.getBeansOfType(CommercialBankingApplication.class).size() == 1);
        }
    }
}