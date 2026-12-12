package com.commercialbanking.bankingservice.web;

import com.commercialbanking.bankingservice.application.CompanyServiceCreationResult;
import com.commercialbanking.bankingservice.application.CompanyServiceCreationService;
import com.commercialbanking.bankingservice.application.CompanyServiceMaintenanceResult;
import com.commercialbanking.bankingservice.application.CompanyServiceMaintenanceService;
import com.commercialbanking.bankingservice.web.dto.CompanyServiceMutationRequest;

import com.commercialbanking.common.idempotency.CommandDigests;
import com.commercialbanking.common.web.ApiResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;
import com.commercialbanking.common.web.ResourceVersionHeaders;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.*;

import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.Collections;
import java.util.UUID;

/**
 * Bank-controlled company service mutation endpoints.
 *
 * FR-008, FR-027, FR-028, FR-036,
 * FR-037, FR-038 and FR-041.
 *
 * API contract: A05.
 *
 * Authentication and realm authorization belong
 * to FoundationSecurity.
 *
 * Current local administrator authority, tenant
 * ownership and transactional business validation
 * remain in the application services.
 */
@RestController
@RequestMapping("/api/v1/bank/companies/{companyId}/services")
public class CompanyServiceMutationController {

    private final CompanyServiceCreationService creationService;

    private final CompanyServiceMaintenanceService maintenanceService;

    private final ObjectMapper objectMapper;

    public CompanyServiceMutationController(
            CompanyServiceCreationService creationService,
            CompanyServiceMaintenanceService maintenanceService,
            ObjectMapper objectMapper
    ) {

        this.creationService = creationService;
        this.maintenanceService = maintenanceService;
        this.objectMapper = objectMapper;
    }

    /**
     * Initial provisioning of a bank-approved service
     * for an authorized company.
     *
     * Requires the production idempotency contract.
     * Identical authorized retries return the original
     * successful creation representation.
     */
    @PostMapping(
            consumes = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<ApiResponse<CompanyServiceCreationResult>>
    create(

            @PathVariable("companyId")
            UUID companyId,

            @RequestBody
            String body,

            @RequestAttribute(
                    name = CorrelationIdFilter.ATTRIBUTE_NAME
            )
            String correlationId,

            HttpServletRequest request

    ) {

        String idempotencyKey =
                requireIdempotencyKey(request);

        var command =
                CompanyServiceMutationRequest.creation(
                        objectMapper,
                        body
                );

        /*
         * All authorization, locking, receipt handling
         * and mandatory auditing are performed by
         * the existing application service.
         */
        CompanyServiceCreationResult result =
                creationService.create(
                        companyId,
                        command,
                        idempotencyKey,
                        UUID.fromString(correlationId)
                );

        URI location = URI.create(
                "/api/v1/bank/companies/"
                        + result.companyId()
                        + "/services/"
                        + result.id()
        );

        return ResponseEntity.created(location)
                .eTag(
                        ResourceVersionHeaders.formatETag(
                                result.version()
                        )
                )
                .cacheControl(CacheControl.noStore())
                .header(
                        CorrelationIdFilter.HEADER_NAME,
                        correlationId
                )
                .body(
                        ApiResponse.of(
                                result,
                                correlationId
                        )
                );
    }

    /**
     * Suspends or restores an existing company-service
     * association.
     *
     * The path identifies the provisioning association,
     * not the original bank service definition.
     *
     * A strong If-Match version is mandatory.
     */
    @PatchMapping(
            value = "/{provisioningId}",
            consumes = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<ApiResponse<CompanyServiceMaintenanceResult>>
    maintain(

            @PathVariable("companyId")
            UUID companyId,

            @PathVariable("provisioningId")
            UUID provisioningId,

            @RequestBody
            String body,

            @RequestAttribute(
                    name = CorrelationIdFilter.ATTRIBUTE_NAME
            )
            String correlationId,

            HttpServletRequest request

    ) {

        /*
         * Reuse the production precondition parser.
         *
         * Missing If-Match produces 428.
         * Malformed If-Match produces 400.
         */
        long expectedVersion =
                ResourceVersionHeaders.parseIfMatch(
                        Collections.list(
                                request.getHeaders(
                                        HttpHeaders.IF_MATCH
                                )
                        )
                );

        var command =
                CompanyServiceMutationRequest.maintenance(
                        objectMapper,
                        body
                );

        /*
         * The application service compares the expected
         * version with the current locked database row.
         *
         * Restoration never resets previously withdrawn
         * review generations.
         */
        CompanyServiceMaintenanceResult result =
                maintenanceService.maintain(
                        companyId,
                        provisioningId,
                        command,
                        expectedVersion,
                        UUID.fromString(correlationId)
                );

        return ResponseEntity.ok()
                .eTag(
                        ResourceVersionHeaders.formatETag(
                                result.version()
                        )
                )
                .cacheControl(CacheControl.noStore())
                .header(
                        CorrelationIdFilter.HEADER_NAME,
                        correlationId
                )
                .body(
                        ApiResponse.of(
                                result,
                                correlationId
                        )
                );
    }

    /**
     * Require exactly one valid client-supplied
     * idempotency key.
     *
     * Do not generate, normalize or replace the key.
     */
    private String requireIdempotencyKey(
            HttpServletRequest request
    ) {

        var values = Collections.list(
                request.getHeaders("Idempotency-Key")
        );

        if (values.size() != 1) {

            throw CompanyServiceMutationRequest
                    .InvalidRequest.malformed();
        }

        String key = values.getFirst();

        try {

            // Reuse the existing shared key validation policy.
            CommandDigests.keyDigest(key);

        } catch (IllegalArgumentException failure) {

            throw CompanyServiceMutationRequest
                    .InvalidRequest.malformed();
        }

        return key;
    }
}