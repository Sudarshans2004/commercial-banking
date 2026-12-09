package com.commercialbanking.account.web;

import com.commercialbanking.account.application.CompanyAccountLinkWithdrawalResult;
import com.commercialbanking.account.application.CompanyAccountLinkWithdrawalService;
import com.commercialbanking.account.web.dto.CompanyAccountLinkEndRequest;

import com.commercialbanking.common.web.ApiResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;
import com.commercialbanking.common.web.ResourceVersionHeaders;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpHeaders;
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
import java.util.UUID;

/**
 * A04: Permanent company account link withdrawal.
 *
 * FR-026, FR-036, FR-037 and FR-038.
 */
@RestController
@RequestMapping(
        "/api/v1/bank/companies/{companyId}/links/{linkId}"
)
public class CompanyAccountLinkWithdrawalController {

    private final CompanyAccountLinkWithdrawalService service;

    private final ObjectReader requestReader;

    public CompanyAccountLinkWithdrawalController(
            CompanyAccountLinkWithdrawalService service
    ) {

        this.service = service;

        // Reject duplicate fields and trailing JSON content.
        this.requestReader = JsonMapper.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .build()
                .readerFor(JsonNode.class);
    }

    @PatchMapping(
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<ApiResponse<CompanyAccountLinkWithdrawalResult>>
    end(
            @PathVariable("companyId") UUID companyId,

            @PathVariable("linkId") UUID linkId,

            @RequestBody String body,

            @RequestAttribute(CorrelationIdFilter.ATTRIBUTE_NAME)
            String correlationId,

            HttpServletRequest request
    ) {

        /*
         * Reuse the shared If-Match parser.
         *
         * Missing header: 428.
         * Malformed header: 400.
         * Stale version: 412, determined by the service.
         */
        long expectedVersion =
                ResourceVersionHeaders.parseIfMatch(
                        Collections.list(
                                request.getHeaders(HttpHeaders.IF_MATCH)
                        )
                );

        CompanyAccountLinkEndRequest payload =
                parseRequest(body);

        var command = payload.toCommand(
                companyId,
                linkId,
                expectedVersion
        );

        // Authorization and lifecycle mutation belong to the service.
        var result = service.end(
                command,
                UUID.fromString(correlationId)
        );

        // Return the actual version after successful withdrawal.
        return ResponseEntity.ok()
                .eTag(
                        ResourceVersionHeaders.formatETag(
                                result.version()
                        )
                )
                .body(ApiResponse.of(result, correlationId));
    }

    /**
     * Accept only status and reason.
     *
     * Reject attempts to supply bank IDs, account IDs,
     * timestamps or other server-managed attributes.
     */
    private CompanyAccountLinkEndRequest parseRequest(
            String body
    ) {

        try {

            JsonNode node = requestReader.readValue(body);

            if (node == null || !node.isObject()) {
                throw new MalformedRequestException();
            }

            int knownFields =
                    (node.has("status") ? 1 : 0)
                    + (node.has("reason") ? 1 : 0);

            if (node.size() != knownFields) {
                throw new MalformedRequestException();
            }

            return new CompanyAccountLinkEndRequest(
                    readText(node.get("status")),
                    readText(node.get("reason"))
            );

        } catch (JacksonException | IllegalArgumentException exception) {

            throw new MalformedRequestException();
        }
    }

    private String readText(JsonNode node) {

        if (node == null || node.isNull()) {
            return null;
        }

        if (!node.isTextual()) {
            throw new MalformedRequestException();
        }

        return node.asText();
    }

    static final class MalformedRequestException
            extends RuntimeException {
    }
}