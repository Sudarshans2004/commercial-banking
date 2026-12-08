package com.commercialbanking.user.web;

import com.commercialbanking.user.application.ProfilePatch;
import com.commercialbanking.user.application.ProfileService;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import com.commercialbanking.user.application.MemberCommandException;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;

/**
 * REST controller responsible for company user
 * contact profile maintenance.
 *
 * Authentication is enforced by the security filter chain.
 * Authorization, tenant isolation, validation, concurrency
 * and transaction management are handled by ProfileService.
 */
@RestController
public class ProfileController {

    private final ProfileService service;

    // Constructor injection keeps the controller
    // independent of service construction.
    public ProfileController(ProfileService service) {
        this.service = service;
    }

    /**
     * Updates the permitted contact fields of a company user.
     *
     * The request must contain a strong If-Match ETag
     * obtained from the member's latest detail response.
     *
     * A successful update returns the existing member
     * response structure and a fresh ETag.
     */
    @PatchMapping(
            value = "/api/v1/company/users/{id}",
            consumes = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<CompanyUserMemberController.MemberResponse> update(
            @PathVariable UUID id,
            @RequestBody byte[] body,
            HttpServletRequest request
    ) {

        // STEP 1: Retrieve the existing request correlation ID.
        //
        // Reuse the shared correlation mechanism instead
        // of generating a separate identifier in this controller.
        String correlation =
                CompanyUserListController.correlationId(request);


        // STEP 2: Retrieve all supplied If-Match header values.
        //
        // Do not read only the first header because multiple
        // If-Match values must be detected and rejected.
        List<String> tags = Collections.list(
                request.getHeaders(HttpHeaders.IF_MATCH)
        );


        // STEP 3: Decode the request body using strict UTF-8.
//
// Reject malformed byte sequences instead of silently
// replacing them with Unicode replacement characters.
        String json;

        try {

            json = StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(body))
                    .toString();

        } catch (CharacterCodingException exception) {

            // Return the existing malformed-request error contract.
            // Do not expose raw request data or decoding internals.
            throw new MemberCommandException(
                    400,
                    "REQUEST_MALFORMED",
                    "Invalid request body."
            );
        }


        // STEP 4: Delegate the operation to the application service.
        //
        // All business rules and database modifications
        // remain inside the transactional service layer.
        var result = service.update(
                id,
                tags,
                json,
                UUID.fromString(correlation)
        );


        // STEP 5: Generate a fresh ETag from the updated version.
        //
        // The client must use this ETag for subsequent
        // profile modifications.
        String updatedETag = ProfilePatch.tag(
                id,
                result.version()
        );


        // STEP 6: Return the existing D2.2 response structure.
        //
        // Reuse MemberResponse and Meta to maintain
        // API consistency across user administration endpoints.
        return ResponseEntity.ok()
                .eTag(updatedETag)
                .body(
                        new CompanyUserMemberController.MemberResponse(
                                result,
                                new CompanyUserListController.Meta(
                                        correlation
                                )
                        )
                );
    }
}