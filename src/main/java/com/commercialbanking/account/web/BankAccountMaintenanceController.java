package com.commercialbanking.account.web;

import com.commercialbanking.account.application.BankAccountMaintenanceResult;
import com.commercialbanking.account.application.BankAccountMaintenanceService;

import com.commercialbanking.account.web.dto.BankAccountMaintenanceRequest;
import com.commercialbanking.account.web.dto.BankAccountMaintenanceResponse;

import com.commercialbanking.common.web.ApiResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;
import com.commercialbanking.common.web.ResourceVersionHeaders;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.*;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;

import java.util.Collections;
import java.util.Set;
import java.util.UUID;

/**
 * REST controller for maintaining existing
 * source bank accounts.
 *
 * Responsibilities:
 * - Validate the HTTP request structure.
 * - Extract the required If-Match version.
 * - Convert request DTOs into application commands.
 * - Delegate maintenance to the application service.
 * - Return a safe response with the updated ETag.
 *
 * Authorization, lifecycle validation, transaction
 * management and auditing remain in the service layer.
 *
 * Related requirements:
 * FR-006, FR-025, FR-036, FR-037 and FR-038.
 *
 * Architecture: A04.
 */
@RestController
@RequestMapping("/api/v1/bank/accounts")
public class BankAccountMaintenanceController {

    /*
     * Explicit request field allowlist.
     *
     * Clients must not submit bank identity, ownership,
     * account version, epoch or administrator authority
     * through the JSON request body.
     */
    private static final Set<String> ALLOWED_FIELDS =
            Set.of(
                    "title",
                    "purpose",
                    "status",
                    "reason"
            );

    private final BankAccountMaintenanceService service;

    private final ObjectReader requestReader;

    public BankAccountMaintenanceController(

            BankAccountMaintenanceService service,

            JsonMapper jsonMapper

    ) {

        this.service = service;

        /*
         * Configure strict JSON parsing for this endpoint
         * without modifying the application's shared mapper.
         *
         * Reject duplicate properties and additional
         * JSON documents appended to the request body.
         */
        this.requestReader = jsonMapper.reader()

                .with(
                        DeserializationFeature
                                .FAIL_ON_READING_DUP_TREE_KEY
                )

                .with(
                        DeserializationFeature
                                .FAIL_ON_TRAILING_TOKENS
                );
    }

    /**
     * Maintains an existing source bank account.
     *
     * Metadata and lifecycle operations use the same
     * endpoint but must be submitted separately.
     *
     * Account identity comes from the URL.
     * Expected version comes from If-Match.
     * Bank Admin authority comes from authentication.
     */
    @PatchMapping(
            value = "/{accountId}",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<ApiResponse<BankAccountMaintenanceResponse>>
    maintainAccount(

            @PathVariable("accountId")
            UUID accountId,

            @RequestBody
            String body,

            @RequestAttribute(
                    CorrelationIdFilter.ATTRIBUTE_NAME
            )
            String correlationId,

            HttpServletRequest httpRequest

    ) {

        /*
         * Read every If-Match header value.
         *
         * This prevents multiple header values from
         * being silently accepted as one version.
         *
         * Reuse the shared parser rather than implementing
         * another version validation mechanism.
         */
        long expectedVersion =
                ResourceVersionHeaders.parseIfMatch(

                        Collections.list(
                                httpRequest.getHeaders(
                                        HttpHeaders.IF_MATCH
                                )
                        )
                );

        // Validate the JSON structure before constructing
        // the existing request DTO.
        BankAccountMaintenanceRequest request =
                parseRequest(body);

        UUID auditCorrelationId =
                UUID.fromString(correlationId);

        BankAccountMaintenanceResult result;

        /*
         * The controller only selects the requested use case.
         *
         * Actual account status, version and administrator
         * authority are validated by the application service.
         */
        if (request.isLifecycleChange()) {

            result = service.maintainLifecycle(

                    request.toLifecycle(
                            accountId,
                            expectedVersion
                    ),

                    auditCorrelationId
            );

        } else {

            result = service.maintainMetadata(

                    request.toMetadata(
                            accountId,
                            expectedVersion
                    ),

                    auditCorrelationId
            );
        }

        /*
         * Return an explicit response DTO rather than
         * exposing the managed Hibernate entity.
         */
        BankAccountMaintenanceResponse response =
                BankAccountMaintenanceResponse.from(
                        result
                );

        /*
         * Return the new persisted version as a strong ETag.
         *
         * The client must use this version for its next
         * maintenance operation.
         */
        return ResponseEntity.ok()

                .eTag(
                        ResourceVersionHeaders.formatETag(
                                response.version()
                        )
                )

                .body(
                        ApiResponse.of(
                                response,
                                correlationId
                        )
                );
    }

    /**
     * Parses the external JSON request using strict
     * endpoint-specific validation.
     *
     * Prevents unknown fields, duplicate properties
     * and implicit conversion of non-string values.
     */
    private BankAccountMaintenanceRequest parseRequest(
            String body
    ) {

        JsonNode root;

        try {

            root = requestReader.readTree(body);

        } catch (JacksonException exception) {

            // Do not return parser details or raw client
            // input through the public error response.
            throw new MalformedBodyException();
        }

        // The maintenance request must be a JSON object.
        if (root == null || !root.isObject()) {

            throw new MalformedBodyException();
        }

        int recognizedFields = 0;

        for (String field : ALLOWED_FIELDS) {

            if (root.has(field)) {

                recognizedFields++;
            }
        }

        /*
         * Reject any field outside the public API contract.
         *
         * This includes bankId, ownerCustomerRef,
         * expectedVersion, epoch and sourceAccountRef.
         */
        if (root.size() != recognizedFields) {

            throw new MalformedBodyException();
        }

        return new BankAccountMaintenanceRequest(

                readOptionalText(root, "title"),

                readOptionalText(root, "purpose"),

                readOptionalText(root, "status"),

                readOptionalText(root, "reason")
        );
    }

    /**
     * Reads an optional JSON string without type coercion.
     *
     * An omitted property is represented internally as null.
     * Explicit null, numbers, arrays, objects and boolean
     * values are rejected by the HTTP request contract.
     *
     * Business-required fields are validated by the DTO
     * and existing application commands.
     */
    private String readOptionalText(
            JsonNode root,
            String field
    ) {

        JsonNode value = root.get(field);

        if (value == null) {

            return null;
        }

        if (!value.isTextual()) {

            throw new MalformedBodyException();
        }

        return value.asText();
    }

    /**
     * Represents malformed maintenance JSON.
     *
     * Will be mapped to HTTP 400 using the existing
     * shared API error infrastructure in P5.7.6.
     */
    public static final class MalformedBodyException
            extends RuntimeException {

        public MalformedBodyException() {

            super("Invalid account maintenance request body");
        }
    }
}