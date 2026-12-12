package com.commercialbanking.bankingservice.web.dto;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;

import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ValueDeserializer;

import java.util.HashSet;
import java.util.Set;

/**
 * Strict Jackson 3 deserializer for compatibility requests.
 *
 * Security requirements:
 *
 * 1. Accept only a JSON object.
 * 2. Reject duplicate properties before values are overwritten.
 * 3. Accept only supported and reason.
 * 4. Preserve original JSON value types.
 *
 * This configuration applies only to compatibility requests.
 * Other banking APIs retain their existing deserialization.
 */
public final class ProductServiceCompatibilityRequestDeserializer
        extends ValueDeserializer<ProductServiceCompatibilityRequest> {

    @Override
    public ProductServiceCompatibilityRequest deserialize(

            JsonParser parser,

            DeserializationContext context

    ) throws JacksonException {

        // The request body must be a JSON object.
        if (parser.currentToken() != JsonToken.START_OBJECT) {

            return malformed(
                    context,
                    "Compatibility request must be a JSON object"
            );
        }

        Set<String> seenProperties = new HashSet<>();

        JsonNode supported = null;

        JsonNode reason = null;

        /*
         * Process properties individually from the token stream.
         *
         * Do not deserialize the complete object into a JsonNode
         * first, because duplicate properties may already have
         * overwritten earlier values.
         */
        JsonToken token;

        while ((token = parser.nextToken())
                != JsonToken.END_OBJECT) {

            if (token != JsonToken.PROPERTY_NAME) {

                return malformed(
                        context,
                        "Invalid compatibility request property"
                );
            }

            String property = parser.currentName();

            /*
             * Reject every duplicate property, including cases
             * where the previous value was JSON null.
             */
            if (!seenProperties.add(property)) {

                return malformed(
                        context,
                        "Duplicate compatibility request property"
                );
            }

            // Explicit allowlist prevents protected-field injection.
            if (!"supported".equals(property)
                    && !"reason".equals(property)) {

                return malformed(
                        context,
                        "Unsupported compatibility request property"
                );
            }

            JsonToken valueToken = parser.nextToken();

            if (valueToken == null
                    || valueToken == JsonToken.END_OBJECT
                    || valueToken == JsonToken.PROPERTY_NAME) {

                return malformed(
                        context,
                        "Missing compatibility property value"
                );
            }

            /*
             * Read only the current property's value.
             *
             * Preserve its original JSON type so that the DTO
             * can distinguish semantic validation failures.
             */
            JsonNode value = context.readTree(parser);

            switch (property) {

                case "supported" -> supported = value;

                case "reason" -> reason = value;

                default -> {

                    return malformed(
                            context,
                            "Unsupported compatibility request property"
                    );
                }
            }
        }

        /*
         * Missing or semantically invalid values are handled
         * by toCommand() and retain the existing HTTP 422
         * validation contract.
         */
        return new ProductServiceCompatibilityRequest(

                supported,

                reason
        );
    }

    /**
     * Report malformed input using Jackson's standard
     * deserialization exception mechanism.
     *
     * Spring MVC converts this into a request-reading failure,
     * handled by ProductServiceCompatibilityErrors as HTTP 400.
     */
    private ProductServiceCompatibilityRequest malformed(

            DeserializationContext context,

            String message

    ) throws JacksonException {

        return context.reportInputMismatch(

                ProductServiceCompatibilityRequest.class,

                message
        );
    }
}