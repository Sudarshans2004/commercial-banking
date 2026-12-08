package com.commercialbanking.user.web;

import com.commercialbanking.user.application.CompanyUserMemberService;
import com.commercialbanking.user.application.CompanyUserSummary;
import com.commercialbanking.user.application.MemberCommandException;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.commercialbanking.common.web.CorrelationIdFilter;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.hibernate.exception.ConstraintViolationException;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.hamcrest.Matchers.aMapWithSize;
import org.springframework.transaction.TransactionSystemException;
/**
 * Controller tests for company user creation and detail retrieval.
 *
 * Verifies HTTP status codes, response headers, JSON responses,
 * malformed requests and application exception handling.
 *
 * The application service is mocked to isolate the REST API layer.
 */
class CompanyUserMemberControllerTest {

    // Mock the application service to avoid executing
    // actual business logic and database operations.
    private final CompanyUserMemberService service =
            mock(CompanyUserMemberService.class);

    // Simulates HTTP requests without starting a web server.
    private MockMvc mvc;

    // Represents a company member's unique identifier.
    private final UUID id = UUID.randomUUID();

    /**
     * Initialize the controller and exception handler
     * before every test.
     */
    @BeforeEach
    void setup() {

        // Register the real controller with a mocked service.
        mvc = MockMvcBuilders.standaloneSetup(
                        new CompanyUserMemberController(service))

                // Register the existing exception handler so
                // application exceptions become HTTP responses.
                .setControllerAdvice(new CompanyUserListErrors())
                // Exercise the actual shared correlation filter.
                .addFilters(new CorrelationIdFilter())

                // Build the MockMvc testing environment.
                .build();
    }

    /**
     * Test 1:
     * Successful member creation must return HTTP 201,
     * Location, ETag and a safe response projection.
     */
    @Test
    void createReturns201LocationEtagAndSafeProjection()
            throws Exception {

        // Arrange: Simulate successful member creation.
        when(service.create(any(), eq("create-1"), any()))
                .thenReturn(
                        new CompanyUserSummary(
                                id,
                                "Emma",
                                "Wilson",
                                "emma",
                                "INVITED",
                                1L
                        )
                );
        // Uppercase characters verify that the controller
        // preserves the original correlation ID representation.
        String correlationId =
                "8C531CBE-A916-4E65-A716-F9CA5A68E816";

        // Act: Simulate an HTTP POST request.
        mvc.perform(post("/api/v1/company/users")

                        // Supply the required idempotency key.
                        .header("Idempotency-Key", "create-1")
                        // Supply the shared correlation ID for request tracing.
                        .header(
                                CorrelationIdFilter.HEADER_NAME,
                                correlationId
                        )

                        // Inform Spring that the body contains JSON.
                        .contentType(MediaType.APPLICATION_JSON)

                        // Provide valid member creation fields.
                        .content("""
                                {
                                    "firstName": "Emma",
                                    "lastName": "Wilson",
                                    "username": "emma",
                                    "email": "e@example.test"
                                }
                                """))

                // Assert: Verify HTTP 201 Created.
                .andExpect(status().isCreated())

                // Verify the URI of the created resource.
                .andExpect(header().string(
                        "Location",
                        "/api/v1/company/users/" + id))

                // Verify the initial version-based ETag.
                .andExpect(header().string(
                        "ETag",
                        "\"" + id + "-v1\""))

                // A newly created member must be INVITED.
                .andExpect(jsonPath("$.data.status")
                        .value("INVITED"))
                // Verify that the response contains exactly the six
// approved fields from CompanyUserSummary.
                .andExpect(jsonPath("$.data")
                        .value(aMapWithSize(6)))

// Verify every permitted response field.
                .andExpect(jsonPath("$.data.id")
                        .value(id.toString()))

                .andExpect(jsonPath("$.data.firstName")
                        .value("Emma"))

                .andExpect(jsonPath("$.data.lastName")
                        .value("Wilson"))

                .andExpect(jsonPath("$.data.username")
                        .value("emma"))

                .andExpect(jsonPath("$.data.version")
                        .value(1))

// Internal tenant and identity information must
// never be exposed through this projection.
                .andExpect(jsonPath("$.data.companyId")
                        .doesNotExist())

                .andExpect(jsonPath("$.data.subjectRef")
                        .doesNotExist())

                .andExpect(jsonPath("$.data.email")
                        .doesNotExist())

                .andExpect(jsonPath("$.data.phone")
                        .doesNotExist())

                .andExpect(jsonPath("$.data.mfaStatus")
                        .doesNotExist())

                .andExpect(jsonPath("$.data.epoch")
                        .doesNotExist())

                .andExpect(jsonPath("$.data.createdBy")
                        .doesNotExist())

                // Internal identity information must not be exposed.
                .andExpect(jsonPath("$.data.identityIssuer")
                        .doesNotExist())

                // Verify consistent traceability across the response header
                // and response body.
                .andExpect(header().string(
                        CorrelationIdFilter.HEADER_NAME,
                        correlationId))

                .andExpect(jsonPath("$.meta.correlationId")
                        .value(correlationId));
                // Verify that the same correlation UUID reaches the
                // application service for success audit tracking.
                verify(service).create(
                        any(),
                        eq("create-1"),
                        eq(UUID.fromString(correlationId))
                );
    }

    /**
     * Test 2:
     * Member detail retrieval must return HTTP 200 and ETag.
     * Missing members must return a safe HTTP 404 response.
     */
    @Test
    void detailReturnsEtagAndConcealsMissingMember()
            throws Exception {

        // Arrange: Simulate an existing company member.
        when(service.detail(id))
                .thenReturn(
                        new CompanyUserSummary(
                                id,
                                "Emma",
                                "Wilson",
                                "emma",
                                "INVITED",
                                1L
                        )
                );

        // Scenario A: Retrieve an existing member.
        mvc.perform(get("/api/v1/company/users/" + id))

                // Verify successful retrieval.
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data")
                        .value(aMapWithSize(6)))

                .andExpect(jsonPath("$.data.id")
                        .value(id.toString()))

                .andExpect(jsonPath("$.data.firstName")
                        .value("Emma"))

                .andExpect(jsonPath("$.data.lastName")
                        .value("Wilson"))

                .andExpect(jsonPath("$.data.username")
                        .value("emma"))

                .andExpect(jsonPath("$.data.status")
                        .value("INVITED"))

                .andExpect(jsonPath("$.data.version")
                        .value(1))

                // Verify the resource's current version.
                .andExpect(header().string(
                        "ETag",
                        "\"" + id + "-v1\""));

        // Scenario B: Simulate a missing or foreign-company member.
        doThrow(MemberCommandException.notFound())
                .when(service).detail(id);

        // The controller must not disclose whether a member
        // exists in another company's tenant.
        mvc.perform(get("/api/v1/company/users/" + id))

                .andExpect(status().isNotFound())

                .andExpect(jsonPath("$.error.code")
                        .value("RESOURCE_NOT_FOUND"));
    }

    /**
     * Test 3:
     * Reject attempts to inject security-sensitive or
     * lifecycle-controlled fields into the request body.
     */
    @Test
    void rejectsUnknownAuthorityAndLifecycleFields()
            throws Exception {

        // These fields are controlled by the backend.
        // Clients must not supply them during user creation.
        for (String field : new String[]{
                "companyId",
                "bankId",
                "status",
                "role",
                "identityIssuer",
                "version"
        }) {

            // Construct a valid request containing one
            // additional unsupported field.
            mvc.perform(post("/api/v1/company/users")

                            .header("Idempotency-Key", "key")

                            .contentType(MediaType.APPLICATION_JSON)

                            .content("""
                                    {
                                        "firstName": "Emma",
                                        "lastName": "Wilson",
                                        "username": "emma",
                                        "email": "e@example.test",
                                    """
                                    + "\"" + field + "\":\"injected\"}"))

                    // Unsupported fields must cause HTTP 400.
                    .andExpect(status().isBadRequest());
        }

        // Invalid JSON fields must be rejected before
        // reaching the application service.
        verifyNoInteractions(service);
    }

    /**
     * Test 4:
     * Malformed JSON and invalid UUID path variables
     * must return HTTP 400 instead of internal errors.
     */
    @Test
    void invalidJsonAndUuidAreSafe400()
            throws Exception {

        // Use a known correlation ID to verify that failed
// requests remain traceable through the shared filter.
        String correlationId =
                "8c531cbe-a916-4e65-a716-f9ca5a68e816";

        mvc.perform(post("/api/v1/company/users")

                        .header(
                                CorrelationIdFilter.HEADER_NAME,
                                correlationId
                        )

                        .contentType(MediaType.APPLICATION_JSON)

                        .content("{"))

                .andExpect(status().isBadRequest())

                .andExpect(header().string(
                        CorrelationIdFilter.HEADER_NAME,
                        correlationId))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(correlationId));

        // Scenario B: Spring cannot convert an invalid
        // path variable into a Java UUID.
        mvc.perform(get("/api/v1/company/users/invalid-id"))

                .andExpect(status().isBadRequest());
    }

    /**
     * Test 5:
     * Application validation, authentication, authorization
     * and dependency failures must map to correct HTTP statuses.
     */
    @Test
    void translatesServiceValidationAndAuthorityFailures()
            throws Exception {

        // Scenario A: Simulate business validation failure.
        doThrow(MemberCommandException.invalid())
                .when(service).create(any(), any(), any());

        // Valid JSON reaches the mocked service,
        // which reports invalid business fields.
        mvc.perform(post("/api/v1/company/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))

                // HTTP 422: Invalid member data.
                .andExpect(status().isUnprocessableEntity());

        // Scenario B: Simulate insufficient administrator authority.
        doThrow(new AccessDeniedException("denied"))
                .when(service).detail(id);

        mvc.perform(get("/api/v1/company/users/" + id))

                // HTTP 403: Action is forbidden.
                .andExpect(status().isForbidden());

        // Scenario C: Simulate missing authentication.
        doThrow(new AuthenticationCredentialsNotFoundException(
                "missing"))
                .when(service).detail(id);

        mvc.perform(get("/api/v1/company/users/" + id))

                .andExpect(status().isUnauthorized())

                // Missing authentication requires a bearer challenge.
                .andExpect(header().string(
                        "WWW-Authenticate",
                        "Bearer"
                ))

                // Security-related error responses must not be cached.
                .andExpect(header().string(
                        "Cache-Control",
                        "no-store"
                ))

                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"));

        // Scenario D: Simulate a required dependency failure.
        doThrow(MemberCommandException.unavailable())
                .when(service).detail(id);

        mvc.perform(get("/api/v1/company/users/" + id))

                // HTTP 503: Service is unavailable.
                .andExpect(status().isServiceUnavailable());
    }
    /**
     * Session activity may reject a request after initial
     * authentication but before the creation transaction commits.
     *
     * The resulting HTTP response must contain an
     * invalid-token challenge.
     */
    @Test
    void inactiveSessionDuringCreationReturnsBearerChallenge()
            throws Exception {

        // Simulate an inactive session detected by
        // the application service during member creation.
        when(service.create(any(), anyString(), any()))
                .thenThrow(new InvalidBearerTokenException(
                        "Banking session is inactive"
                ));

        String correlationId =
                "8c531cbe-a916-4e65-a716-f9ca5a68e816";

        mvc.perform(post("/api/v1/company/users")

                        .header(
                                "Idempotency-Key",
                                "expired-session-test"
                        )

                        .header(
                                "X-Correlation-ID",
                                correlationId
                        )

                        .contentType(MediaType.APPLICATION_JSON)

                        .content("""
                            {
                                "firstName": "Emma",
                                "lastName": "Smith",
                                "username": "emma.smith",
                                "email": "emma@example.test"
                            }
                            """))

                .andExpect(status().isUnauthorized())

                .andExpect(header().string(
                        "WWW-Authenticate",
                        "Bearer error=\"invalid_token\""
                ))

                .andExpect(header().string(
                        "Cache-Control",
                        "no-store"
                ))

                .andExpect(header().string(
                        "X-Correlation-ID",
                        correlationId
                ))

                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(correlationId))

                // Do not expose internal authentication details.
                .andExpect(jsonPath("$.error.message")
                        .value("Authentication is required."));
    }
    /**
     * An authentication dependency outage must return
     * HTTP 503 instead of incorrectly reporting an invalid token.
     */
    @Test
    void authenticationDependencyFailureReturnsSafe503()
            throws Exception {

        when(service.detail(id))
                .thenThrow(new AuthenticationServiceException(
                        "Internal identity provider failure"
                ));

        mvc.perform(get("/api/v1/company/users/" + id))

                .andExpect(status().isServiceUnavailable())

                // Do not tell the frontend that its token
                // is invalid when the dependency is unavailable.
                .andExpect(header().doesNotExist(
                        "WWW-Authenticate"
                ))

                .andExpect(header().string(
                        "Cache-Control",
                        "no-store"
                ))

                .andExpect(jsonPath("$.error.code")
                        .value("DEPENDENCY_UNAVAILABLE"))

                // Never expose the internal exception message.
                .andExpect(jsonPath("$.error.message")
                        .value(
                                "A required service is temporarily unavailable."
                        ));
    }
    /**
     * Preserve the shared security behavior for malformed
     * bearer authentication requests.
     */
    @Test
    void malformedAuthenticationRequestReturnsSafe400()
            throws Exception {

        when(service.detail(id))
                .thenThrow(new OAuth2AuthenticationException(
                        new OAuth2Error("invalid_request")
                ));

        mvc.perform(get("/api/v1/company/users/" + id))

                .andExpect(status().isBadRequest())

                .andExpect(header().string(
                        "WWW-Authenticate",
                        "Bearer error=\"invalid_request\""
                ))

                .andExpect(header().string(
                        "Cache-Control",
                        "no-store"
                ))

                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));
    }
    /**
     * Multiple idempotency-key header values are ambiguous
     * and must be rejected before business execution.
     */
    @Test
    void rejectsMultipleIdempotencyKeyHeaders()
            throws Exception {

        String correlationId =
                "8c531cbe-a916-4e65-a716-f9ca5a68e816";

        mvc.perform(post("/api/v1/company/users")

                        // Supply two values for the same header.
                        .header(
                                "Idempotency-Key",
                                "create-001",
                                "create-002"
                        )

                        .header(
                                "X-Correlation-ID",
                                correlationId
                        )

                        .contentType(MediaType.APPLICATION_JSON)

                        .content("""
                            {
                                "firstName": "Emma",
                                "lastName": "Wilson",
                                "username": "emma",
                                "email": "e@example.test"
                            }
                            """))

                .andExpect(status().isBadRequest())

                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(correlationId))

                .andExpect(header().string(
                        "Cache-Control",
                        "no-store"
                ));

        // Ambiguous requests must never reach
        // the application service.
        verifyNoInteractions(service);
    }
    @Test
    void duplicateUsernameReturnsSafeConflict()
            throws Exception {

        var failure = databaseViolation(
                "uq_company_user_username_ci",
                "23505"
        );

        assertDatabaseError(
                failure,
                409,
                "STATE_CONFLICT",
                "Username is already in use in this company."
        );
    }
    @Test
    void unknownIntegrityViolationReturnsSafe503()
            throws Exception {

        // Simulate a violation of the existing unique
        // identity-binding index instead of username uniqueness.
        var failure = databaseViolation(
                "uq_company_user_identity",
                "23505"
        );

        assertDatabaseError(
                failure,
                503,
                "DEPENDENCY_UNAVAILABLE",
                "Member administration is unavailable."
        );
    }
    @Test
    void nonUniqueViolationIsNotReportedAsDuplicateUsername()
            throws Exception {

        // Simulate inconsistent exception metadata.
        // A matching constraint name alone is insufficient
        // to classify the error as a username conflict.
        var failure = databaseViolation(
                "uq_company_user_username_ci",
                "23503"
        );

        assertDatabaseError(
                failure,
                503,
                "DEPENDENCY_UNAVAILABLE",
                "Member administration is unavailable."
        );
    }
    @Test
    void databaseConnectionFailureDoesNotExposeInternalDetails()
            throws Exception {

        // Simulate an unavailable PostgreSQL connection.
        var failure = new DataAccessResourceFailureException(
                "Internal database connection information"
        );

        assertDatabaseError(
                failure,
                503,
                "DEPENDENCY_UNAVAILABLE",
                "Member information is unavailable."
        );
    }
    /**
     * Receipt conflicts must use the existing business
     * conflict response contract.
     */
    @Test
    void receiptConflictReturnsSafe409() throws Exception {

        var failure = new MemberCommandException(
                409,
                "STATE_CONFLICT",
                "Idempotency key cannot be reused "
                        + "for this request. Use a new key."
        );

        assertDatabaseError(
                failure,
                409,
                "STATE_CONFLICT",
                "Idempotency key cannot be reused "
                        + "for this request. Use a new key."
        );
    }

    /**
     * Inconsistent command receipt state must return
     * the standard unavailable response.
     */
    @Test
    void unavailableReceiptReturnsSafe503() throws Exception {

        var failure = MemberCommandException.unavailable();

        // Simulate an internal cause that must never
        // appear in the public HTTP response.
        failure.initCause(
                new IllegalStateException(
                        "Command receipt timestamp is invalid"
                )
        );

        assertDatabaseError(
                failure,
                503,
                "DEPENDENCY_UNAVAILABLE",
                "Member administration is unavailable."
        );
    }

    /**
     * A transaction infrastructure failure must not
     * produce a successful member creation response.
     */
    @Test
    void transactionFailureReturnsSafe503() throws Exception {

        var failure = new TransactionSystemException(
                "Internal transaction completion failure"
        );

        assertDatabaseError(
                failure,
                503,
                "DEPENDENCY_UNAVAILABLE",
                "Member administration is unavailable."
        );
    }
    /**
     * Simulates a database integrity violation translated
     * through Hibernate and Spring's persistence infrastructure.
     */
    private DataIntegrityViolationException databaseViolation(
            String constraintName,
            String sqlState) {

        var violation = mock(
                ConstraintViolationException.class);

        when(violation.getConstraintName())
                .thenReturn(constraintName);

        when(violation.getSQLState())
                .thenReturn(sqlState);

        // Deliberately include simulated sensitive database
        // details to verify that they are never exposed.
        return new DataIntegrityViolationException(
                "Internal SQL failure: private-user@example.test",
                violation
        );
    }
    /**
     * Verifies that database failures produce only the
     * approved public error envelope.
     */
    private void assertDatabaseError(
            RuntimeException failure,
            int expectedStatus,
            String expectedCode,
            String expectedMessage) throws Exception {

        when(service.create(
                any(),
                eq("db-error-test"),
                any()
        )).thenThrow(failure);

        String correlationId =
                "8c531cbe-a916-4e65-a716-f9ca5a68e816";

        mvc.perform(post("/api/v1/company/users")

                        .header(
                                "Idempotency-Key",
                                "db-error-test"
                        )

                        .header(
                                "X-Correlation-ID",
                                correlationId
                        )

                        .contentType(MediaType.APPLICATION_JSON)

                        .content("""
                            {
                                "firstName": "Emma",
                                "lastName": "Wilson",
                                "username": "emma",
                                "email": "e@example.test"
                            }
                            """))

                .andExpect(status().is(expectedStatus))

                // The response must contain only the
                // three approved public error fields.
                .andExpect(jsonPath("$.error")
                        .value(aMapWithSize(3)))

                .andExpect(jsonPath("$.error.code")
                        .value(expectedCode))

                .andExpect(jsonPath("$.error.message")
                        .value(expectedMessage))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(correlationId))

                // Banking error responses must not be cached.
                .andExpect(header().string(
                        "Cache-Control",
                        "no-store"
                ))

                .andExpect(header().string(
                        "X-Correlation-ID",
                        correlationId
                ))

                // Internal database details are not part
                // of the public API error contract.
                .andExpect(jsonPath("$.error.sql")
                        .doesNotExist())

                .andExpect(jsonPath("$.error.constraint")
                        .doesNotExist())

                .andExpect(jsonPath("$.error.stackTrace")
                        .doesNotExist())

                .andExpect(jsonPath("$.error.cause")
                        .doesNotExist());
    }
}