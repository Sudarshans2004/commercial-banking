package com.commercialbanking.account.web;

import com.commercialbanking.account.application.AccountTypeApplicationService;
import com.commercialbanking.account.application.AccountTypeCreationService;
import com.commercialbanking.account.application.AccountTypeMaintenanceService;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.web.dto.AccountTypeCreateRequest;
import com.commercialbanking.account.web.dto.AccountTypeListResponse;
import com.commercialbanking.account.web.dto.AccountTypeResponse;
import com.commercialbanking.account.web.dto.AccountTypeUpdateRequest;
import com.commercialbanking.common.web.ApiResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;
import com.commercialbanking.common.web.ResourceVersionHeaders;

import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * REST controller for the bank-controlled account product catalog.
 *
 * Implements API group A02 and FR-002.
 *
 * Authentication is enforced by Spring Security.
 * Bank scope, authorization, transactions and business rules
 * remain the responsibility of the application services.
 */
@RestController
@RequestMapping("/api/v1/bank/account-types")
public class AccountTypeController {

    private static final String IDEMPOTENCY_KEY =
            "Idempotency-Key";

    private final AccountTypeApplicationService applicationService;

    private final AccountTypeCreationService creationService;

    private final AccountTypeMaintenanceService maintenanceService;

    public AccountTypeController(
            AccountTypeApplicationService applicationService,
            AccountTypeCreationService creationService,
            AccountTypeMaintenanceService maintenanceService
    ) {

        this.applicationService = applicationService;
        this.creationService = creationService;
        this.maintenanceService = maintenanceService;
    }

    /**
     * Lists account products belonging to the authenticated
     * Bank Administrator's bank.
     *
     * The application service resolves the bank scope and
     * applies filtering before pagination.
     */
    @GetMapping
    public ResponseEntity<ApiResponse.Paged<AccountTypeResponse>>
    listAccountTypes(

            @RequestParam(
                    name = "status",
                    required = false
            )
            AccountTypeStatus status,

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

            @RequestAttribute(CorrelationIdFilter.ATTRIBUTE_NAME)
            String correlationId
    ) {

        // Pagination defaults, cursor validation and tenant
        // isolation are handled by the application service.
        AccountTypeListResponse result =
                applicationService.listAccountTypes(
                        status,
                        pageSize,
                        cursor
                );

        var response = ApiResponse.paged(
                result.data(),
                result.page().nextCursor(),
                result.page().pageSize(),
                correlationId
        );

        // Banking API responses must not be stored
        // in browser or intermediary caches.
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    /**
     * Creates an account product using an idempotent command.
     *
     * Repeated requests are processed according to the
     * existing command receipt and authorization policies.
     */
    @PostMapping
    public ResponseEntity<ApiResponse<AccountTypeResponse>>
    createAccountType(

            @Valid
            @RequestBody
            AccountTypeCreateRequest request,

            @RequestHeader
            HttpHeaders headers,

            @RequestAttribute(CorrelationIdFilter.ATTRIBUTE_NAME)
            String correlationId
    ) {

        // Reject ambiguous or missing idempotency headers.
        // Full key validation remains in the idempotency layer.
        String idempotencyKey =
                requireIdempotencyKey(
                        headers.get(IDEMPOTENCY_KEY)
                );

        // Use the same correlation ID for the response,
        // application logs and persisted audit event.
        AccountTypeResponse result =
                creationService.createAccountType(
                        request,
                        idempotencyKey,
                        UUID.fromString(correlationId)
                );

        return ResponseEntity
                .status(HttpStatus.CREATED)

                // Return the persisted resource version.
                .eTag(
                        ResourceVersionHeaders.formatETag(
                                result.version()
                        )
                )

                .cacheControl(CacheControl.noStore())
                .body(
                        ApiResponse.of(
                                result,
                                correlationId
                        )
                );
    }

    /**
     * Renames or retires an existing account product.
     *
     * Requires an exact resource version to prevent
     * concurrent administrators from overwriting changes.
     */
    @PatchMapping("/{type}")
    public ResponseEntity<ApiResponse<AccountTypeResponse>>
    maintainAccountType(

            @PathVariable("type")
            UUID productId,

            @Valid
            @RequestBody
            AccountTypeUpdateRequest request,

            @RequestHeader
            HttpHeaders headers,

            @RequestAttribute(CorrelationIdFilter.ATTRIBUTE_NAME)
            String correlationId
    ) {

        // Parse every If-Match header value so that missing,
        // malformed and multiple preconditions are rejected.
        long expectedVersion =
                ResourceVersionHeaders.parseIfMatch(
                        headers.get(HttpHeaders.IF_MATCH)
                );

        // The service validates bank ownership, current
        // authority, product state and optimistic version.
        AccountTypeResponse result =
                maintenanceService.maintainAccountType(
                        productId,
                        request,
                        expectedVersion,
                        UUID.fromString(correlationId)
                );

        // Return the version persisted after the mutation,
        // not the old version submitted by the client.
        return ResponseEntity.ok()
                .eTag(
                        ResourceVersionHeaders.formatETag(
                                result.version()
                        )
                )
                .cacheControl(CacheControl.noStore())
                .body(
                        ApiResponse.of(
                                result,
                                correlationId
                        )
                );
    }

    /**
     * Requires exactly one idempotency key containing
     * between 1 and 128 visible ASCII characters.
     *
     * This matches the existing command digest validation.
     * Preserve the exact key because changing it would
     * change the identity of a retried command.
     */
    private static String requireIdempotencyKey(
            List<String> values
    ) {

        if (values == null || values.size() != 1) {

            throw new InvalidIdempotencyKeyException();
        }

        String key = values.getFirst();

        // Reject missing, oversized or unsupported keys
        // before passing the request into the application service.
        if (key == null
                || key.isEmpty()
                || key.length() > 128
                || !key.chars().allMatch(
                character ->
                        character >= 33
                                && character <= 126
        )) {

            throw new InvalidIdempotencyKeyException();
        }

        return key;
    }
}