package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.AccountType;
import com.commercialbanking.account.domain.AccountTypeFamily;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.domain.policy.AccountProductPolicy;
import com.commercialbanking.account.domain.policy.AccountProductTransitionException;
import com.commercialbanking.account.infrastructure.persistence.AccountTypeRepository;
import com.commercialbanking.account.web.dto.AccountTypeUpdateRequest;
import com.commercialbanking.account.web.dto.AccountTypeResponse;

import com.commercialbanking.audit.api.AccountTypeMaintainedAudit;
import com.commercialbanking.audit.api.AccountTypeMaintainedAudit.ProductState;
import com.commercialbanking.audit.api.AuditPort;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import jakarta.persistence.OptimisticLockException;

import org.hibernate.exception.ConstraintViolationException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for account product maintenance and retirement.
 *
 * Exercises real domain behavior and lifecycle validation
 * with mocked authorization and persistence dependencies.
 *
 * Related requirements:
 * FR-002, FR-036, FR-037 and FR-038.
 */
class AccountTypeMaintenanceServiceTest {

    private static final Logger log =
            LoggerFactory.getLogger(
                    AccountTypeMaintenanceServiceTest.class
            );

    private static final String ORIGINAL_NAME =
            "Commercial Checking";

    private static final String UPDATED_NAME =
            "Business Checking";

    private static final String REASON =
            "Maintain account product catalog";

    private final UUID bankId = UUID.randomUUID();

    private final UUID adminId = UUID.randomUUID();

    private final UUID productId = UUID.randomUUID();

    private final UUID correlationId = UUID.randomUUID();

    private final BankActor actor =
            new BankActor(bankId, adminId);

    private final AccountTypeRepository repository =
            mock(AccountTypeRepository.class);

    private final BankScopePolicy bankScopePolicy =
            mock(BankScopePolicy.class);

    private final BankActorWriteAuthority writeAuthority =
            mock(BankActorWriteAuthority.class);

    private final AuditPort auditPort =
            mock(AuditPort.class);

    // Use the real domain policy to verify actual
    // version and lifecycle validation.
    private final AccountProductPolicy productPolicy =
            new AccountProductPolicy();

    private final AccountTypeMaintenanceService service =
            new AccountTypeMaintenanceService(
                    repository,
                    bankScopePolicy,
                    writeAuthority,
                    productPolicy,
                    auditPort
            );

    private AccountType product;

    /**
     * Establishes a persisted active product owned
     * by the authenticated administrator's bank.
     */
    @BeforeEach
    void setUp() {

        product = AccountType.create(
                productId,
                bankId,
                "COMM_DDA",
                AccountTypeFamily.DDA,
                ORIGINAL_NAME,
                false,
                actor.actorRef(),
                Instant.parse("2026-12-01T10:00:00Z")
        );

        // Mockito does not execute the JPA lifecycle.
        // Establish the initial persisted version manually.
        ReflectionTestUtils.setField(
                product,
                "version",
                1L
        );

        when(bankScopePolicy.resolveActor())
                .thenReturn(actor);

        when(repository.findByIdAndBankId(
                productId,
                bankId
        )).thenReturn(Optional.of(product));
    }

    /**
     * Verifies metadata maintenance, immutable product
     * identity and mandatory before/after audit evidence.
     */
    @Test
    void renamesActiveProduct() {

        stubSuccessfulPersistence();

        Instant originalCreatedAt =
                product.getCreatedAt();

        AccountTypeResponse response = execute(
                UPDATED_NAME,
                null,
                1L
        );

        assertEquals(productId, response.id());
        assertEquals(UPDATED_NAME, response.displayName());

        assertEquals(
                AccountTypeStatus.ACTIVE,
                response.status()
        );

        assertEquals(2L, response.version());

        // Metadata maintenance must not change immutable
        // product identity or account classification.
        assertEquals("COMM_DDA", response.productCode());
        assertEquals(AccountTypeFamily.DDA, response.family());
        assertFalse(response.interestBearing());
        assertEquals(bankId, product.getBankId());
        assertEquals(originalCreatedAt, product.getCreatedAt());

        AccountTypeMaintainedAudit audit =
                captureMaintenanceAudit();

        assertEquals("ACCOUNT_TYPE.UPDATE", audit.action());
        assertEquals(bankId, audit.bankId());
        assertEquals(productId, audit.productId());
        assertEquals(actor.actorRef(), audit.actorRef());
        assertEquals(correlationId, audit.correlationId());
        assertEquals(REASON, audit.reason());

        assertEquals(
                new ProductState(
                        ORIGINAL_NAME,
                        "ACTIVE",
                        1L
                ),
                audit.before()
        );

        assertEquals(
                new ProductState(
                        UPDATED_NAME,
                        "ACTIVE",
                        2L
                ),
                audit.after()
        );

        // The current product is excluded from duplicate
        // display-name validation.
        verify(repository)
                .existsByNormalizedDisplayNameExcludingId(
                        bankId,
                        UPDATED_NAME,
                        productId
                );

        var order = inOrder(
                bankScopePolicy,
                writeAuthority,
                repository,
                auditPort
        );

        order.verify(bankScopePolicy).resolveActor();

        order.verify(writeAuthority)
                .requireCurrentAuthority(actor);

        order.verify(repository)
                .findByIdAndBankId(productId, bankId);

        order.verify(repository)
                .saveAndFlush(product);

        order.verify(auditPort)
                .appendProductMaintenanceSuccess(audit);

        log.info("Product metadata maintenance verified");
    }

    /**
     * Verifies retirement without deleting the original
     * product or changing its immutable identity.
     */
    @Test
    void retiresActiveProduct() {

        stubSuccessfulPersistence();

        AccountTypeResponse response = execute(
                null,
                AccountTypeStatus.RETIRED,
                1L
        );

        assertEquals(productId, response.id());
        assertEquals(ORIGINAL_NAME, response.displayName());

        assertEquals(
                AccountTypeStatus.RETIRED,
                response.status()
        );

        assertEquals(2L, response.version());

        assertFalse(product.isAvailableForNewLinks());

        AccountTypeMaintainedAudit audit =
                captureMaintenanceAudit();

        assertEquals("ACCOUNT_TYPE.RETIRE", audit.action());
        assertEquals("ACTIVE", audit.before().status());
        assertEquals("RETIRED", audit.after().status());

        // Retirement alone does not change the name.
        verify(repository, never())
                .existsByNormalizedDisplayNameExcludingId(
                        any(UUID.class),
                        anyString(),
                        any(UUID.class)
                );

        log.info("Product retirement verified");
    }

    /**
     * Verifies that a combined rename and retirement
     * uses one persistence operation and one audit event.
     */
    @Test
    void renamesAndRetiresProductTogether() {

        stubSuccessfulPersistence();

        AccountTypeResponse response = execute(
                UPDATED_NAME,
                AccountTypeStatus.RETIRED,
                1L
        );

        assertEquals(UPDATED_NAME, response.displayName());

        assertEquals(
                AccountTypeStatus.RETIRED,
                response.status()
        );

        assertEquals(2L, response.version());

        verify(repository, times(1))
                .saveAndFlush(product);

        AccountTypeMaintainedAudit audit =
                captureMaintenanceAudit();

        assertEquals("ACCOUNT_TYPE.RETIRE", audit.action());

        assertEquals(
                new ProductState(
                        ORIGINAL_NAME, "ACTIVE", 1L
                ),
                audit.before()
        );

        assertEquals(
                new ProductState(
                        UPDATED_NAME, "RETIRED", 2L
                ),
                audit.after()
        );

        log.info("Combined rename and retirement verified");
    }

    /**
     * Verifies that retired products may receive metadata
     * changes without becoming available for new links.
     */
    @Test
    void renamesRetiredProductWithoutReactivation() {

        prepareRetiredProduct();

        stubSuccessfulPersistence();

        AccountTypeResponse response = execute(
                UPDATED_NAME,
                null,
                2L
        );

        assertEquals(UPDATED_NAME, response.displayName());

        assertEquals(
                AccountTypeStatus.RETIRED,
                response.status()
        );

        assertEquals(3L, response.version());

        assertFalse(product.isAvailableForNewLinks());

        AccountTypeMaintainedAudit audit =
                captureMaintenanceAudit();

        assertEquals("ACCOUNT_TYPE.UPDATE", audit.action());
        assertEquals("RETIRED", audit.before().status());
        assertEquals("RETIRED", audit.after().status());

        log.info("Retired product metadata update verified");
    }

    /**
     * Verifies that stale client versions cannot overwrite
     * a more recent persisted product state.
     */
    @Test
    void rejectsStaleExpectedVersion() {

        ReflectionTestUtils.setField(
                product,
                "version",
                2L
        );

        assertThrows(
                OptimisticLockException.class,
                () -> execute(UPDATED_NAME, null, 1L)
        );

        assertEquals(ORIGINAL_NAME, product.getDisplayName());
        assertEquals(2L, product.getVersion());

        verifyNoSuccessfulWrites();

        log.info("Stale product version rejected");
    }

    /**
     * Verifies that maintenance requires an explicit
     * expected resource version.
     */
    @Test
    void rejectsMissingExpectedVersion() {

        assertThrows(
                IllegalArgumentException.class,
                () -> execute(UPDATED_NAME, null, null)
        );

        verifyNoSuccessfulWrites();

        log.info("Missing product version rejected");
    }

    /**
     * Verifies that retirement cannot be reversed through
     * the current product maintenance contract.
     */
    @Test
    void rejectsRetiredProductReactivation() {

        prepareRetiredProduct();

        assertThrows(
                AccountProductTransitionException.class,
                () -> execute(
                        null,
                        AccountTypeStatus.ACTIVE,
                        2L
                )
        );

        assertEquals(
                AccountTypeStatus.RETIRED,
                product.getStatus()
        );

        verifyNoSuccessfulWrites();

        log.info("Unsupported product reactivation rejected");
    }

    /**
     * Verifies bank-scoped duplicate display-name protection
     * before changing the managed product.
     */
    @Test
    void rejectsDuplicateDisplayName() {

        when(repository
                .existsByNormalizedDisplayNameExcludingId(
                        bankId,
                        UPDATED_NAME,
                        productId
                )).thenReturn(true);

        assertThrows(
                DuplicateAccountTypeException.class,
                () -> execute(UPDATED_NAME, null, 1L)
        );

        assertEquals(ORIGINAL_NAME, product.getDisplayName());

        verifyNoSuccessfulWrites();

        log.info("Duplicate product display name rejected");
    }

    /**
     * Verifies that unresolved Bank Admin authority
     * prevents access to product information.
     */
    @Test
    void rejectsUnauthorizedAdministrator() {

        when(bankScopePolicy.resolveActor())
                .thenThrow(
                        new UnauthorizedBankAdminException(
                                "Bank Admin access required"
                        )
                );

        assertThrows(
                UnauthorizedBankAdminException.class,
                () -> execute(UPDATED_NAME, null, 1L)
        );

        verifyNoInteractions(
                writeAuthority,
                repository,
                auditPort
        );

        log.info("Unauthorized maintenance rejected");
    }

    /**
     * Verifies that failure of current local authority
     * validation prevents product access and mutation.
     */
    @Test
    void rejectsFailedCurrentAuthority() {

        doThrow(new UnauthorizedBankAdminException(
                "Current Bank Admin authority required"
        )).when(writeAuthority)
                .requireCurrentAuthority(actor);

        assertThrows(
                UnauthorizedBankAdminException.class,
                () -> execute(UPDATED_NAME, null, 1L)
        );

        verifyNoInteractions(repository, auditPort);

        log.info("Current authority rejection verified");
    }

    /**
     * Verifies that missing and foreign-bank products
     * are concealed behind the same scoped lookup result.
     */
    @Test
    void rejectsMissingOrForeignBankProduct() {

        when(repository.findByIdAndBankId(
                productId,
                bankId
        )).thenReturn(Optional.empty());

        assertThrows(
                AccountTypeNotFoundException.class,
                () -> execute(UPDATED_NAME, null, 1L)
        );

        verify(repository).findByIdAndBankId(
                productId,
                bankId
        );

        verifyNoSuccessfulWrites();

        log.info("Unavailable scoped product concealed");
    }

    /**
     * Verifies the proposed no-change behavior from
     * the current maintenance service implementation.
     *
     * Unchanged requests must not advance the version
     * or generate misleading mutation audit evidence.
     */
    @Test
    void rejectsUnchangedProductState() {

        assertThrows(
                IllegalArgumentException.class,
                () -> execute(
                        " " + ORIGINAL_NAME + " ",
                        AccountTypeStatus.ACTIVE,
                        1L
                )
        );

        assertEquals(1L, product.getVersion());

        verifyNoSuccessfulWrites();

        log.info("Unchanged maintenance request rejected");
    }

    /**
     * Verifies rejection of invalid text before product
     * persistence or audit operations are attempted.
     */
    @Test
    void rejectsInvalidMaintenanceText() {

        AccountTypeUpdateRequest invalidReason =
                new AccountTypeUpdateRequest(
                        UPDATED_NAME,
                        null,
                        " "
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.maintainAccountType(
                        productId,
                        invalidReason,
                        1L,
                        correlationId
                )
        );

        AccountTypeUpdateRequest invalidName =
                new AccountTypeUpdateRequest(
                        "Invalid\0Name",
                        null,
                        REASON
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.maintainAccountType(
                        productId,
                        invalidName,
                        1L,
                        correlationId
                )
        );

        verifyNoInteractions(
                repository,
                writeAuthority,
                auditPort
        );

        log.info("Invalid maintenance text rejected");
    }

    /**
     * Verifies that a reason alone does not constitute
     * a product maintenance command.
     */
    @Test
    void rejectsMissingMaintenanceFields() {

        assertThrows(
                IllegalArgumentException.class,
                () -> execute(null, null, 1L)
        );

        verifyNoInteractions(
                repository,
                writeAuthority,
                auditPort
        );

        log.info("Missing maintenance fields rejected");
    }

    /**
     * Verifies propagation of mandatory audit failure.
     *
     * Physical rollback of product state and version
     * requires a separate PostgreSQL integration test.
     */
    @Test
    void propagatesMandatoryAuditFailure() {

        stubSuccessfulPersistence();

        IllegalStateException auditFailure =
                new IllegalStateException(
                        "Synthetic audit persistence failure"
                );

        doThrow(auditFailure)
                .when(auditPort)
                .appendProductMaintenanceSuccess(
                        any(AccountTypeMaintainedAudit.class)
                );

        IllegalStateException exception =
                assertThrows(
                        IllegalStateException.class,
                        () -> execute(UPDATED_NAME, null, 1L)
                );

        assertSame(auditFailure, exception);

        verify(repository).saveAndFlush(product);

        verify(auditPort)
                .appendProductMaintenanceSuccess(
                        any(AccountTypeMaintainedAudit.class)
                );

        log.info("Mandatory maintenance audit failure propagated");
    }

    /**
     * Verifies translation of a database uniqueness
     * violation that occurs after preliminary validation.
     */
    @Test
    void translatesDatabaseDuplicateDisplayName() {

        ConstraintViolationException violation =
                mock(ConstraintViolationException.class);

        when(violation.getSQLState())
                .thenReturn("23505");

        when(violation.getConstraintName())
                .thenReturn("uq_account_type_display_name");

        DataIntegrityViolationException failure =
                new DataIntegrityViolationException(
                        "Synthetic duplicate name constraint",
                        violation
                );

        when(repository.saveAndFlush(product))
                .thenThrow(failure);

        DuplicateAccountTypeException exception =
                assertThrows(
                        DuplicateAccountTypeException.class,
                        () -> execute(UPDATED_NAME, null, 1L)
                );

        assertEquals(
                "Product display name already exists",
                exception.getMessage()
        );

        verifyNoInteractions(auditPort);

        log.info("Database duplicate-name conflict translated");
    }

    /**
     * Verifies that unrelated integrity failures are not
     * incorrectly translated into duplicate-name conflicts.
     */
    @Test
    void preservesUnknownDatabaseFailure() {

        DataIntegrityViolationException failure =
                new DataIntegrityViolationException(
                        "Synthetic unrelated database failure"
                );

        when(repository.saveAndFlush(product))
                .thenThrow(failure);

        DataIntegrityViolationException exception =
                assertThrows(
                        DataIntegrityViolationException.class,
                        () -> execute(UPDATED_NAME, null, 1L)
                );

        assertSame(failure, exception);

        verifyNoInteractions(auditPort);

        log.info("Unrelated database failure preserved");
    }

    /**
     * Simulates another transaction changing the product
     * after application-level version validation but
     * before Hibernate flushes the update.
     */
    @Test
    void propagatesPersistenceOptimisticLockConflict() {

        ObjectOptimisticLockingFailureException failure =
                new ObjectOptimisticLockingFailureException(
                        AccountType.class,
                        productId
                );

        when(repository.saveAndFlush(product))
                .thenThrow(failure);

        ObjectOptimisticLockingFailureException exception =
                assertThrows(
                        ObjectOptimisticLockingFailureException.class,
                        () -> execute(UPDATED_NAME, null, 1L)
                );

        assertSame(failure, exception);

        // A competing update must not produce a
        // successful maintenance audit.
        verifyNoInteractions(auditPort);

        log.info("Persistence optimistic-lock conflict propagated");
    }

    /**
     * Executes a synthetic product maintenance request.
     */
    private AccountTypeResponse execute(
            String displayName,
            AccountTypeStatus status,
            Long expectedVersion
    ) {

        AccountTypeUpdateRequest request =
                new AccountTypeUpdateRequest(
                        displayName,
                        status,
                        REASON
                );

        return service.maintainAccountType(
                productId,
                request,
                expectedVersion,
                correlationId
        );
    }

    /**
     * Simulates Hibernate's version increment after a
     * successful product update.
     */
    private void stubSuccessfulPersistence() {

        when(repository.saveAndFlush(
                any(AccountType.class)
        )).thenAnswer(invocation -> {

            AccountType savedProduct =
                    invocation.getArgument(0);

            long nextVersion =
                    savedProduct.getVersion() + 1;

            // Simulate persistence-managed versioning
            // without introducing a public entity setter.
            ReflectionTestUtils.setField(
                    savedProduct,
                    "version",
                    nextVersion
            );

            return savedProduct;
        });
    }

    /**
     * Prepares a persisted retired product at version 2
     * using the actual domain retirement method.
     */
    private void prepareRetiredProduct() {

        product.retire(
                1L,
                Instant.parse("2026-12-02T10:00:00Z")
        );

        ReflectionTestUtils.setField(
                product,
                "version",
                2L
        );
    }

    /**
     * Captures the actual maintenance audit and verifies
     * that exactly one success event was requested.
     */
    private AccountTypeMaintainedAudit captureMaintenanceAudit() {

        ArgumentCaptor<AccountTypeMaintainedAudit> captor =
                ArgumentCaptor.forClass(
                        AccountTypeMaintainedAudit.class
                );

        verify(auditPort, times(1))
                .appendProductMaintenanceSuccess(
                        captor.capture()
                );

        return captor.getValue();
    }

    /**
     * Verifies that rejected maintenance commands do not
     * attempt product persistence or success auditing.
     */
    private void verifyNoSuccessfulWrites() {

        verify(repository, never())
                .saveAndFlush(any(AccountType.class));

        verifyNoInteractions(auditPort);
    }
}