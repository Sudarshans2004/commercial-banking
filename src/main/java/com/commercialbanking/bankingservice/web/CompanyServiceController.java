package com.commercialbanking.bankingservice.web;

import com.commercialbanking.bankingservice.application.CompanyServiceListingService;
import com.commercialbanking.bankingservice.application.CompanyServicePage;
import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;
import com.commercialbanking.bankingservice.web.dto.CompanyServiceResponse;

import com.commercialbanking.common.web.ApiResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Bank-controlled company service administration.
 *
 * FR-008: Company service provisioning.
 * FR-036: Bank and company isolation.
 * FR-040: Session security.
 *
 * API contract: A05.
 */
@RestController
@RequestMapping("/api/v1/bank/companies/{companyId}/services")
public class CompanyServiceController {

    private final CompanyServiceListingService listingService;

    public CompanyServiceController(
            CompanyServiceListingService listingService
    ) {

        this.listingService = listingService;
    }

    /**
     * Lists services provisioned for the requested company.
     *
     * FoundationSecurity enforces authentication and
     * bank-staff realm authorization.
     *
     * The application service independently verifies
     * active Bank Admin authority and company ownership.
     */
    @GetMapping
    public ResponseEntity<ApiResponse.Paged<CompanyServiceResponse>>
    listServices(

            @PathVariable("companyId")
            UUID companyId,

            @RequestParam(
                    name = "status",
                    required = false
            )
            CompanyServiceStatus status,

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

        /*
         * Do not accept a bank ID from the client.
         *
         * Trusted bank identity is resolved inside
         * the application service.
         */
        CompanyServicePage result =
                listingService.listServices(
                        companyId,
                        status,
                        pageSize,
                        cursor
                );

        // Reuse the project's shared pagination envelope.
        ApiResponse.Paged<CompanyServiceResponse> response =
                ApiResponse.paged(
                        result.data(),
                        result.nextCursor(),
                        result.pageSize(),
                        correlationId
                );

        /*
         * Administrative banking information must
         * not be stored in intermediary caches.
         */
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(
                        CorrelationIdFilter.HEADER_NAME,
                        correlationId
                )
                .body(response);
    }
}