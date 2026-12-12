package com.commercialbanking.bankingservice.web.dto;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies external JSON request handling.
 *
 * Prevents accidental withdrawal caused by missing
 * fields, implicit type coercion or protected
 * client-controlled attributes.
 */
class ProductServiceCompatibilityRequestTest {

    private final JsonMapper mapper =
            JsonMapper.builder().build();

    /**
     * Both explicit supported decisions must
     * deserialize and convert successfully.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAcceptExplicitBooleanDecision(
            boolean supported
    ) throws Exception {

        String body = """
                {
                    "supported": %s,
                    "reason": "Approved compatibility decision"
                }
                """.formatted(supported);

        var request = mapper.readValue(

                body,

                ProductServiceCompatibilityRequest.class
        );

        var command = request.toCommand();

        assertEquals(
                supported,
                command.supported()
        );

        assertEquals(
                "Approved compatibility decision",
                command.reason()
        );
    }

    /**
     * Reject missing supported and non-boolean
     * JSON values.
     *
     * Particularly important: a missing field
     * must not silently become false.
     */
    @ParameterizedTest
    @ValueSource(strings = {

            """
            {"reason":"Approved compatibility decision"}
            """,

            """
            {"supported":null,
             "reason":"Approved compatibility decision"}
            """,

            """
            {"supported":"true",
             "reason":"Approved compatibility decision"}
            """,

            """
            {"supported":"false",
             "reason":"Approved compatibility decision"}
            """,

            """
            {"supported":0,
             "reason":"Approved compatibility decision"}
            """,

            """
            {"supported":1,
             "reason":"Approved compatibility decision"}
            """,

            """
            {"supported":[],
             "reason":"Approved compatibility decision"}
            """,

            """
            {"supported":{},
             "reason":"Approved compatibility decision"}
            """
    })
    void shouldRejectMissingOrInvalidSupported(
            String body
    ) throws Exception {

        var request = mapper.readValue(

                body,

                ProductServiceCompatibilityRequest.class
        );

        assertThrowsExactly(

                IllegalArgumentException.class,

                request::toCommand
        );
    }

    /**
     * Audit reasons must be explicit JSON strings
     * and satisfy the existing command validation.
     */
    @ParameterizedTest
    @ValueSource(strings = {

            """
            {"supported":true}
            """,

            """
            {"supported":true,"reason":null}
            """,

            """
            {"supported":true,"reason":123456}
            """,

            """
            {"supported":true,"reason":false}
            """,

            """
            {"supported":true,"reason":[]}
            """,

            """
            {"supported":true,"reason":{}}
            """,

            """
            {"supported":true,"reason":""}
            """,

            """
            {"supported":true,"reason":"abc"}
            """
    })
    void shouldRejectMissingOrInvalidReason(
            String body
    ) throws Exception {

        var request = mapper.readValue(

                body,

                ProductServiceCompatibilityRequest.class
        );

        assertThrowsExactly(

                IllegalArgumentException.class,

                request::toCommand
        );
    }

    /**
     * Audit reason length must comply with
     * the existing business and database limits.
     */
    @Test
    void shouldRejectOversizedReason() throws Exception {

        String body = """
                {
                    "supported": false,
                    "reason": "%s"
                }
                """.formatted("a".repeat(241));

        var request = mapper.readValue(

                body,

                ProductServiceCompatibilityRequest.class
        );

        assertThrowsExactly(

                IllegalArgumentException.class,

                request::toCommand
        );
    }

    /**
     * Protected attributes cannot be supplied
     * by the external client.
     *
     * JSON deserialization must reject the
     * complete request.
     */
    @ParameterizedTest
    @ValueSource(strings = {

            "id",

            "bankId",

            "accountTypeId",

            "serviceId",

            "version",

            "epoch",

            "actorRef"
    })
    void shouldRejectProtectedRequestFields(
            String field
    ) {

        String body = """
                {
                    "supported": true,
                    "reason": "Approved compatibility decision",
                    "%s": "untrusted-client-value"
                }
                """.formatted(field);

        assertThrows(

                JacksonException.class,

                () -> mapper.readValue(

                        body,

                        ProductServiceCompatibilityRequest.class
                )
        );
    }

    /**
     * The exact validated business justification
     * must be preserved for audit evidence.
     */
    @Test
    void shouldPreserveExactReason() throws Exception {

        String body = """
                {
                    "supported": false,
                    "reason": "  Approved withdrawal reason  "
                }
                """;

        var request = mapper.readValue(

                body,

                ProductServiceCompatibilityRequest.class
        );

        assertEquals(

                "  Approved withdrawal reason  ",

                request.toCommand().reason()
        );
    }
    /**
     * Duplicate properties must be rejected during JSON
     * deserialization, regardless of their order or value.
     */
    @ParameterizedTest
    @ValueSource(strings = {

            """
            {
                "supported": true,
                "supported": false,
                "reason": "Approved decision"
            }
            """,

            """
            {
                "supported": false,
                "supported": true,
                "reason": "Approved decision"
            }
            """,

            """
            {
                "supported": null,
                "supported": true,
                "reason": "Approved decision"
            }
            """,

            """
            {
                "supported": true,
                "reason": "First reason",
                "reason": "Second reason"
            }
            """,

            """
            {
                "supported": true,
                "supported": true,
                "reason": "Approved decision"
            }
            """
    })
    void shouldRejectDuplicateJsonProperties(String body) {

        assertThrows(

                JacksonException.class,

                () -> mapper.readValue(

                        body,

                        ProductServiceCompatibilityRequest.class
                )
        );
    }
}