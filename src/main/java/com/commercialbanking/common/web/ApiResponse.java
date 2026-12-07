package com.commercialbanking.common.web;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Standard success response envelope for banking REST APIs.
 *
 * Keeps API responses consistent across Bank Administration
 * and Company Administration modules.
 *
 * Architecture reference: Section 2.4.
 *
 * @param <T> response DTO type
 */
public record ApiResponse<T>(
        T data,
        Meta meta
) {

    public ApiResponse {

        Objects.requireNonNull(
                data,
                "Response data is required"
        );

        Objects.requireNonNull(
                meta,
                "Response metadata is required"
        );
    }

    /**
     * Creates a success response for a single resource.
     *
     * The correlation ID must come from the existing
     * CorrelationIdFilter, not be generated again.
     */
    public static <T> ApiResponse<T> of(
            T data,
            String correlationId
    ) {

        return new ApiResponse<>(
                data,
                new Meta(correlationId)
        );
    }

    /**
     * Creates a paginated response using the cursor and
     * page size already determined by the application service.
     *
     * This method does not perform authorization,
     * database queries or pagination itself.
     */
    public static <T> Paged<T> paged(
            List<T> data,
            String nextCursor,
            int pageSize,
            String correlationId
    ) {

        return new Paged<>(
                data,
                new Page(nextCursor, pageSize),
                new Meta(correlationId)
        );
    }

    /**
     * Standard metadata included in successful responses.
     */
    public record Meta(String correlationId) {

        public Meta {

            if (correlationId == null
                    || correlationId.isBlank()) {

                throw new IllegalArgumentException(
                        "Correlation ID is required"
                );
            }

            // Require the UUID representation accepted by
            // the existing CorrelationIdFilter.
            UUID parsedId = UUID.fromString(correlationId);

            if (!parsedId.toString()
                    .equalsIgnoreCase(correlationId)) {

                throw new IllegalArgumentException(
                        "Invalid correlation ID"
                );
            }

            // Preserve the original correlation ID so that
            // the response body matches the HTTP header
            // and request logging context.
        }
    }

    /**
     * Pagination metadata returned alongside list responses.
     */
    public record Page(

            // Null indicates that no further page exists.
            // Keep this field in JSON even when its value is null.
            @JsonInclude(JsonInclude.Include.ALWAYS)
            String nextCursor,

            int pageSize
    ) {

        public Page {

            // Architecture Section 2.3 allows page sizes
            // between 1 and 100.
            if (pageSize < 1 || pageSize > 100) {

                throw new IllegalArgumentException(
                        "Page size must be between 1 and 100"
                );
            }
        }
    }

    /**
     * Standard response envelope for paginated resources.
     */
    public record Paged<T>(
            List<T> data,
            Page page,
            Meta meta
    ) {

        public Paged {

            Objects.requireNonNull(
                    data,
                    "Response data is required"
            );

            Objects.requireNonNull(
                    page,
                    "Pagination metadata is required"
            );

            Objects.requireNonNull(
                    meta,
                    "Response metadata is required"
            );

            // Prevent changes to the original list from
            // modifying an already constructed API response.
            data = List.copyOf(data);

            // Detect a service-layer pagination error
            // before returning an inconsistent response.
            if (data.size() > page.pageSize()) {

                throw new IllegalArgumentException(
                        "Response data exceeds the page size"
                );
            }
        }
    }
}