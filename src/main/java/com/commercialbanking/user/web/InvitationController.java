package com.commercialbanking.user.web;

import com.commercialbanking.user.application.InvitationService;
import com.commercialbanking.user.application.MemberCommandException;
import com.commercialbanking.user.domain.InvitationDeliveryState;
import com.commercialbanking.user.domain.InvitationStatus;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * REST controller responsible for company member invitation
 * issuance and intentional replacement.
 *
 * Authentication is enforced by FoundationSecurity.
 *
 * Administrator authority, tenant isolation, idempotency,
 * business validation and transaction management remain
 * inside InvitationService.
 */
@RestController
public class InvitationController {

    private static final String IDEMPOTENCY_HEADER =
            "Idempotency-Key";

    private static final String REPLACEMENT_HEADER =
            "Replace-Invitation-Id";

    private final InvitationService service;

    public InvitationController(InvitationService service) {

        this.service = service;
    }

    /**
     * Issues or intentionally replaces a company member invitation.
     *
     * This operation does not activate the member or grant
     * roles, permissions or account access.
     */
    @PostMapping("/api/v1/company/users/{id}/invitations")
    public ResponseEntity<InvitationResponse> issue(
            @PathVariable UUID id,
            HttpServletRequest request) {

        // STEP 1:
        // Reject request bodies and query parameters.
        //
        // The client must not supply recipient email,
        // company ownership, credentials or lifecycle fields.
        rejectUnexpectedInput(request);

        // STEP 2:
        // Retrieve exactly one idempotency key.
        //
        // Multiple values are rejected instead of silently
        // selecting the first supplied header.
        String key = singleHeader(
                request,
                IDEMPOTENCY_HEADER
        );

        // STEP 3:
        // Retrieve the expected previous invitation.
        //
        // A missing replacement header represents
        // an initial issuance request.
        String previous = singleHeader(
                request,
                REPLACEMENT_HEADER
        );

        UUID previousInvitationId =
                parsePreviousInvitation(previous);

        // STEP 4:
        // Pass all If-Match values to the application service.
        //
        // Fresh commands require a valid resource precondition.
        // Authorized idempotent replays follow the existing
        // receipt behavior without repeating the fresh write.
        List<String> tags = Collections.list(
                request.getHeaders(HttpHeaders.IF_MATCH)
        );

        // STEP 5:
        // Reuse the shared request correlation mechanism.
        String correlation =
                CompanyUserListController.correlationId(
                        request
                );

        // STEP 6:
        // Delegate all business processing to the service.
        var result = service.issue(
                id,
                previousInvitationId,
                key,
                tags,
                UUID.fromString(correlation)
        );

        // STEP 7:
        // Explicitly construct the safe API representation.
        //
        // Never serialize the JPA entity or expose
        // raw invitation credentials and digests.
        InvitationData data = new InvitationData(
                result.id(),
                result.status(),
                result.deliveryState(),
                result.expiresAt()
        );

        return ResponseEntity
                .status(HttpStatus.CREATED)

                // Banking invitation responses must not be
                // stored in browser or intermediary caches.
                .cacheControl(CacheControl.noStore())

                .body(
                        new InvitationResponse(
                                data,
                                new CompanyUserListController.Meta(
                                        correlation
                                )
                        )
                );
    }

    /**
     * Rejects unexpected request bodies and query parameters.
     *
     * Read at most one byte instead of buffering an
     * arbitrary request body in application memory.
     */
    private static void rejectUnexpectedInput(
            HttpServletRequest request) {

        if (request.getQueryString() != null
                || request.getContentLengthLong() > 0) {

            throw malformed();
        }

        try {

            // Also detect request bodies where the client
            // did not supply a Content-Length header.
            if (request.getInputStream().read() != -1) {

                throw malformed();
            }

        } catch (IOException exception) {

            // Never expose servlet or request parsing internals.
            throw malformed();
        }
    }

    /**
     * Retrieves one optional HTTP header value.
     *
     * Repeated or combined header values are prohibited.
     */
    private static String singleHeader(
            HttpServletRequest request,
            String name) {

        List<String> values = Collections.list(
                request.getHeaders(name)
        );

        if (values.isEmpty()) {

            return null;
        }

        if (values.size() != 1) {

            throw malformed();
        }

        String value = values.getFirst();

        if (value.isBlank()
                || value.indexOf(',') >= 0) {

            throw malformed();
        }

        return value;
    }

    /**
     * Parses the optional previous invitation reference.
     *
     * Only a canonical UUID representation is accepted.
     */
    private static UUID parsePreviousInvitation(
            String value) {

        if (value == null) {

            return null;
        }

        try {

            UUID invitationId =
                    UUID.fromString(value);

            if (!invitationId.toString().equals(value)) {

                throw malformed();
            }

            return invitationId;

        } catch (IllegalArgumentException exception) {

            throw malformed();
        }
    }

    private static MemberCommandException malformed() {

        return new MemberCommandException(
                400,
                "REQUEST_MALFORMED",
                "Invalid invitation command."
        );
    }

    /**
     * Safe invitation response DTO.
     *
     * Contains only explicitly approved response fields.
     */
    public record InvitationData(
            UUID id,
            InvitationStatus status,
            InvitationDeliveryState deliveryState,
            Instant expiresAt
    ) {
    }

    /**
     * Reuses the existing company administration
     * response envelope and correlation metadata.
     */
    public record InvitationResponse(
            InvitationData data,
            CompanyUserListController.Meta meta
    ) {
    }
}