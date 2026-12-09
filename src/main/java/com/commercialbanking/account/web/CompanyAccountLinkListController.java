
package com.commercialbanking.account.web;

import com.commercialbanking.account.application.CompanyAccountLinkListService;
import com.commercialbanking.account.application.CompanyAccountLinkPage;
import com.commercialbanking.account.application.CompanyAccountLinkQuery;

import com.commercialbanking.account.web.dto.CompanyAccountLinkResponse;

import com.commercialbanking.common.web.ApiResponse;
import com.commercialbanking.common.web.CorrelationIdFilter;

import org.springframework.http.MediaType;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Bank Administration REST endpoint for listing
 * a registered company's digital account associations.
 *
 * Authentication and realm authorization are handled
 * by the shared security filter chain.
 *
 * Bank and company authorization remain the
 * responsibility of the application service.
 *
 * Related requirements:
 * FR-005, FR-006, FR-026, FR-036 and NFR-005.
 *
 * Architecture: A04 and Sections 2.3-2.4.
 */
@RestController
@RequestMapping("/api/v1/bank/companies/{companyId}/links")
public class CompanyAccountLinkListController {

    private final CompanyAccountLinkListService service;

    public CompanyAccountLinkListController(
            CompanyAccountLinkListService service
    ) {

        this.service = service;
    }

    /**
     * Lists current and historical account links
     * for a company within the authenticated bank.
     *
     * An omitted status filter includes both LINKED
     * and ENDED associations.
     *
     * The controller must never obtain bank scope
     * from request parameters or cursor contents.
     *
     * No entity mutation or direct database access
     * is performed at this HTTP boundary.
     */
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse.Paged<CompanyAccountLinkResponse> list(

            @PathVariable("companyId")
            UUID companyId,

            @RequestParam(
                    name = "status",
                    required = false
            )
            String status,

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

        /*
         * Convert external query parameters into
         * validated application input.
         *
         * Business validation and authorization must
         * not be duplicated inside the controller.
         */
        CompanyAccountLinkQuery query =
                CompanyAccountLinkQuery.from(

                        companyId,

                        status,

                        pageSize,

                        cursor
                );

        /*
         * The application service resolves the
         * authenticated Bank Admin's bank and verifies
         * company visibility before retrieving links.
         */
        CompanyAccountLinkPage page =
                service.list(query);

        /*
         * Return explicit response DTOs rather than
         * persistence entities or unrestricted projections.
         */
        List<CompanyAccountLinkResponse> response =
                page.items()
                        .stream()
                        .map(CompanyAccountLinkResponse::from)
                        .toList();

        /*
         * Reuse the shared response envelope.
         *
         * Preserve the correlation ID established by
         * the existing CorrelationIdFilter.
         */
        return ApiResponse.paged(

                response,

                page.nextCursor(),

                page.pageSize(),

                correlationId
        );
    }
}
