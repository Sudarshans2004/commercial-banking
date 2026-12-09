
package com.commercialbanking.account.web;

import com.commercialbanking.account.application.CompanyAccountLinkCreationService;
import com.commercialbanking.account.web.dto.CompanyAccountLinkCreateRequest;
import com.commercialbanking.account.web.dto.CompanyAccountLinkCreatedResponse;

import com.commercialbanking.common.idempotency.CommandDigests;
import com.commercialbanking.common.idempotency.CommandResult;

import com.commercialbanking.common.web.ApiResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;
import com.commercialbanking.common.web.ResourceVersionHeaders;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.*;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * A04: Bank Admin company account link creation.
 *
 * FR-005, FR-036, FR-038 and FR-041.
 *
 * The controller validates HTTP input and delegates all
 * authorization, transactions, auditing and retry safety
 * to the application service.
 */
@RestController
@RequestMapping("/api/v1/bank/companies/{companyId}/links")
public class CompanyAccountLinkCreationController {

    private final CompanyAccountLinkCreationService service;

    private final ObjectReader requestReader;

    public CompanyAccountLinkCreationController(
            CompanyAccountLinkCreationService service
    ) {

        this.service = service;

        /*
         * Strict JSON parsing prevents duplicate fields
         * and trailing JSON from changing command meaning.
         */
        this.requestReader = JsonMapper.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .build()
                .readerFor(JsonNode.class);
    }

    @PostMapping(
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<ApiResponse<CompanyAccountLinkCreatedResponse>>
    create(

            @PathVariable("companyId")
            UUID companyId,

            @RequestBody
            String body,

            @RequestAttribute(CorrelationIdFilter.ATTRIBUTE_NAME)
            String correlationId,

            HttpServletRequest request

    ) {

        String key = readIdempotencyKey(request);

        CompanyAccountLinkCreateRequest payload =
                parseRequest(body);

        CommandResult result = service.create(
                payload.toCommand(companyId),
                key,
                UUID.fromString(correlationId)
        );

        CompanyAccountLinkCreatedResponse response =
                CompanyAccountLinkCreatedResponse.from(result);

        /*
         * Return the original successful creation result.
         * A replay does not create another digital link.
         */
        return ResponseEntity
                .status(result.responseStatus())
                .eTag(ResourceVersionHeaders.formatETag(
                        response.version()
                ))
                .body(ApiResponse.of(response, correlationId));
    }

    /**
     * Require exactly one valid retry key.
     *
     * Reuse the shared key validation rules.
     */
    private String readIdempotencyKey(
            HttpServletRequest request
    ) {

        List<String> values = Collections.list(
                request.getHeaders("Idempotency-Key")
        );

        if (values.size() != 1) {
            throw new MalformedRequestException();
        }

        String key = values.getFirst();

        try {

            CommandDigests.keyDigest(key);

        } catch (IllegalArgumentException exception) {

            throw new MalformedRequestException();
        }

        return key;
    }

    /**
     * Accept only the two fields defined by A04.
     *
     * Reject client-supplied bank identity, link status,
     * version and other server-managed fields.
     */
    private CompanyAccountLinkCreateRequest parseRequest(
            String body
    ) {

        try {

            JsonNode node = requestReader.readValue(body);

            if (node == null || !node.isObject()) {
                throw new MalformedRequestException();
            }

            int knownFields =
                    (node.has("accountId") ? 1 : 0)
                    + (node.has("reason") ? 1 : 0);

            // Reject unknown or unauthorized request fields.
            if (node.size() != knownFields) {
                throw new MalformedRequestException();
            }

            UUID accountId = null;

            JsonNode accountNode = node.get("accountId");

            if (accountNode != null && !accountNode.isNull()) {

                if (!accountNode.isTextual()) {
                    throw new MalformedRequestException();
                }

                String value = accountNode.asText();

                accountId = UUID.fromString(value);

                if (!accountId.toString().equalsIgnoreCase(value)) {
                    throw new MalformedRequestException();
                }
            }

            String reason = null;

            JsonNode reasonNode = node.get("reason");

            if (reasonNode != null && !reasonNode.isNull()) {

                if (!reasonNode.isTextual()) {
                    throw new MalformedRequestException();
                }

                reason = reasonNode.asText();
            }

            /*
             * Missing fields and invalid business justification
             * are validated by CompanyAccountLinkCreateCommand.
             */
            return new CompanyAccountLinkCreateRequest(
                    accountId,
                    reason
            );

        } catch (JacksonException | IllegalArgumentException exception) {

            throw new MalformedRequestException();
        }
    }

    static final class MalformedRequestException
            extends RuntimeException {
    }
}
