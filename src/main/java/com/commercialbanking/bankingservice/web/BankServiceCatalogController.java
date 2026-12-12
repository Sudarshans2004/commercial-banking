package com.commercialbanking.bankingservice.web;

import com.commercialbanking.bankingservice.application.BankServiceCatalogPage;
import com.commercialbanking.bankingservice.application.BankServiceCatalogService;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;
import com.commercialbanking.bankingservice.web.dto.BankServiceResponse;
import com.commercialbanking.bankingservice.application.BankServiceCreateCommand;
import com.commercialbanking.bankingservice.application.BankServiceCreationService;
import com.commercialbanking.bankingservice.web.dto.BankServiceCreateRequest;
import com.commercialbanking.bankingservice.application.BankServiceMaintenanceCommand;
import com.commercialbanking.bankingservice.application.BankServiceMaintenanceService;
import com.commercialbanking.bankingservice.web.dto.BankServiceMaintenanceRequest;

import org.springframework.http.HttpHeaders;

import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import com.commercialbanking.common.idempotency.CommandDigests;
import com.commercialbanking.common.web.ResourceVersionHeaders;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.net.URI;
import java.util.Collections;
import java.util.UUID;
import com.commercialbanking.common.web.ApiResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Bank-owned non-payment service catalog endpoint.
 *
 * Requirements:
 * FR-007 - Service catalog.
 * FR-036 - Bank isolation.
 * FR-040 - Session security.
 *
 * API contract: A05.
 *
 * Authentication and realm authorization are enforced
 * by FoundationSecurity.
 *
 * Active local Bank Admin authority and bank ownership
 * are independently verified by the application service.
 */
@RestController
@RequestMapping("/api/v1/bank/services")
public class BankServiceCatalogController {

    private final BankServiceCatalogService catalogService;
    private final BankServiceMaintenanceService maintenanceService;
    private final BankServiceCreationService creationService;

    public BankServiceCatalogController(
            BankServiceCatalogService catalogService,
            BankServiceCreationService creationService,
            BankServiceMaintenanceService maintenanceService
    ) {

        this.catalogService = catalogService;

        this.creationService = creationService;

        this.maintenanceService = maintenanceService;
    }

    /**
     * Lists service definitions for the authenticated bank.
     *
     * Bank ID is deliberately absent from the request.
     * The application service resolves it from the
     * authenticated administrator.
     *
     * Retired definitions remain visible as administrative
     * history but are unavailable for new provisioning.
     */
    @GetMapping
    public ResponseEntity<ApiResponse.Paged<BankServiceResponse>>
    listServices(

            @RequestParam(
                    name = "status",
                    required = false
            )
            BankServiceStatus status,

            @RequestParam(
                    name = "pageSize",
                    required = false
            )
            Integer pageSize,

            @RequestParam(
                    name = "cursor",
                    required = false
            )
            String cursor,

            @RequestAttribute(
                    name = CorrelationIdFilter.ATTRIBUTE_NAME
            )
            String correlationId

    ) {

        // Delegate all authorization, pagination and
        // business validation to the application service.
        BankServiceCatalogPage result =
                catalogService.listServices(
                        status,
                        pageSize,
                        cursor
                );

        // Reuse the shared success response contract.
        ApiResponse.Paged<BankServiceResponse> response =
                ApiResponse.paged(
                        result.data(),
                        result.nextCursor(),
                        result.pageSize(),
                        correlationId
                );

        // Prevent administrative banking responses
        // from being stored by intermediary caches.
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(
                        CorrelationIdFilter.HEADER_NAME,
                        correlationId
                )
                .body(response);
    }
    /**
     * Creates a bank-owned non-payment service definition.
     *
     * Requirements:
     * FR-007 - Service catalog.
     * FR-036 - Bank isolation.
     * FR-038 - Transactional audit.
     * FR-041 - Retry safety.
     *
     * FoundationSecurity verifies the bank identity realm.
     * The application service independently verifies
     * current local administrator authority.
     */
    @PostMapping(
            consumes = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<ApiResponse<BankServiceResponse>>
    createService(

            @RequestBody BankServiceCreateRequest request,

            @RequestAttribute(
                    name = CorrelationIdFilter.ATTRIBUTE_NAME
            )
            String correlationId,

            HttpServletRequest servletRequest

    ) {

        // Require exactly one valid idempotency key.
        // Never normalize or generate the client's retry key.
        String idempotencyKey =
                requireIdempotencyKey(servletRequest);

        BankServiceCreateCommand command;

        try {

            // Reuse existing command validation.
            // Unsupported service/action combinations
            // must produce HTTP 422.
            command = request.toCommand();

        } catch (IllegalArgumentException exception) {

            throw BankServiceRequestException.validation(
                    exception
            );
        }

        // The correlation identifier originates from
        // the existing trusted servlet filter.
        UUID correlation = UUID.fromString(correlationId);

        // Delegate authorization, retry handling,
        // persistence and auditing to the application service.
        BankServiceResponse result =
                creationService.create(
                        command,
                        idempotencyKey,
                        correlation
                );

        // The service ID is generated by the backend.
        URI location = URI.create(
                "/api/v1/bank/services/" + result.id()
        );

        // Reuse the existing strong version-based ETag.
        String etag = ResourceVersionHeaders.formatETag(
                result.version()
        );

        return ResponseEntity.created(location)

                .eTag(etag)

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
     * Maintains an existing bank-owned service definition.
     *
     * Requirements:
     * FR-007 - Service catalog maintenance.
     * FR-036 - Bank isolation.
     * FR-037 - Concurrent update protection.
     * FR-038 - Transactional audit integrity.
     *
     * Authentication and resource authorization are
     * independently enforced by the security and
     * application layers.
     */
    @PatchMapping(
            value = "/{serviceId}",
            consumes = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<ApiResponse<BankServiceResponse>>
    maintainService(

            @PathVariable("serviceId")
            UUID serviceId,

            @RequestBody
            BankServiceMaintenanceRequest request,

            @RequestAttribute(
                    name = CorrelationIdFilter.ATTRIBUTE_NAME
            )
            String correlationId,

            HttpServletRequest servletRequest

    ) {

        // Require exactly one strong resource version.
        // Preserve all supplied header values so duplicate
        // If-Match headers cannot bypass validation.
        long expectedVersion =
                ResourceVersionHeaders.parseIfMatch(
                        Collections.list(
                                servletRequest.getHeaders(
                                        HttpHeaders.IF_MATCH
                                )
                        )
                );

        BankServiceMaintenanceCommand command;

        try {

            // Convert HTTP input into validated
            // application-level business intent.
            command = request.toCommand();

        } catch (IllegalArgumentException exception) {

            // Valid JSON containing unsupported business
            // values must produce HTTP 422.
            throw BankServiceRequestException.validation(
                    exception
            );
        }

        // Reuse the identifier already validated
        // or generated by the correlation filter.
        UUID correlation = UUID.fromString(correlationId);

        // Delegate current authorization, bank-scoped
        // locking, concurrency validation, mutation
        // and mandatory auditing.
        BankServiceResponse result =
                maintenanceService.maintain(
                        serviceId,
                        command,
                        expectedVersion,
                        correlation
                );

        // Format the actual resulting persisted version.
        // Never calculate the next version in the controller.
        String etag = ResourceVersionHeaders.formatETag(
                result.version()
        );

        return ResponseEntity.ok()

                .eTag(etag)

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
     * Extracts exactly one Idempotency-Key header.
     *
     * Reuses the shared key validation policy rather
     * than implementing another validation algorithm.
     */
    private String requireIdempotencyKey(
            HttpServletRequest request
    ) {

        var values = Collections.list(
                request.getHeaders("Idempotency-Key")
        );

        // Missing and repeated header values are rejected.
        if (values.size() != 1) {

            throw BankServiceRequestException.malformed();
        }

        String key = values.getFirst();

        try {

            // The shared utility validates length,
            // visible ASCII characters and whitespace.
            //
            // The actual command receipt digest will
            // still be generated by IdempotencyService.
            CommandDigests.keyDigest(key);

        } catch (IllegalArgumentException exception) {

            throw BankServiceRequestException.malformed();
        }

        return key;
    }
}