package com.commercialbanking.common.web;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ApiResponseTest {

    private static final String CORRELATION_ID =
            "c05a6a63-8b4f-4ce4-a1d6-39b94a9b0101";

    private final JsonMapper jsonMapper =
            JsonMapper.builder().build();

    /**
     * Verifies the single-resource JSON contract and ensures
     * the original correlation ID is preserved.
     */
    @Test
    void createsSingleResourceResponse() throws Exception {

        String correlationId =
                CORRELATION_ID.toUpperCase(
                        java.util.Locale.ROOT
                );

        var response = ApiResponse.of(
                "Commercial Checking",
                correlationId
        );

        var json = jsonMapper.readTree(
                jsonMapper.writeValueAsString(response)
        );

        assertEquals(
                "Commercial Checking",
                json.get("data").asText()
        );

        assertEquals(
                correlationId,
                json.get("meta")
                        .get("correlationId")
                        .asText()
        );

        // Single-resource responses must not contain
        // pagination metadata.
        assertFalse(json.has("page"));

        assertEquals(2, json.size());
    }

    /**
     * Verifies the standard paginated JSON structure.
     */
    @Test
    void createsPaginatedResponse() throws Exception {

        var response = ApiResponse.paged(
                List.of("Checking", "Savings"),
                "next-page-cursor",
                25,
                CORRELATION_ID
        );

        var json = jsonMapper.readTree(
                jsonMapper.writeValueAsString(response)
        );

        assertTrue(json.get("data").isArray());

        assertEquals(
                2,
                json.get("data").size()
        );

        assertEquals(
                "next-page-cursor",
                json.get("page")
                        .get("nextCursor")
                        .asText()
        );

        assertEquals(
                25,
                json.get("page")
                        .get("pageSize")
                        .asInt()
        );

        assertEquals(
                CORRELATION_ID,
                json.get("meta")
                        .get("correlationId")
                        .asText()
        );

        assertEquals(3, json.size());
    }

    /**
     * An empty result is valid, and a null cursor indicates
     * that no additional page is available.
     */
    @Test
    void supportsEmptyFinalPage() throws Exception {

        var response = ApiResponse.paged(
                List.<String>of(),
                null,
                25,
                CORRELATION_ID
        );

        var json = jsonMapper.readTree(
                jsonMapper.writeValueAsString(response)
        );

        assertTrue(json.get("data").isArray());

        assertEquals(0, json.get("data").size());

        assertTrue(
                json.get("page")
                        .has("nextCursor")
        );

        assertTrue(
                json.get("page")
                        .get("nextCursor")
                        .isNull()
        );
    }

    /**
     * Prevents responses with missing or malformed
     * request-correlation metadata.
     */
    @Test
    void rejectsInvalidCorrelationIds() {

        for (String invalidId : Arrays.asList(
                null,
                "",
                " ",
                "invalid-uuid",
                "1-1-1-1-1"
        )) {

            assertThrows(
                    IllegalArgumentException.class,
                    () -> ApiResponse.of(
                            "Checking",
                            invalidId
                    )
            );
        }
    }

    @Test
    void rejectsNullSingleResourceData() {

        assertThrows(
                NullPointerException.class,
                () -> ApiResponse.of(
                        null,
                        CORRELATION_ID
                )
        );
    }

    /**
     * Verifies the pagination boundaries defined
     * in Architecture Section 2.3.
     */
    @Test
    void validatesPageSizeBoundaries() {

        for (int invalidSize : new int[]{
                -1, 0, 101
        }) {

            assertThrows(
                    IllegalArgumentException.class,
                    () -> ApiResponse.paged(
                            List.of("Checking"),
                            null,
                            invalidSize,
                            CORRELATION_ID
                    )
            );
        }

        for (int validSize : new int[]{
                1, 25, 100
        }) {

            assertDoesNotThrow(
                    () -> ApiResponse.paged(
                            List.of("Checking"),
                            null,
                            validSize,
                            CORRELATION_ID
                    )
            );
        }
    }

    /**
     * Detects incorrect pagination results produced by
     * an application service.
     */
    @Test
    void rejectsDataExceedingPageSize() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ApiResponse.paged(
                        List.of("Checking", "Savings"),
                        null,
                        1,
                        CORRELATION_ID
                )
        );
    }

    /**
     * Verifies that modifying the source list cannot
     * modify an existing API response.
     */
    @Test
    void createsImmutableListSnapshot() {

        List<String> products =
                new ArrayList<>();

        products.add("Checking");

        var response = ApiResponse.paged(
                products,
                null,
                25,
                CORRELATION_ID
        );

        products.add("Savings");

        assertEquals(
                List.of("Checking"),
                response.data()
        );

        assertThrows(
                UnsupportedOperationException.class,
                () -> response.data().add("MMDA")
        );
    }

    @Test
    void rejectsNullListAndNullElements() {

        assertThrows(
                NullPointerException.class,
                () -> ApiResponse.paged(
                        null,
                        null,
                        25,
                        CORRELATION_ID
                )
        );

        assertThrows(
                NullPointerException.class,
                () -> ApiResponse.paged(
                        Arrays.asList("Checking", null),
                        null,
                        25,
                        CORRELATION_ID
                )
        );
    }
}