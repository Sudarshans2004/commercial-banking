package com.commercialbanking.common.web;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the shared API error contract and ensures
 * new error capabilities do not break existing consumers.
 */
class ApiErrorContractTest {

    private static final String CORRELATION_ID =
            "c05a6a63-8b4f-4ce4-a1d6-39b94a9b0101";

    private final JsonMapper jsonMapper =
            JsonMapper.builder().build();

    /**
     * Verify every currently defined standard error code
     * against the architecture's HTTP status mapping.
     */
    @Test
    void mapsStandardErrorCodesToHttpStatuses() {

        Map<ApiErrorCode, Integer> expectedStatuses =
                Map.of(

                        ApiErrorCode.REQUEST_MALFORMED, 400,

                        ApiErrorCode.AUTHENTICATION_REQUIRED, 401,

                        ApiErrorCode.ACTION_FORBIDDEN, 403,

                        ApiErrorCode.RESOURCE_NOT_FOUND, 404,

                        ApiErrorCode.STATE_CONFLICT, 409,

                        ApiErrorCode.PRECONDITION_FAILED, 412,

                        ApiErrorCode.VALIDATION_FAILED, 422,

                        ApiErrorCode.PRECONDITION_REQUIRED, 428,

                        ApiErrorCode.DEPENDENCY_UNAVAILABLE, 503
                );

        expectedStatuses.forEach(
                (errorCode, expectedStatus) -> {

                    assertEquals(
                            expectedStatus.intValue(),
                            errorCode.getStatus().value()
                    );

                    assertFalse(
                            errorCode.getMessage().isBlank()
                    );
                }
        );
    }

    /**
     * Ensure Developer 2's existing security responses
     * retain their original JSON structure.
     */
    @Test
    void preservesExistingSecurityErrorContract()
            throws Exception {

        var response = ApiErrorResponse.of(

                ApiErrorCode.ACTION_FORBIDDEN,

                CORRELATION_ID
        );

        var json = jsonMapper.readTree(
                jsonMapper.writeValueAsString(response)
        );

        var error = json.get("error");

        assertEquals(
                "ACTION_FORBIDDEN",
                error.get("code").asText()
        );

        assertEquals(
                "You are not authorized to perform this action.",
                error.get("message").asText()
        );

        assertEquals(
                CORRELATION_ID,
                error.get("correlationId").asText()
        );

        assertFalse(error.has("fieldErrors"));

        assertEquals(3, error.size());

        assertEquals(1, json.size());
    }

    /**
     * Verifies that older direct constructor calls
     * remain source-compatible.
     */
    @Test
    void preservesExistingErrorDetailConstructor() {

        var detail = new ApiErrorResponse.ErrorDetail(

                "AUTHENTICATION_REQUIRED",

                "Authentication is required.",

                CORRELATION_ID
        );

        assertEquals(
                "AUTHENTICATION_REQUIRED",
                detail.code()
        );

        assertEquals(
                CORRELATION_ID,
                detail.correlationId()
        );

        assertTrue(detail.fieldErrors().isEmpty());
    }

    /**
     * Verify field-level errors appear inside the
     * existing error envelope.
     */
    @Test
    void serializesFieldValidationErrors()
            throws Exception {

        var response = ApiErrorResponse.of(

                ApiErrorCode.VALIDATION_FAILED,

                CORRELATION_ID,

                List.of(

                        new ApiErrorResponse.FieldError(
                                "displayName",
                                "VALIDATION_FAILED"
                        )
                )
        );

        var json = jsonMapper.readTree(
                jsonMapper.writeValueAsString(response)
        );

        var error = json.get("error");

        assertEquals(
                "VALIDATION_FAILED",
                error.get("code").asText()
        );

        assertEquals(
                CORRELATION_ID,
                error.get("correlationId").asText()
        );

        var fieldErrors = error.get("fieldErrors");

        assertTrue(fieldErrors.isArray());

        assertEquals(1, fieldErrors.size());

        var fieldError = fieldErrors.get(0);

        assertEquals(
                "displayName",
                fieldError.get("field").asText()
        );

        assertEquals(
                "VALIDATION_FAILED",
                fieldError.get("code").asText()
        );

        // Never return the rejected input value.
        assertEquals(2, fieldError.size());
    }

    /**
     * Ensure validation details cannot change after
     * constructing the response.
     */
    @Test
    void createsImmutableFieldErrorList() {

        List<ApiErrorResponse.FieldError> fieldErrors =
                new ArrayList<>();

        fieldErrors.add(

                new ApiErrorResponse.FieldError(
                        "displayName",
                        "VALIDATION_FAILED"
                )
        );

        var response = ApiErrorResponse.of(

                ApiErrorCode.VALIDATION_FAILED,

                CORRELATION_ID,

                fieldErrors
        );

        // Modify the caller's original collection.
        fieldErrors.clear();

        assertEquals(
                1,
                response.error().fieldErrors().size()
        );

        assertThrows(

                UnsupportedOperationException.class,

                () -> response.error().fieldErrors().clear()
        );
    }

    @Test
    void rejectsMissingCorrelationId() {

        assertThrows(

                IllegalArgumentException.class,

                () -> ApiErrorResponse.of(
                        ApiErrorCode.STATE_CONFLICT,
                        null
                )
        );

        assertThrows(

                IllegalArgumentException.class,

                () -> ApiErrorResponse.of(
                        ApiErrorCode.STATE_CONFLICT,
                        " "
                )
        );
    }

    @Test
    void rejectsMissingErrorCode() {

        assertThrows(

                NullPointerException.class,

                () -> ApiErrorResponse.of(
                        null,
                        CORRELATION_ID
                )
        );
    }

    @Test
    void rejectsInvalidFieldError() {

        assertThrows(

                IllegalArgumentException.class,

                () -> new ApiErrorResponse.FieldError(
                        "",
                        "VALIDATION_FAILED"
                )
        );

        assertThrows(

                IllegalArgumentException.class,

                () -> new ApiErrorResponse.FieldError(
                        "displayName",
                        null
                )
        );
    }
    /**
     * Existing security responses omit fieldErrors.
     * Verify that older JSON responses can still be
     * deserialized using the extended error contract.
     */
    @Test
    void deserializesLegacySecurityErrorWithoutFieldErrors()
            throws Exception {

        var original = ApiErrorResponse.of(
                ApiErrorCode.ACTION_FORBIDDEN,
                CORRELATION_ID
        );

        String json =
                jsonMapper.writeValueAsString(original);

        var restored = jsonMapper.readValue(
                json,
                ApiErrorResponse.class
        );

        assertEquals(original, restored);

        assertNotNull(restored.error().fieldErrors());

        assertTrue(restored.error().fieldErrors().isEmpty());
    }
    /**
     * Treat an explicitly null optional fieldErrors
     * property as an empty validation error list.
     */
    @Test
    void deserializesExplicitNullFieldErrors()
            throws Exception {

        String json = """
            {
              "error": {
                "code": "ACTION_FORBIDDEN",
                "message": "You are not authorized to perform this action.",
                "correlationId": "%s",
                "fieldErrors": null
              }
            }
            """.formatted(CORRELATION_ID);

        var response = jsonMapper.readValue(
                json,
                ApiErrorResponse.class
        );

        assertNotNull(response.error().fieldErrors());

        assertTrue(response.error().fieldErrors().isEmpty());
    }
    /**
     * Ensure field-level validation information survives
     * both JSON serialization and deserialization.
     */
    @Test
    void preservesFieldErrorsDuringJsonRoundTrip()
            throws Exception {

        var original = ApiErrorResponse.of(

                ApiErrorCode.VALIDATION_FAILED,

                CORRELATION_ID,

                List.of(
                        new ApiErrorResponse.FieldError(
                                "displayName",
                                "VALIDATION_FAILED"
                        )
                )
        );

        String json =
                jsonMapper.writeValueAsString(original);

        var restored = jsonMapper.readValue(
                json,
                ApiErrorResponse.class
        );

        assertEquals(original, restored);

        assertEquals(
                1,
                restored.error().fieldErrors().size()
        );

        assertEquals(
                "displayName",
                restored.error()
                        .fieldErrors()
                        .getFirst()
                        .field()
        );

        assertThrows(
                UnsupportedOperationException.class,
                () -> restored.error().fieldErrors().clear()
        );
    }
}