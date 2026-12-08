package com.commercialbanking.user.application;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ProfilePatchTest {

    private static final UUID USER_ID =
            UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    private static final long VERSION = 1L;

    @Test
    void shouldPreserveOmittedFields() {

        // Omitted fields must remain null in the command
        // so that existing database values are preserved.
        ProfilePatch result = ProfilePatch.parse(
                "{\"firstName\":\" Ada \"}"
        );

        assertEquals("Ada", result.firstName());
        assertNull(result.lastName());
        assertNull(result.phone());
    }

    @Test
    void shouldAcceptAllEditableFields() {

        ProfilePatch result = ProfilePatch.parse("""
                {
                    "firstName": " Ada ",
                    "lastName": " Lovelace ",
                    "phone": "+12025550123"
                }
                """);

        // Leading and trailing whitespace must be removed.
        assertEquals("Ada", result.firstName());
        assertEquals("Lovelace", result.lastName());
        assertEquals("+12025550123", result.phone());
    }

    @Test
    void shouldRejectInvalidFieldValues() {

        List<String> invalidBodies = List.of(
                "{}",
                "{\"phone\":null}",
                "{\"phone\":123}",
                "{\"phone\":\"123\"}",
                "{\"phone\":\"+0123456789\"}",
                "{\"firstName\":\" \"}",
                "{\"lastName\":\"\"}",
                "{\"firstName\":true}",
                "{\"firstName\":[]}",
                "{\"firstName\":{}}",
                "{\"firstName\":\"Ada\\nLovelace\"}",
                "{\"firstName\":\"" + "A".repeat(71) + "\"}",
                "{\"lastName\":\"" + "B".repeat(71) + "\"}"
        );

        // Syntactically valid requests containing invalid
        // business values must return HTTP status 422.
        for (String body : invalidBodies) {

            MemberCommandException exception = assertThrows(
                    MemberCommandException.class,
                    () -> ProfilePatch.parse(body),
                    body
            );

            assertEquals(422, exception.getStatus(), body);
        }
    }

    @Test
    void shouldRejectMalformedRequests() {

        List<String> malformedBodies = List.of(
                "",
                "[]",
                "null",
                "{",
                "{\"firstName\":",
                "{\"unknown\":true}",
                "{\"lastName\":\"A\",\"lastName\":\"B\"}",
                "{} {}"
        );

        // Malformed JSON, unknown fields and duplicate
        // properties must be rejected with status 400.
        for (String body : malformedBodies) {

            MemberCommandException exception = assertThrows(
                    MemberCommandException.class,
                    () -> ProfilePatch.parse(body),
                    body
            );

            assertEquals(400, exception.getStatus(), body);
        }
    }

    @Test
    void shouldRejectProtectedFields() {

        List<String> protectedFields = List.of(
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

        // Profile maintenance must never allow changes
        // to identity, lifecycle or authorization fields.
        for (String field : protectedFields) {

            String body = "{\"" + field + "\":\"value\"}";

            assertThrows(
                    AccessDeniedException.class,
                    () -> ProfilePatch.parse(body),
                    field
            );
        }
    }

    @Test
    void shouldRejectMixedProfileAndLifecycleChanges() {

        // A valid profile field must not allow a protected
        // lifecycle change to bypass field restrictions.
        String body = """
                {
                    "firstName": "Ada",
                    "status": "ACTIVE"
                }
                """;

        assertThrows(
                AccessDeniedException.class,
                () -> ProfilePatch.parse(body)
        );
    }

    @Test
    void shouldGenerateAndAcceptValidETag() {

        String tag = ProfilePatch.tag(USER_ID, VERSION);

        // The ETag must identify both the resource and version.
        assertEquals(
                "\"550e8400-e29b-41d4-a716-446655440000-v1\"",
                tag
        );

        assertDoesNotThrow(
                () -> ProfilePatch.check(
                        List.of(tag),
                        USER_ID,
                        VERSION
                )
        );
    }

    @Test
    void shouldRejectMissingIfMatchHeader() {

        // Updates without a concurrency precondition
        // must not be permitted.
        MemberCommandException exception = assertThrows(
                MemberCommandException.class,
                () -> ProfilePatch.check(
                        List.of(),
                        USER_ID,
                        VERSION
                )
        );

        assertEquals(428, exception.getStatus());
    }

    @Test
    void shouldRejectMalformedETags() {

        String tag = ProfilePatch.tag(USER_ID, VERSION);

        List<List<String>> invalidHeaders = List.of(
                List.of("*"),
                List.of("W/" + tag),
                List.of(tag, tag),
                List.of(tag + "," + tag),
                List.of("invalid-etag"),
                List.of(""),
                List.of(ProfilePatch.tag(USER_ID, 0L)),
                List.of(ProfilePatch.tag(USER_ID, -1L))
        );

        // Only one strong, resource-specific ETag is accepted.
        for (List<String> headers : invalidHeaders) {

            MemberCommandException exception = assertThrows(
                    MemberCommandException.class,
                    () -> ProfilePatch.check(
                            headers,
                            USER_ID,
                            VERSION
                    ),
                    headers.toString()
            );

            assertEquals(400, exception.getStatus());
        }
    }

    @Test
    void shouldRejectStaleAndForeignResourceETags() {

        String tag = ProfilePatch.tag(USER_ID, VERSION);

        // A previous version must not overwrite newer data.
        MemberCommandException staleException = assertThrows(
                MemberCommandException.class,
                () -> ProfilePatch.check(
                        List.of(tag),
                        USER_ID,
                        VERSION + 1
                )
        );

        assertEquals(412, staleException.getStatus());

        UUID anotherUserId = UUID.fromString(
                "550e8400-e29b-41d4-a716-446655440001"
        );

        // An ETag issued for one user must not authorize
        // an update to another user's profile.
        MemberCommandException foreignException = assertThrows(
                MemberCommandException.class,
                () -> ProfilePatch.check(
                        List.of(tag),
                        anotherUserId,
                        VERSION
                )
        );

        assertEquals(412, foreignException.getStatus());
    }
}
