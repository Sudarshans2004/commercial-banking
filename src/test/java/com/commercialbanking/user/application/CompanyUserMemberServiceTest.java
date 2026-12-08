package com.commercialbanking.user.application;

import com.commercialbanking.user.application.port.CompanyUserListAuthority;
import com.commercialbanking.user.application.port.CompanyUserCreationAuthority;
import com.commercialbanking.user.application.port.CompanyUserCreationAudit;
import com.commercialbanking.user.application.port.CompanyUserCreationReceipts;

import com.commercialbanking.user.persistence.CompanyUserRepository;
import com.commercialbanking.user.persistence.CompanyUserCreator;
import com.commercialbanking.user.persistence.CompanyUserEntity;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.commercialbanking.user.application.port.CompanyUserSessionActivity;

import java.time.Instant;
import java.util.function.Supplier;

import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import com.commercialbanking.common.idempotency.CommandDigests;


/**
 * Unit tests for company user creation and detail retrieval.
 *
 * Tests business logic, authorization order, validation,
 * tenant isolation and idempotent replay without connecting
 * to PostgreSQL or Keycloak.
 */
class CompanyUserMemberServiceTest {

    // Mock authorization dependencies.
    private final CompanyUserListAuthority read =
            mock(CompanyUserListAuthority.class);

    private final CompanyUserCreationAuthority auth =
            mock(CompanyUserCreationAuthority.class);

    // Mock shared auditing and idempotency dependencies.
    private final CompanyUserCreationAudit audit =
            mock(CompanyUserCreationAudit.class);

    private final CompanyUserCreationReceipts receipts =
            mock(CompanyUserCreationReceipts.class);

    // Mock database operations to avoid real persistence.
    private final CompanyUserRepository repository =
            mock(CompanyUserRepository.class);

    private final CompanyUserCreator creator =
            mock(CompanyUserCreator.class);
    // Mock session activity so business logic can be tested
    // without connecting to Redis or Keycloak.
    private final CompanyUserSessionActivity sessionActivity =
            mock(CompanyUserSessionActivity.class);

    // Use real Bean Validation to verify actual DTO constraints.
    private final ValidatorFactory validation =
            Validation.buildDefaultValidatorFactory();

    // Represents the administrator's authorized company.
    private final UUID company = UUID.randomUUID();

    // Keep this provider separately so tests can simulate
    // an unavailable audit implementation.
    private final ObjectProvider<CompanyUserCreationAudit>
            auditProvider = provider(audit);

    // Create the actual service with controlled dependencies.
    private final CompanyUserMemberService service =
            new CompanyUserMemberService(
                    provider(read),
                    provider(auth),
                    auditProvider,
                    provider(receipts),
                    provider(Clock.systemUTC()),
                    repository,
                    creator,
                    validation.getValidator(),
                    sessionActivity
            );

    // Valid request reused across test scenarios.
    private final CreateCompanyUser request =
            new CreateCompanyUser(
                    "Emma",
                    "Wilson",
                    "emma",
                    "e@example.test",
                    null
            );

    /**
     * Creates a mock ObjectProvider that returns the
     * supplied dependency when requested by the service.
     */
    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T object) {

        ObjectProvider<T> provider =
                mock(ObjectProvider.class);

        // Simulate normal dependency resolution.
        when(provider.getIfAvailable())
                .thenReturn(object);

        // Supports dependencies that accept a fallback
        // supplier, such as the service's Clock.
        when(provider.getIfAvailable(any()))
                .thenReturn(object);

        return provider;
    }

    /**
     * Configure successful authorization before each test.
     * Individual tests can override this behavior.
     */
    @BeforeEach
    void scope() {

        // Simulate an authorized company administrator
        // with trusted bank, company and actor information.
        when(auth.requireCreationScope())
                .thenReturn(
                        new CompanyUserCreationAuthority.CreationScope(
                                UUID.randomUUID(),
                                company,
                                "trusted-actor"
                        )
                );

        // Simulate authorized read access to the same company.
        when(read.requireActivePrimaryCompanyId())
                .thenReturn(company);
    }

    /**
     * Release validation resources after every test.
     */
    @AfterEach
    void close() {
        validation.close();
    }

    /**
     * Test 1:
     * User creation must fail when the required
     * audit implementation is unavailable.
     */
    @Test
    void missingAuditCannotWriteMember() {

        // Arrange: Simulate a missing audit adapter.
        when(auditProvider.getIfAvailable())
                .thenReturn(null);

        // Act and Assert: Creation must fail with HTTP 503.
        assertEquals(
                503,
                assertThrows(
                        MemberCommandException.class,
                        () -> service.create(
                                request,
                                "key",
                                UUID.randomUUID()
                        )
                ).getStatus()
        );

        // Ensure no database or receipt operations occurred.
        verifyNoInteractions(
                creator,
                receipts,
                repository
        );
    }

    /**
     * Test 2:
     * Authorization denial must stop the operation before
     * receipt lookup, persistence or success auditing.
     */
    @Test
    void denialOccursBeforeReceiptsOrPersistence() {

        // Arrange: Simulate insufficient administrator authority.
        when(auth.requireCreationScope())
                .thenThrow(new AccessDeniedException("denied"));

        // Act and Assert: The authorization failure must propagate.
        assertThrows(
                AccessDeniedException.class,
                () -> service.create(
                        request,
                        "key",
                        UUID.randomUUID()
                )
        );

        // Verify that sensitive operations never executed.
        verifyNoInteractions(
                creator,
                receipts,
                repository,
                audit
        );
        // These operations must not extend session inactivity.
        verifyNoInteractions(sessionActivity);
    }

    /**
     * Test 3:
     * Invalid member data and missing idempotency keys
     * must prevent database writes.
     */
    @Test
    void invalidFieldsAndMissingKeyCannotWrite() {

        // Scenario A: First name is mandatory.
        assertEquals(
                422,
                assertThrows(
                        MemberCommandException.class,
                        () -> service.create(
                                new CreateCompanyUser(
                                        null,
                                        "Wilson",
                                        "emma",
                                        "e@example.test",
                                        null
                                ),
                                "key",
                                UUID.randomUUID()
                        )
                ).getStatus()
        );

        // Scenario B: Idempotency key is mandatory.
        assertEquals(
                400,
                assertThrows(
                        MemberCommandException.class,
                        () -> service.create(
                                request,
                                null,
                                UUID.randomUUID()
                        )
                ).getStatus()
        );

        // Neither invalid request should produce side effects.
        verifyNoInteractions(
                creator,
                receipts,
                repository,
                audit
        );
        // These operations must not extend session inactivity.
        verifyNoInteractions(sessionActivity);
    }

    /**
     * Test 4:
     * Missing and foreign-company members must be concealed
     * behind the same tenant-scoped not-found response.
     */
    @Test
    void foreignAndMissingDetailsAreConcealed() {

        UUID id = UUID.randomUUID();

        // Arrange: No matching member exists within
        // the administrator's authorized company.
        when(repository.findByIdAndCompanyId(id, company))
                .thenReturn(Optional.empty());

        // Act and Assert: Return HTTP 404.
        assertEquals(
                404,
                assertThrows(
                        MemberCommandException.class,
                        () -> service.detail(id)
                ).getStatus()
        );

        // Verify that the lookup uses the authorized company ID.
        verify(repository)
                .findByIdAndCompanyId(id, company);
        // These operations must not extend session inactivity.
        verifyNoInteractions(sessionActivity);
    }

    /**
     * Test 5:
     * Detail retrieval must verify administrator authority
     * before querying the requested member.
     */
    @Test
    void detailRequiresAuthorityBeforeLookup() {

        // Arrange: Simulate an ordinary unauthorized company user.
        when(read.requireActivePrimaryCompanyId())
                .thenThrow(
                        new AccessDeniedException("ordinary user")
                );

        // Act and Assert: Access must be denied.
        assertThrows(
                AccessDeniedException.class,
                () -> service.detail(UUID.randomUUID())
        );

        // No member information should be queried.
        verifyNoInteractions(repository);
        // These operations must not extend session inactivity.
        verifyNoInteractions(sessionActivity);
    }

    /**
     * Test 6:
     * An idempotent retry must be authorized again and
     * must not create another user or success audit record.
     */
    @Test
    void replayIsReauthorizedAndDoesNotInsertOrAuditAgain() {

        UUID id = UUID.randomUUID();

        // Simulate a previously created company member.
        var entity = mock(CompanyUserEntity.class);

        when(entity.getId())
                .thenReturn(id);

        when(entity.getVersion())
                .thenReturn(1L);

        // Simulate a matching existing command receipt.
        // Return the existing member ID without executing
        // the creation callback supplied to execute().
        when(receipts.execute(
                any(),
                anyString(),
                any(),
                any(),
                any(),
                any()
        )).thenReturn(id);

        // Simulate retrieving the existing member
        // within the current authorized company.
        when(repository.findByIdAndCompanyId(id, company))
                .thenReturn(Optional.of(entity));

        // Execute the real service and verify the existing ID.
        assertEquals(
                id,
                service.create(
                        request,
                        "key",
                        UUID.randomUUID()
                ).id()
        );

        // Authorization must still happen on every replay.
        verify(auth).requireCreationScope();

        // An idempotent replay must not insert or audit again.
        verifyNoInteractions(creator, audit);

        // An authorized matching replay qualifies as activity
        // under the current creation-command policy.
        verify(sessionActivity, times(1))
                .recordCreationActivity();
    }

    /**
     * Simulates first-time command receipt processing.
     * <p>
     * Unlike an idempotent replay, the receipt service
     * executes the actual member creation callback.
     */
    private void stubNewCreation() {

        when(receipts.execute(
                any(),
                anyString(),
                any(),
                any(),
                any(),
                any()
        )).thenAnswer(invocation -> {

            // Retrieve the creation callback passed by
            // CompanyUserMemberService.create().
            Supplier<UUID> callback =
                    invocation.getArgument(5);

            // Execute the callback to simulate a new command.
            return callback.get();
        });

        when(repository.findByIdAndCompanyId(
                any(UUID.class),
                eq(company)
        )).thenAnswer(invocation -> {

            UUID memberId = invocation.getArgument(0);

            var entity = mock(CompanyUserEntity.class);

            when(entity.getId()).thenReturn(memberId);
            when(entity.getVersion()).thenReturn(1L);

            return Optional.of(entity);
        });
    }

    @Test
    void successfulCreationRecordsSessionActivity() {

        // Simulate a first-time member creation command.
        stubNewCreation();

        UUID correlationId = UUID.randomUUID();

        // Execute the actual service business logic.
        var result = service.create(
                request,
                "new-member-key",
                correlationId
        );

        assertNotNull(result.id());

        // Verify the intended business execution order.
        var order = inOrder(
                auth,
                receipts,
                creator,
                audit,
                repository,
                sessionActivity
        );

        // Business authorization must happen first.
        order.verify(auth).requireCreationScope();

        // Receipt processing controls new command execution.
        order.verify(receipts).execute(
                any(),
                anyString(),
                any(),
                any(),
                any(),
                any()
        );

        // The member must be inserted before activity is recorded.
        order.verify(creator).insert(
                eq(result.id()),
                eq(company),
                eq("trusted-actor"),
                any(Instant.class),
                eq(request)
        );

        // Success audit must also be written first.
        order.verify(audit).memberCreated(
                any(),
                eq(result.id()),
                any(Instant.class),
                eq(correlationId)
        );

        // Retrieve the result using the authorized company.
        order.verify(repository)
                .findByIdAndCompanyId(result.id(), company);

        // Record activity only after the previous steps succeed.
        order.verify(sessionActivity)
                .recordCreationActivity();

        verifyNoMoreInteractions(sessionActivity);
    }

    @Test
    void receiptFailureDoesNotRecordSessionActivity() {

        // Simulate an unavailable command receipt dependency.
        when(receipts.execute(
                any(),
                anyString(),
                any(),
                any(),
                any(),
                any()
        )).thenThrow(MemberCommandException.unavailable());

        var exception = assertThrows(
                MemberCommandException.class,
                () -> service.create(
                        request,
                        "receipt-failure",
                        UUID.randomUUID()
                )
        );

        assertEquals(503, exception.getStatus());

        // A failed command must not extend session inactivity.
        verifyNoInteractions(sessionActivity);
    }

    @Test
    void inactiveSessionRejectsCreationCommand() {

        stubNewCreation();

        // Simulate the session expiring after the initial
        // authentication check but before transaction completion.
        doThrow(new InvalidBearerTokenException(
                "Banking session is inactive"
        )).when(sessionActivity).recordCreationActivity();

        // The session exception must propagate out of the
        // transactional application service.
        assertThrows(
                InvalidBearerTokenException.class,
                () -> service.create(
                        request,
                        "expired-session-key",
                        UUID.randomUUID()
                )
        );

        verify(creator).insert(
                any(),
                eq(company),
                eq("trusted-actor"),
                any(Instant.class),
                eq(request)
        );

        verify(sessionActivity)
                .recordCreationActivity();
    }

    @Test
    void successfulDetailDoesNotRecordSessionActivity() {

        UUID memberId = UUID.randomUUID();

        var entity = mock(CompanyUserEntity.class);

        when(entity.getId()).thenReturn(memberId);
        when(entity.getVersion()).thenReturn(1L);

        when(repository.findByIdAndCompanyId(
                memberId,
                company
        )).thenReturn(Optional.of(entity));

        var result = service.detail(memberId);

        assertEquals(memberId, result.id());

        // GET requests remain validation-only under the
        // initial activity policy to prevent polling from
        // keeping sessions alive.
        verifyNoInteractions(sessionActivity);
    }

    /**
     * Invalid idempotency keys must not reach receipt
     * processing, persistence, auditing or session activity.
     */
    @Test
    void rejectsMalformedIdempotencyKeysWithoutSideEffects() {

        String[] invalidKeys = {

                null,

                "",

                " ",

                " create-001",

                "create-001 ",

                "create user",

                "create\tuser",

                "create\nuser",

                "create\ruser",

                "create\u007Fuser",

                "créate-user",

                "create-001,create-002",

                "x".repeat(129)
        };

        for (String key : invalidKeys) {

            // Every malformed key must result in HTTP 400.
            var exception = assertThrows(
                    MemberCommandException.class,
                    () -> service.create(
                            request,
                            key,
                            UUID.randomUUID()
                    )
            );

            assertEquals(400, exception.getStatus());

            assertEquals(
                    "REQUEST_MALFORMED",
                    exception.getCode()
            );
        }

        // Invalid commands must not produce side effects.
        verifyNoInteractions(
                receipts,
                creator,
                audit,
                repository,
                sessionActivity
        );
    }

    /**
     * Accepts valid idempotency keys without changing
     * their case, length or original value.
     */
    @Test
    void acceptsValidIdempotencyKeyBoundaries() {

        // Simulate successful first-time command execution.
        stubNewCreation();

        String[] validKeys = {
                "A",
                "Create-001",
                "create-001",
                "x".repeat(128)
        };

        // Execute a separate creation command for every valid key.
        for (String key : validKeys) {

            var result = service.create(
                    request,
                    key,
                    UUID.randomUUID()
            );

            assertNotNull(result.id());

            // Verify that the original key is passed unchanged.
            // The Common module is responsible for hashing it.
            verify(receipts).execute(
                    any(),
                    eq(CompanyUserMemberService.CREATE_ROUTE),
                    eq(key),
                    any(),
                    any(),
                    any()
            );
        }

        // All four successful commands must record activity.
        verify(sessionActivity, times(4))
                .recordCreationActivity();

        // Verify that key hashing preserves case sensitivity.
        assertFalse(
                java.util.Arrays.equals(
                        CommandDigests.keyDigest("Create-001"),
                        CommandDigests.keyDigest("create-001")
                )
        );
    }
}