package com.commercialbanking.bankingservice.application;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.ProductServiceChangedAudit;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.domain.ProductService;

import com.commercialbanking.bankingservice.domain.policy.ProductServiceMutationPolicy;
import com.commercialbanking.bankingservice.domain.policy.ProductServiceMutationPolicy.Decision;
import com.commercialbanking.bankingservice.domain.policy.ProductServicePrecondition;
import com.commercialbanking.bankingservice.domain.policy.ProductServicePreconditionFailedException;
import com.commercialbanking.bankingservice.domain.policy.ProductServicePolicyException;

import com.commercialbanking.bankingservice.infrastructure.persistence.ProductServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.ProductServiceWithdrawalRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.ProductServiceWithdrawalRepository.EligibilityWithdrawal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.mockito.ArgumentCaptor;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Tests the complete compatibility use-case orchestration.
 *
 * Uses real compatibility domain behavior and the real
 * mutation policy.
 *
 * Authorization, persistence and downstream operations
 * are isolated using mocks.
 */
class ProductServiceCompatibilityServiceTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID ADMIN_ID =
            UUID.randomUUID();

    private static final UUID PRODUCT_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final BankActor ACTOR =
            new BankActor(BANK_ID, ADMIN_ID);

    private static final String REASON =
            "Approved compatibility decision";

    private final BankScopePolicy scopePolicy =
            mock(BankScopePolicy.class);

    private final BankActorWriteAuthority writeAuthority =
            mock(BankActorWriteAuthority.class);

    private final ProductServiceParentLocker parentLocker =
            mock(ProductServiceParentLocker.class);

    private final ProductServiceRepository repository =
            mock(ProductServiceRepository.class);

    private final ProductServiceWithdrawalRepository withdrawalRepository =
            mock(ProductServiceWithdrawalRepository.class);

    private final AuditPort auditPort =
            mock(AuditPort.class);

    private final ProductServiceCompatibilityService service =
            new ProductServiceCompatibilityService(

                    scopePolicy,

                    writeAuthority,

                    parentLocker,

                    new ProductServiceMutationPolicy(),

                    repository,

                    withdrawalRepository,

                    auditPort
            );

    @BeforeEach
    void setUp() {

        when(scopePolicy.resolveActor())
                .thenReturn(ACTOR);

        /*
         * Unit tests do not run Hibernate.
         *
         * Simulate the persisted version advancement
         * that Hibernate performs during a real flush.
         *
         * This reflection is test-only.
         */
        when(repository.saveAndFlush(
                any(ProductService.class)
        )).thenAnswer(invocation -> {

            ProductService entity =
                    invocation.getArgument(0);

            Long previousVersion =
                    entity.getVersion();

            ReflectionTestUtils.setField(

                    entity,

                    "version",

                    previousVersion == null
                            ? 1L
                            : previousVersion + 1L
            );

            return entity;
        });

        when(withdrawalRepository.withdrawEligible(

                any(UUID.class),

                any(UUID.class),

                any(UUID.class),

                anyString(),

                any(Instant.class)

        )).thenReturn(List.of());
    }

    /**
     * Creates a real compatibility entity with a
     * synthetic persisted version for unit testing.
     */
    private ProductService existing(
            boolean supported,
            long version
    ) {

        ProductService compatibility =
                ProductService.create(

                        UUID.randomUUID(),

                        BANK_ID,

                        PRODUCT_ID,

                        SERVICE_ID,

                        supported,

                        ACTOR.actorRef(),

                        Instant.now().minusSeconds(60)
                );

        ReflectionTestUtils.setField(

                compatibility,

                "version",

                version
        );

        return compatibility;
    }

    private ProductServiceCompatibilityResult execute(

            boolean supported,

            ProductServicePrecondition precondition

    ) {

        return service.changeCompatibility(

                PRODUCT_ID,

                SERVICE_ID,

                new ProductServiceCompatibilityCommand(
                        supported,
                        REASON
                ),

                precondition,

                CORRELATION_ID
        );
    }

    private void stubCurrent(

            boolean requireActiveParents,

            ProductService compatibility

    ) {

        when(parentLocker.lockAndValidate(

                BANK_ID,

                PRODUCT_ID,

                SERVICE_ID,

                requireActiveParents

        )).thenReturn(Optional.ofNullable(compatibility));
    }

    private ProductServiceChangedAudit capturedAudit() {

        var captor = ArgumentCaptor.forClass(
                ProductServiceChangedAudit.class
        );

        verify(auditPort)
                .appendProductServiceChangeSuccess(
                        captor.capture()
                );

        return captor.getValue();
    }

    /**
     * Initial creation requires active parents,
     * including an initially unsupported mapping.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCreateCompatibility(boolean supported) {

        stubCurrent(true, null);

        var result = execute(

                supported,

                ProductServicePrecondition.forCreation()
        );

        assertEquals(Decision.CREATE, result.decision());

        assertEquals(1L, result.version());

        assertEquals(supported, result.supported());

        assertEquals(PRODUCT_ID, result.accountTypeId());

        assertEquals(SERVICE_ID, result.serviceId());

        assertNotNull(result.id());

        var event = capturedAudit();

        assertEquals(
                "PRODUCT_SERVICE.CREATE",
                event.action()
        );

        assertEquals(BANK_ID, event.bankId());

        assertEquals(
                ACTOR.actorRef(),
                event.actorRef()
        );

        assertEquals(
                CORRELATION_ID,
                event.correlationId()
        );

        assertEquals(
                result.id(),
                event.compatibilityId()
        );

        assertNull(event.before());

        assertEquals(
                supported,
                event.after().supported()
        );

        verifyNoInteractions(withdrawalRepository);
    }

    /**
     * Withdrawal must convert actual downstream
     * invalidation results into audit evidence.
     */
    @Test
    void shouldWithdrawCompatibilityAndAuditEligibility() {

        ProductService compatibility =
                existing(true, 1L);

        stubCurrent(false, compatibility);

        UUID eligibilityId = UUID.randomUUID();

        UUID companyId = UUID.randomUUID();

        var withdrawal = new EligibilityWithdrawal(

                eligibilityId,

                companyId,

                1L,

                2L,

                1L,

                2L,

                "Initial eligibility approval",

                REASON
        );

        when(withdrawalRepository.withdrawEligible(

                eq(BANK_ID),

                eq(PRODUCT_ID),

                eq(SERVICE_ID),

                eq(REASON),

                any(Instant.class)

        )).thenReturn(List.of(withdrawal));

        var result = execute(

                false,

                ProductServicePrecondition.forUpdate(1L)
        );

        assertEquals(Decision.UPDATE, result.decision());

        assertFalse(result.supported());

        assertEquals(2L, result.version());

        var event = capturedAudit();

        assertEquals(
                "PRODUCT_SERVICE.WITHDRAW",
                event.action()
        );

        assertTrue(event.before().supported());

        assertFalse(event.after().supported());

        assertEquals(1, event.affectedEligibility().size());

        var affected =
                event.affectedEligibility().getFirst();

        assertEquals(
                eligibilityId,
                affected.eligibilityId()
        );

        assertEquals(
                companyId,
                affected.companyId()
        );

        assertEquals(1L, affected.previousEpoch());

        assertEquals(2L, affected.currentEpoch());

        /*
         * Verify the critical transaction sequence.
         *
         * Authority -> locks -> persistence ->
         * downstream invalidation -> audit.
         */
        var ordered = inOrder(

                scopePolicy,

                writeAuthority,

                parentLocker,

                repository,

                withdrawalRepository,

                auditPort
        );

        ordered.verify(scopePolicy).resolveActor();

        ordered.verify(writeAuthority)
                .requireCurrentAuthority(ACTOR);

        ordered.verify(parentLocker)
                .lockAndValidate(
                        BANK_ID,
                        PRODUCT_ID,
                        SERVICE_ID,
                        false
                );

        ordered.verify(repository)
                .saveAndFlush(compatibility);

        ordered.verify(withdrawalRepository)
                .withdrawEligible(

                        BANK_ID,

                        PRODUCT_ID,

                        SERVICE_ID,

                        REASON,

                        event.eventAt()
                );

        ordered.verify(auditPort)
                .appendProductServiceChangeSuccess(event);
    }

    /**
     * FR-028:
     * Restoring compatibility must not automatically
     * modify downstream eligibility or grants.
     */
    @Test
    void shouldRestoreCompatibilityWithoutRestoringEligibility() {

        ProductService compatibility =
                existing(false, 2L);

        stubCurrent(true, compatibility);

        var result = execute(

                true,

                ProductServicePrecondition.forUpdate(2L)
        );

        assertTrue(result.supported());

        assertEquals(3L, result.version());

        assertEquals(Decision.UPDATE, result.decision());

        var event = capturedAudit();

        assertEquals(
                "PRODUCT_SERVICE.RESTORE",
                event.action()
        );

        assertFalse(event.before().supported());

        assertTrue(event.after().supported());

        assertTrue(event.affectedEligibility().isEmpty());

        verifyNoInteractions(withdrawalRepository);
    }

    /**
     * Unchanged conditional requests must not advance
     * versions, invalidate eligibility or append
     * successful mutation audit records.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldPreserveUnchangedCompatibility(
            boolean supported
    ) {

        ProductService compatibility =
                existing(supported, 2L);

        stubCurrent(supported, compatibility);

        Instant previousUpdate =
                compatibility.getUpdatedAt();

        var result = execute(

                supported,

                ProductServicePrecondition.forUpdate(2L)
        );

        assertEquals(
                Decision.UNCHANGED,
                result.decision()
        );

        assertEquals(2L, result.version());

        assertEquals(
                previousUpdate,
                compatibility.getUpdatedAt()
        );

        verifyNoInteractions(

                repository,

                withdrawalRepository,

                auditPort
        );
    }

    /**
     * Stale administrative versions must fail
     * before persistence or auditing.
     */
    @Test
    void shouldRejectStaleCompatibilityVersion() {

        stubCurrent(
                false,
                existing(true, 2L)
        );

        assertThrowsExactly(

                ProductServicePreconditionFailedException.class,

                () -> execute(

                        false,

                        ProductServicePrecondition.forUpdate(1L)
                )
        );

        verifyNoInteractions(

                repository,

                withdrawalRepository,

                auditPort
        );
    }

    /**
     * Create-only cannot overwrite an existing mapping.
     */
    @Test
    void shouldRejectCreationOverExistingMapping() {

        stubCurrent(
                true,
                existing(true, 1L)
        );

        assertThrowsExactly(

                ProductServicePreconditionFailedException.class,

                () -> execute(

                        true,

                        ProductServicePrecondition.forCreation()
                )
        );

        verifyNoInteractions(

                repository,

                withdrawalRepository,

                auditPort
        );
    }

    /**
     * A version-checked update cannot create
     * a missing compatibility record.
     */
    @Test
    void shouldRejectUpdateForMissingMapping() {

        stubCurrent(true, null);

        assertThrowsExactly(

                ProductServicePreconditionFailedException.class,

                () -> execute(

                        true,

                        ProductServicePrecondition.forUpdate(1L)
                )
        );

        verifyNoInteractions(

                repository,

                withdrawalRepository,

                auditPort
        );
    }

    /**
     * A revoked or unauthorized administrator
     * must fail before accessing business resources.
     */
    @Test
    void shouldRejectInvalidAdministratorAuthority() {

        doThrow(UnauthorizedBankAdminException.class)

                .when(writeAuthority)

                .requireCurrentAuthority(ACTOR);

        assertThrows(

                UnauthorizedBankAdminException.class,

                () -> execute(

                        true,

                        ProductServicePrecondition.forCreation()
                )
        );

        verifyNoInteractions(

                parentLocker,

                repository,

                withdrawalRepository,

                auditPort
        );
    }

    /**
     * Missing and foreign-bank parent resources
     * must fail without business mutations.
     */
    @Test
    void shouldPropagateParentValidationFailure() {

        var failure = new ProductServicePolicyException(

                ProductServicePolicyException.Reason
                        .RESOURCE_NOT_FOUND
        );

        when(parentLocker.lockAndValidate(

                BANK_ID,

                PRODUCT_ID,

                SERVICE_ID,

                true

        )).thenThrow(failure);

        var actual = assertThrowsExactly(

                ProductServicePolicyException.class,

                () -> execute(

                        true,

                        ProductServicePrecondition.forCreation()
                )
        );

        assertSame(failure, actual);

        verifyNoInteractions(

                repository,

                withdrawalRepository,

                auditPort
        );
    }

    /**
     * Persistence failure must prevent downstream
     * mutation and successful audit creation.
     */
    @Test
    void shouldPropagateCompatibilityPersistenceFailure() {

        stubCurrent(true, null);

        var failure = new DataAccessResourceFailureException(
                "Simulated persistence failure"
        );

        when(repository.saveAndFlush(
                any(ProductService.class)
        )).thenThrow(failure);

        var actual = assertThrowsExactly(

                DataAccessResourceFailureException.class,

                () -> execute(

                        true,

                        ProductServicePrecondition.forCreation()
                )
        );

        assertSame(failure, actual);

        verifyNoInteractions(

                withdrawalRepository,

                auditPort
        );
    }

    /**
     * Downstream withdrawal failure must prevent
     * successful mutation auditing.
     */
    @Test
    void shouldPropagateDownstreamWithdrawalFailure() {

        stubCurrent(
                false,
                existing(true, 1L)
        );

        var failure = new DataAccessResourceFailureException(
                "Simulated eligibility withdrawal failure"
        );

        when(withdrawalRepository.withdrawEligible(

                eq(BANK_ID),

                eq(PRODUCT_ID),

                eq(SERVICE_ID),

                eq(REASON),

                any(Instant.class)

        )).thenThrow(failure);

        var actual = assertThrowsExactly(

                DataAccessResourceFailureException.class,

                () -> execute(

                        false,

                        ProductServicePrecondition.forUpdate(1L)
                )
        );

        assertSame(failure, actual);

        verifyNoInteractions(auditPort);
    }

    /**
     * Audit failure must reach the enclosing
     * transaction boundary.
     *
     * Actual database rollback will be verified
     * in the application integration tests.
     */
    @Test
    void shouldPropagateAuditFailure() {

        stubCurrent(
                false,
                existing(true, 1L)
        );

        var failure = new DataAccessResourceFailureException(
                "Simulated audit failure"
        );

        doThrow(failure)

                .when(auditPort)

                .appendProductServiceChangeSuccess(
                        any(ProductServiceChangedAudit.class)
                );

        var actual = assertThrowsExactly(

                DataAccessResourceFailureException.class,

                () -> execute(

                        false,

                        ProductServicePrecondition.forUpdate(1L)
                )
        );

        assertSame(failure, actual);

        verify(withdrawalRepository)
                .withdrawEligible(

                        eq(BANK_ID),

                        eq(PRODUCT_ID),

                        eq(SERVICE_ID),

                        eq(REASON),

                        any(Instant.class)
                );
    }
}