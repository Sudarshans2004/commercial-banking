package com.commercialbanking.bankingservice.web.dto;

import com.commercialbanking.bankingservice.application.ProductServiceCompatibilityResult;

import com.commercialbanking.bankingservice.domain.policy.ProductServiceMutationPolicy.Decision;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies that the public compatibility response
 * exposes only the approved resource representation.
 */
class ProductServiceCompatibilityResponseTest {

    private final JsonMapper mapper =
            JsonMapper.builder().build();

    /**
     * Every application mutation decision must
     * produce the same public response structure.
     *
     * Internal decision metadata must not leak
     * into the serialized JSON response.
     */
    @ParameterizedTest
    @EnumSource(Decision.class)
    void shouldExposeOnlyPermittedResponseFields(
            Decision decision
    ) throws Exception {

        UUID compatibilityId = UUID.randomUUID();

        UUID productId = UUID.randomUUID();

        UUID serviceId = UUID.randomUUID();

        long version = decision == Decision.CREATE
                ? 1L
                : 2L;

        boolean supported = decision != Decision.UPDATE;

        var result =
                new ProductServiceCompatibilityResult(

                        compatibilityId,

                        productId,

                        serviceId,

                        supported,

                        version,

                        decision
                );

        var response =
                ProductServiceCompatibilityResponse.from(
                        result
                );

        assertEquals(
                compatibilityId,
                response.id()
        );

        assertEquals(
                productId,
                response.accountTypeId()
        );

        assertEquals(
                serviceId,
                response.serviceId()
        );

        assertEquals(
                supported,
                response.supported()
        );

        assertEquals(
                version,
                response.version()
        );

        /*
         * Verify the actual serialized response,
         * not just the Java record attributes.
         */
        JsonNode json = mapper.readTree(

                mapper.writeValueAsString(response)
        );

        assertEquals(5, json.size());

        assertEquals(

                compatibilityId.toString(),

                json.get("id").asText()
        );

        assertEquals(

                productId.toString(),

                json.get("accountTypeId").asText()
        );

        assertEquals(

                serviceId.toString(),

                json.get("serviceId").asText()
        );

        assertTrue(
                json.get("supported").isBoolean()
        );

        assertEquals(

                supported,

                json.get("supported").asBoolean()
        );

        assertEquals(

                version,

                json.get("version").asLong()
        );

        // Never expose internal application metadata.
        assertFalse(json.has("decision"));

        assertFalse(json.has("bankId"));

        assertFalse(json.has("actorRef"));

        assertFalse(json.has("reason"));

        assertFalse(json.has("affectedEligibility"));
    }
}