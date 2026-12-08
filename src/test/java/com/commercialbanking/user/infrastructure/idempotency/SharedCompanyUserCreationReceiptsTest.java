package com.commercialbanking.user.infrastructure.idempotency;

import com.commercialbanking.common.idempotency.CommandResult;
import com.commercialbanking.common.idempotency.CommandScope;
import com.commercialbanking.common.idempotency.IdempotencyConflictException;
import com.commercialbanking.common.idempotency.IdempotencyService;

import com.commercialbanking.user.application.MemberCommandException;
import com.commercialbanking.user.application.port.CompanyUserCreationAuthority;
import com.commercialbanking.user.application.port.CompanyUserCreationAuthority.CreationScope;
import com.commercialbanking.user.persistence.CompanyUserEntity;
import com.commercialbanking.user.persistence.CompanyUserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SharedCompanyUserCreationReceiptsTest {

    @Mock
    private IdempotencyService idempotencyService;

    @Mock
    private CompanyUserCreationAuthority authority;

    @Mock
    private CompanyUserRepository repository;

    @Mock
    private Supplier<UUID> create;

    private SharedCompanyUserCreationReceipts adapter;

    private CreationScope scope;

    private CommandScope commandScope;

    private UUID memberId;

    private byte[] bodyDigest;

    private static final String ROUTE =
            "POST /api/v1/company/users";

    private static final String KEY =
            "create-member-001";

    @BeforeEach
    void setUp() {

        adapter = new SharedCompanyUserCreationReceipts(
                idempotencyService,
                authority,
                repository
        );

        scope = new CreationScope(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID().toString()
        );

        commandScope = new CommandScope(
                scope.bankId(),
                scope.companyId(),
                scope.actorRef(),
                ROUTE
        );

        memberId = UUID.randomUUID();

        bodyDigest = new byte[32];
    }

    /**
     * Executes the adapter using the common test inputs.
     */
    private UUID execute() {

        return adapter.execute(
                scope,
                ROUTE,
                KEY,
                bodyDigest,
                Instant.now(),
                create
        );
    }

    @Test
    void newCommandDelegatesToSharedService() {

        when(authority.requireCreationScope())
                .thenReturn(scope);

        when(create.get()).thenReturn(memberId);

        when(idempotencyService.executeOnce(
                eq(commandScope),
                eq(KEY),
                same(bodyDigest),
                any(),
                any(),
                any()
        )).thenAnswer(invocation -> {

            Runnable authorize =
                    invocation.getArgument(3);

            Supplier<CommandResult> operation =
                    invocation.getArgument(5);

            // Simulate the shared service's two
            // authorization checks.
            authorize.run();
            authorize.run();

            CommandResult result = operation.get();

            assertEquals(
                    memberId.toString(),
                    result.resultRef()
            );

            assertEquals(201, result.responseStatus());

            return result;
        });

        assertEquals(memberId, execute());

        verify(authority, times(2))
                .requireCreationScope();

        verify(create).get();

        verifyNoInteractions(repository);
    }

    @Test
    void matchingReplayReturnsExistingMember() {

        when(authority.requireCreationScope())
                .thenReturn(scope);

        when(repository.findByIdAndCompanyId(
                memberId,
                scope.companyId()
        )).thenReturn(Optional.of(
                mock(CompanyUserEntity.class)
        ));

        when(idempotencyService.executeOnce(
                eq(commandScope),
                eq(KEY),
                same(bodyDigest),
                any(),
                any(),
                any()
        )).thenAnswer(invocation -> {

            Runnable authorize =
                    invocation.getArgument(3);

            Consumer<CommandResult> authorizeReplay =
                    invocation.getArgument(4);

            authorize.run();
            authorize.run();

            CommandResult retained = new CommandResult(
                    memberId.toString(),
                    201
            );

            authorizeReplay.accept(retained);

            return retained;
        });

        assertEquals(memberId, execute());

        verify(repository).findByIdAndCompanyId(
                memberId,
                scope.companyId()
        );

        // Replay must never repeat member creation or audit.
        verifyNoInteractions(create);
    }

    @Test
    void rejectsChangedAuthorizationScope() {

        CreationScope changedScope = new CreationScope(
                scope.bankId(),
                UUID.randomUUID(),
                scope.actorRef()
        );

        when(authority.requireCreationScope())
                .thenReturn(scope, changedScope);

        when(idempotencyService.executeOnce(
                any(),
                anyString(),
                any(),
                any(),
                any(),
                any()
        )).thenAnswer(invocation -> {

            Runnable authorize =
                    invocation.getArgument(3);

            // First authorization succeeds.
            authorize.run();

            // Authority changes while waiting for the lock.
            authorize.run();

            throw new AssertionError(
                    "Changed authority must stop execution"
            );
        });

        assertThrows(
                AccessDeniedException.class,
                this::execute
        );

        verify(authority, times(2))
                .requireCreationScope();

        verifyNoInteractions(create, repository);
    }

    @Test
    void rejectsReplayOutsideAuthorizedCompany() {

        when(repository.findByIdAndCompanyId(
                memberId,
                scope.companyId()
        )).thenReturn(Optional.empty());

        when(idempotencyService.executeOnce(
                any(),
                anyString(),
                any(),
                any(),
                any(),
                any()
        )).thenAnswer(invocation -> {

            Consumer<CommandResult> authorizeReplay =
                    invocation.getArgument(4);

            authorizeReplay.accept(
                    new CommandResult(
                            memberId.toString(),
                            201
                    )
            );

            throw new AssertionError(
                    "Unauthorized replay must stop"
            );
        });

        MemberCommandException exception =
                assertThrows(
                        MemberCommandException.class,
                        this::execute
                );

        assertEquals(404, exception.getStatus());

        assertEquals(
                "RESOURCE_NOT_FOUND",
                exception.getCode()
        );

        verifyNoInteractions(create);
    }

    @Test
    void translatesSharedConflictToMemberConflict() {

        when(idempotencyService.executeOnce(
                any(),
                anyString(),
                any(),
                any(),
                any(),
                any()
        )).thenThrow(
                new IdempotencyConflictException(
                        "Existing command conflict"
                )
        );

        MemberCommandException exception =
                assertThrows(
                        MemberCommandException.class,
                        this::execute
                );

        assertEquals(409, exception.getStatus());

        assertEquals(
                "STATE_CONFLICT",
                exception.getCode()
        );

        verifyNoInteractions(create, repository);
    }

    @Test
    void rejectsInvalidMemberReference() {

        when(idempotencyService.executeOnce(
                any(),
                anyString(),
                any(),
                any(),
                any(),
                any()
        )).thenReturn(
                new CommandResult("invalid-uuid", 201)
        );

        MemberCommandException exception =
                assertThrows(
                        MemberCommandException.class,
                        this::execute
                );

        assertEquals(503, exception.getStatus());

        assertEquals(
                "DEPENDENCY_UNAVAILABLE",
                exception.getCode()
        );

        verifyNoInteractions(create, repository);
    }
    /**
     * Inconsistent receipt state must fail closed without
     * exposing internal infrastructure details.
     */
    @Test
    void inconsistentReceiptStateReturnsSafe503() {

        IllegalStateException internalFailure =
                new IllegalStateException(
                        "Command receipt timestamp is invalid"
                );

        // Simulate an inconsistent retained receipt
        // detected by the shared idempotency service.
        when(idempotencyService.executeOnce(
                eq(commandScope),
                eq(KEY),
                same(bodyDigest),
                any(),
                any(),
                any()
        )).thenThrow(internalFailure);

        MemberCommandException exception =
                assertThrows(
                        MemberCommandException.class,
                        this::execute
                );

        assertEquals(503, exception.getStatus());

        assertEquals(
                "DEPENDENCY_UNAVAILABLE",
                exception.getCode()
        );

        // Only the approved application message is public.
        assertEquals(
                "Member administration is unavailable.",
                exception.getMessage()
        );

        // Preserve the original failure internally.
        assertSame(
                internalFailure,
                exception.getCause()
        );

        // An inconsistent receipt must not trigger another
        // member creation operation.
        verifyNoInteractions(create, repository);
    }
}