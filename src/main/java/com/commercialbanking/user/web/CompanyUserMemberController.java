package com.commercialbanking.user.web;

import com.commercialbanking.user.application.CompanyUserMemberService;
import com.commercialbanking.user.application.CompanyUserSummary;
import com.commercialbanking.user.application.CreateCompanyUser;

import jakarta.servlet.http.HttpServletRequest;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.commercialbanking.user.application.MemberCommandException;

import java.util.Collections;

/**
 * REST controller responsible for company user creation
 * and individual member detail retrieval.
 *
 * Business rules, authorization, auditing and transaction
 * management are delegated to the application service.
 */
@RestController
@RequestMapping("/api/v1/company/users")
public class CompanyUserMemberController {

    private final CompanyUserMemberService service;

    // Constructor injection keeps the service dependency explicit
    // and allows it to be mocked during controller testing.
    public CompanyUserMemberController(
            CompanyUserMemberService service) {

        this.service = service;
    }

    /**
     * Creates a company member with INVITED status.
     *
     * The service handles authorization, validation,
     * idempotency, persistence and success auditing.
     */
    @PostMapping
    public ResponseEntity<MemberResponse> create(
            @RequestBody CreateCompanyUser request,
            HttpServletRequest servletRequest) {

        // Read the header values directly so repeated headers
        // cannot be silently interpreted as a single key.
        var keys = Collections.list(
                servletRequest.getHeaders("Idempotency-Key")
        );

        // Every creation command must have at most one
        // idempotency-key header value.
        if (keys.size() > 1) {

            throw new MemberCommandException(
                    400,
                    "REQUEST_MALFORMED",
                    "Only one Idempotency-Key is permitted."
            );
        }

        // Preserve the exact header value.
        // Missing keys remain null and are rejected by
        // the application service.
        String key = keys.isEmpty() ? null : keys.getFirst();

        // Preserve the shared correlation ID exactly as established
        // by the filter for consistent HTTP response metadata.
        String correlationId =
                CompanyUserListController.correlationId(servletRequest);

        // The application service and audit contract require
        // a strongly typed UUID rather than a String.
        UUID correlation = UUID.fromString(correlationId);

        // Delegate the entire creation operation.
        // The company ID is derived inside the service,
        // never accepted directly from the frontend.
        var member = service.create(
                request,
                key,
                correlation);

        // Return HTTP 201 with the URI of the created resource,
        // its version-based ETag and a safe response DTO.
        return ResponseEntity.created(
                        URI.create(
                                "/api/v1/company/users/"
                                        + member.id()))
                .eTag(etag(member))
                .body(new MemberResponse(
                        member,
                        new CompanyUserListController.Meta(
                                correlationId)));
    }

    /**
     * Retrieves an individual member within the
     * authenticated administrator's authorized company.
     */
    @GetMapping("/{id}")
    public ResponseEntity<MemberResponse> detail(
            @PathVariable UUID id,
            HttpServletRequest request) {

        // The service verifies authorization and performs
        // a tenant-scoped database lookup.
        var member = service.detail(id);

        // Return HTTP 200 with the current resource version
        // and standardized response metadata.
        return ResponseEntity.ok()
                .eTag(etag(member))
                .body(new MemberResponse(
                        member,
                        new CompanyUserListController.Meta(
                                CompanyUserListController
                                        .correlationId(request))));
    }

    /**
     * Generates an HTTP entity tag using the member ID
     * and its current optimistic-locking version.
     *
     * Including the member ID prevents two different
     * members with the same version from sharing an ETag.
     */
    private static String etag(CompanyUserSummary member) {

        return "\"" + member.id()
                + "-v" + member.version() + "\"";
    }

    /**
     * Standard success response envelope.
     *
     * Exposes the safe member projection instead of
     * returning the persistence entity directly.
     */
    public record MemberResponse(
            CompanyUserSummary data,
            CompanyUserListController.Meta meta) {
    }
}