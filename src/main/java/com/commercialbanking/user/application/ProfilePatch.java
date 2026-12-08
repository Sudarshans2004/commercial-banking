package com.commercialbanking.user.application;

import org.springframework.security.access.AccessDeniedException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonToken;
import tools.jackson.core.json.JsonFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public record ProfilePatch(
        String firstName,
        String lastName,
        String phone
) {

    // Only these fields can be modified through profile maintenance.
    private static final Set<String> EDITABLE_FIELDS = Set.of(
            "firstName",
            "lastName",
            "phone"
    );

    // Security-sensitive fields must be changed through their
    // dedicated business operations, not through profile maintenance.
    private static final Set<String> PROTECTED_FIELDS = Set.of(
            "status",
            "companyId",
            "bankId",
            "username",
            "email",
            "role",
            "roles",
            "identityIssuer",
            "subjectRef",
            "epoch",
            "version",
            "mfaStatus",
            "id"
    );

    private static final String PHONE_PATTERN =
            "[+][1-9][0-9]{1,14}";

    // Only a strong, resource-specific ETag is accepted.
    private static final String ETAG_PATTERN =
            "\"[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}"
                    + "[0-9a-f]{12}-v[1-9][0-9]{0,18}\"";

    /**
     * Parses and validates the partial profile update request.
     *
     * Null in the resulting record represents an omitted field.
     * Explicit JSON null values are not permitted.
     */
    public static ProfilePatch parse(String body) {

        Map<String, String> values = new HashMap<>();

        try (var parser = new JsonFactory().createParser(body)) {

            // The request body must be a JSON object.
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                throw malformed();
            }

            while (parser.nextToken() != JsonToken.END_OBJECT) {

                if (parser.currentToken() != JsonToken.PROPERTY_NAME) {
                    throw malformed();
                }

                String key = parser.currentName();

                // Reject duplicate properties to prevent ambiguous updates.
                if (values.containsKey(key)) {
                    throw malformed();
                }

                // Prevent modifications outside the profile field allowlist.
                if (!EDITABLE_FIELDS.contains(key)) {

                    if (PROTECTED_FIELDS.contains(key)) {
                        throw new AccessDeniedException(
                                "Protected member field"
                        );
                    }

                    // Unrecognized request properties are rejected.
                    throw malformed();
                }

                // Reject explicit nulls, numbers, arrays and nested objects.
                if (parser.nextToken() != JsonToken.VALUE_STRING) {
                    throw MemberCommandException.invalid();
                }

                String value = parser.getString().strip();

                // Reject blank values and embedded control characters.
                if (value.isBlank()
                        || value.codePoints()
                        .anyMatch(Character::isISOControl)) {

                    throw MemberCommandException.invalid();
                }

                if ("phone".equals(key)) {

                    // Phone must follow the accepted international format.
                    if (!value.matches(PHONE_PATTERN)) {
                        throw MemberCommandException.invalid();
                    }

                } else {

                    // First and last names must respect the length limit.
                    if (value.length() > 70) {
                        throw MemberCommandException.invalid();
                    }
                }

                values.put(key, value);
            }

            // Reject additional JSON content after the request object.
            if (parser.nextToken() != null) {
                throw malformed();
            }

        } catch (JacksonException exception) {
            throw malformed();
        }

        // A PATCH request must contain at least one editable property.
        if (values.isEmpty()) {
            throw MemberCommandException.invalid();
        }

        // Omitted fields remain null and will be preserved by the service.
        return new ProfilePatch(
                values.get("firstName"),
                values.get("lastName"),
                values.get("phone")
        );
    }

    /**
     * Validates the supplied If-Match header against the current user version.
     */
    public static void check(
            List<String> tags,
            UUID id,
            long version
    ) {

        // Profile updates require an explicit concurrency precondition.
        if (tags.isEmpty()) {
            throw new MemberCommandException(
                    428,
                    "PRECONDITION_REQUIRED",
                    "If-Match is required."
            );
        }

        // Reject wildcard, weak, multiple and malformed ETags.
        if (tags.size() != 1
                || !tags.getFirst().matches(ETAG_PATTERN)) {

            throw malformed();
        }

        // Reject stale versions and ETags belonging to another user.
        if (!tags.getFirst().equals(tag(id, version))) {
            throw stale();
        }
    }

    /**
     * Generates a strong ETag bound to a particular user and version.
     */
    public static String tag(UUID id, long version) {
        return "\"" + id + "-v" + version + "\"";
    }

    static MemberCommandException malformed() {
        return new MemberCommandException(
                400,
                "REQUEST_MALFORMED",
                "Invalid profile request."
        );
    }

    public static MemberCommandException stale() {
        return new MemberCommandException(
                412,
                "PRECONDITION_FAILED",
                "Reload the member before editing."
        );
    }
}
