package com.commercialbanking.bankingservice.web;

import com.commercialbanking.bankingservice.application.ProductServiceCompatibilityCommand;
import com.commercialbanking.bankingservice.application.ProductServiceCompatibilityResult;
import com.commercialbanking.bankingservice.application.ProductServiceCompatibilityService;

import com.commercialbanking.bankingservice.domain.policy.ProductServiceMutationPolicy.Decision;

import com.commercialbanking.bankingservice.web.dto.ProductServiceCompatibilityRequest;
import com.commercialbanking.bankingservice.web.dto.ProductServiceCompatibilityResponse;

import com.commercialbanking.common.web.ApiResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;
import com.commercialbanking.common.web.ResourceVersionHeaders;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.Collections;
import java.util.UUID;

/**
 * REST controller for bank-owned product-service
 * compatibility management.
 *
 * API contract: A05.
 *
 * Requirements:
 * FR-009 - Compatibility configuration.
 * FR-028 - Restoration review.
 * FR-036 - Bank isolation.
 * FR-037 - Conditional mutation protection.
 * FR-038 - Audit integrity.
 *
 * Authentication and realm authorization are enforced
 * by FoundationSecurity once the route is enabled.
 *
 * The application service independently verifies
 * current Bank Admin authority and resource ownership.
 */
@RestController
@RequestMapping(
        "/api/v1/bank/account-types/{typeId}/services"
)
public class ProductServiceCompatibilityController {

    private final ProductServiceCompatibilityService
            compatibilityService;

    public ProductServiceCompatibilityController(

            ProductServiceCompatibilityService compatibilityService

    ) {

        this.compatibilityService = compatibilityService;
    }

    /**
     * Creates or maintains compatibility between
     * an account product and a bank service.
     *
     * The bank identity is never supplied by the client.
     *
     * Creation requires If-None-Match: *
     * Maintenance requires a strong numeric If-Match.
     */
    @PutMapping(

            path = "/{serviceId}",

            consumes = MediaType.APPLICATION_JSON_VALUE,

            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<
            ApiResponse<ProductServiceCompatibilityResponse>>
    changeCompatibility(

            @PathVariable("typeId")
            UUID accountTypeId,

            @PathVariable("serviceId")
            UUID serviceId,

            @RequestBody
            ProductServiceCompatibilityRequest request,

            @RequestAttribute(
                    name = CorrelationIdFilter.ATTRIBUTE_NAME
            )
            String correlationId,

            HttpServletRequest servletRequest

    ) {

        /*
         * 1. Read all conditional header values.
         *
         * Reading only getHeader() could silently
         * ignore duplicate header values.
         */
        var ifMatch = Collections.list(

                servletRequest.getHeaders(
                        HttpHeaders.IF_MATCH
                )
        );

        var ifNoneMatch = Collections.list(

                servletRequest.getHeaders(
                        HttpHeaders.IF_NONE_MATCH
                )
        );

        /*
         * 2. Validate the requested mutation mode.
         *
         * No database operations occur during
         * HTTP precondition parsing.
         */
        var precondition =
                ProductServicePreconditionHeaders.parse(

                        ifMatch,

                        ifNoneMatch
                );

        /*
         * 3. Convert external JSON into the validated
         * application-level command.
         *
         * Only request validation failures are
         * translated here.
         *
         * Do not catch arbitrary application-service
         * exceptions and misclassify internal failures
         * as invalid client input.
         */
        ProductServiceCompatibilityCommand command;

        try {

            command = request.toCommand();

        } catch (IllegalArgumentException exception) {

            throw BankServiceRequestException.validation(
                    exception
            );
        }

        /*
         * 4. Execute the actual business operation.
         *
         * The application service owns authorization,
         * transactional locking, persistence,
         * downstream invalidation and audit evidence.
         */
        ProductServiceCompatibilityResult result =
                compatibilityService.changeCompatibility(

                        accountTypeId,

                        serviceId,

                        command,

                        precondition,

                        UUID.fromString(correlationId)
                );

        /*
         * 5. Convert the internal application result
         * into the permitted public representation.
         */
        ProductServiceCompatibilityResponse response =
                ProductServiceCompatibilityResponse.from(
                        result
                );

        String etag =
                ResourceVersionHeaders.formatETag(
                        result.version()
                );

        /*
         * 6. Determine the response status from the
         * actual application decision.
         *
         * Creation returns 201.
         *
         * Changed and unchanged existing mappings
         * both return 200 under the proposed PUT contract.
         */
        ResponseEntity.BodyBuilder builder;

        if (result.decision() == Decision.CREATE) {

            URI location = URI.create(

                    "/api/v1/bank/account-types/"
                            + result.accountTypeId()
                            + "/services/"
                            + result.serviceId()
            );

            builder = ResponseEntity.created(location);

        } else {

            builder = ResponseEntity.status(
                    HttpStatus.OK
            );
        }

        /*
         * 7. Return the standard response envelope,
         * persisted resource version and correlation ID.
         *
         * Administrative responses must not be cached.
         */
        return builder

                .eTag(etag)

                .cacheControl(CacheControl.noStore())

                .header(

                        CorrelationIdFilter.HEADER_NAME,

                        correlationId
                )

                .body(

                        ApiResponse.of(

                                response,

                                correlationId
                        )
                );
    }
}