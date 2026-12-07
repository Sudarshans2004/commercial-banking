package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.AccountType;
import com.commercialbanking.account.domain.AccountTypeFamily;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.infrastructure.persistence.AccountTypeRepository;
import com.commercialbanking.account.web.dto.AccountTypeCreateRequest;
import com.commercialbanking.account.web.dto.AccountTypeResponse;

import com.commercialbanking.audit.api.AccountTypeCreatedAudit;
import com.commercialbanking.audit.api.AuditPort;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.common.idempotency.*;

import org.hibernate.exception.ConstraintViolationException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.AdditionalMatchers.aryEq;

/**
 * Unit tests for bank-owned account product creation.
 *
 * Uses the real product creation and idempotency services
 * with mocked authorization and persistence dependencies.
 *
 * Verifies scoped creation, authorized replay, duplicate
 * detection and propagation of mandatory write failures.
 *
 * Related requirements:
 * FR-002, FR-036, FR-038 and FR-041.
 */
class AccountTypeCreationServiceTest {

    private static final Logger log =
            LoggerFactory.getLogger(
                    AccountTypeCreationServiceTest.class
            );

    private static final String KEY =
            "synthetic-product-create-key";

    private static final String ROUTE =
            "POST /api/v1/bank/account-types";

    private static final Instant NOW =
            Instant.parse("2026-12-04T10:00:00Z");

    private final UUID bankId = UUID.randomUUID();

    private final UUID adminId = UUID.randomUUID();

    private final UUID correlationId = UUID.randomUUID();

    private final BankActor actor =
            new BankActor(bankId, adminId);

    private final CommandScope scope =
            new CommandScope(
                    bankId,
                    null,
                    actor.actorRef(),
                    ROUTE
            );

    private final byte[] keyDigest =
            CommandDigests.keyDigest(KEY);

    private final AccountTypeRepository repository =
            mock(AccountTypeRepository.class);

    private final BankScopePolicy bankScopePolicy =
            mock(BankScopePolicy.class);

    private final BankActorWriteAuthority writeAuthority =
            mock(BankActorWriteAuthority.class);

    private final AuditPort auditPort =
            mock(AuditPort.class);

    private final CommandReceiptRepository receiptRepository =
            mock(CommandReceiptRepository.class);

    private final CommandTransactionLock transactionLock =
            mock(CommandTransactionLock.class);

    // Use the actual idempotency implementation so its
    // authorization and replay callbacks are exercised.
    private final IdempotencyService idempotencyService =
            new IdempotencyService(
                    receiptRepository,
                    transactionLock
            );

    private final AccountTypeCreationService service =
            new AccountTypeCreationService(
                    repository,
                    bankScopePolicy,
                    writeAuthority,
                    auditPort,
                    idempotencyService
            );

    /**
     * Establishes an authenticated synthetic administrator
     * and an initially unused command key.
     */
    @BeforeEach
    void setUp() {

        when(bankScopePolicy.resolveActor())
                .thenReturn(actor);

        when(transactionLock.currentTime())
                .thenReturn(NOW);

        when(receiptRepository.findByScopeAndKey(
                eq(scope),
                aryEq(keyDigest)
        )).thenReturn(Optional.empty());
    }

    /**
     * Verifies normalized product creation, bank ownership,
     * persisted version, success audit and command receipt.
     */
    @Test
    void createsNormalizedProductWithAuditAndReceipt() {

        stubSuccessfulPersistence();

        AccountTypeCreateRequest request =
                new AccountTypeCreateRequest(
                        " COMM_DDA ",
                        AccountTypeFamily.DDA,
                        " Commercial Checking ",
                        false,
                        "Create product catalog"
                );

        AccountTypeResponse response =
                service.createAccountType(
                        request,
                        KEY,
                        correlationId
                );

        assertNotNull(response.id());
        assertEquals("COMM_DDA", response.productCode());

        assertEquals(
                "Commercial Checking",
                response.displayName()
        );

        assertEquals(
                AccountTypeFamily.DDA,
                response.family()
        );

        assertEquals(
                AccountTypeStatus.ACTIVE,
                response.status()
        );

        assertFalse(response.interestBearing());
        assertEquals(1L, response.version());

        ArgumentCaptor<AccountType> productCaptor =
                ArgumentCaptor.forClass(AccountType.class);

        ArgumentCaptor<AccountTypeCreatedAudit> auditCaptor =
                ArgumentCaptor.forClass(
                        AccountTypeCreatedAudit.class
                );

        ArgumentCaptor<CommandReceipt> receiptCaptor =
                ArgumentCaptor.forClass(CommandReceipt.class);

        // Capture all three writes and verify their ordering.
        var order = inOrder(
                repository,
                auditPort,
                receiptRepository
        );

        order.verify(repository)
                .saveAndFlush(productCaptor.capture());

        order.verify(auditPort)
                .appendSuccess(auditCaptor.capture());

        order.verify(receiptRepository)
                .insert(receiptCaptor.capture());

        AccountType product = productCaptor.getValue();

        AccountTypeCreatedAudit audit =
                auditCaptor.getValue();

        CommandReceipt receipt =
                receiptCaptor.getValue();

        // All persisted records must share the same
        // authorized bank and original resource identity.
        assertEquals(bankId, product.getBankId());

        assertEquals(
                actor.actorRef(),
                product.getCreatedBy()
        );

        assertEquals(bankId, audit.bankId());
        assertEquals(response.id(), audit.productId());
        assertEquals(correlationId, audit.correlationId());
        assertEquals(actor.actorRef(), audit.actorRef());
        assertEquals("Create product catalog", audit.reason());
        assertEquals(response.productCode(), audit.productCode());
        assertEquals("DDA", audit.family());
        assertEquals(response.displayName(), audit.displayName());
        assertFalse(audit.interestBearing());
        assertEquals(1L, audit.version());

        assertEquals(bankId, receipt.getBankId());
        assertNull(receipt.getCompanyId());

        assertEquals(
                actor.actorRef(),
                receipt.getActorRef()
        );

        assertEquals(ROUTE, receipt.getRoute());

        assertEquals(
                response.id().toString(),
                receipt.getResultRef()
        );

        assertEquals(201, receipt.getResponseStatus());

        assertArrayEquals(
                keyDigest,
                receipt.getKeyDigest()
        );

        assertTrue(receipt.matchesBody(
                AccountTypeCreateCommand
                        .from(request)
                        .bodyDigest()
        ));

        verify(writeAuthority, times(2))
                .requireCurrentAuthority(actor);

        log.info(
                "Product creation, success audit "
                        + "and command receipt verified"
        );
    }

    /**
     * Verifies that an identical authorized retry returns
     * the original product without repeating its mutation.
     */
    @Test
    void replaysExistingProductWithoutCreatingAnother() {

        AccountType existingProduct = persistedProduct();

        stubExistingReceipt(
                existingProduct.getId(),
                originalRequest()
        );

        when(repository.findByIdAndBankId(
                existingProduct.getId(),
                bankId
        )).thenReturn(Optional.of(existingProduct));

        AccountTypeResponse response = execute();

        assertEquals(
                existingProduct.getId(),
                response.id()
        );

        // Replay must bypass duplicate checks because
        // the original product already exists.
        verify(repository, never())
                .existsByBankIdAndProductCode(
                        any(UUID.class),
                        anyString()
                );

        verify(repository, never())
                .existsByNormalizedDisplayName(
                        any(UUID.class),
                        anyString()
                );

        verify(repository, never())
                .saveAndFlush(any(AccountType.class));

        verifyNoInteractions(auditPort);

        verify(receiptRepository, never())
                .insert(any(CommandReceipt.class));

        verify(writeAuthority, times(2))
                .requireCurrentAuthority(actor);

        log.info("Original product replay verified");
    }

    /**
     * Verifies that changing the request body while using
     * an existing key prevents another business operation.
     */
    @Test
    void rejectsChangedBodyWithSameKey() {

        stubExistingReceipt(
                UUID.randomUUID(),
                originalRequest()
        );

        AccountTypeCreateRequest changedRequest =
                new AccountTypeCreateRequest(
                        "COMM_DDA",
                        AccountTypeFamily.DDA,
                        "Different Checking Product",
                        false,
                        "Create product catalog"
                );

        assertThrows(
                IdempotencyConflictException.class,
                () -> service.createAccountType(
                        changedRequest,
                        KEY,
                        correlationId
                )
        );

        verifyNoInteractions(repository, auditPort);

        verify(receiptRepository, never())
                .insert(any(CommandReceipt.class));

        log.info("Changed product command rejected");
    }

    /**
     * Verifies that duplicate product codes are rejected
     * within the authenticated bank's catalog.
     */
    @Test
    void rejectsDuplicateProductCode() {

        when(repository.existsByBankIdAndProductCode(
                bankId,
                "COMM_DDA"
        )).thenReturn(true);

        assertThrows(
                DuplicateAccountTypeException.class,
                this::execute
        );

        verify(repository, never())
                .saveAndFlush(any(AccountType.class));

        verifyNoInteractions(auditPort);

        verify(receiptRepository, never())
                .insert(any(CommandReceipt.class));

        log.info("Duplicate product code rejected");
    }

    /**
     * Verifies duplicate display-name detection within
     * the authorized bank.
     *
     * Actual case-insensitive database comparison is
     * verified separately in PostgreSQL integration tests.
     */
    @Test
    void rejectsDuplicateDisplayName() {

        when(repository.existsByNormalizedDisplayName(
                bankId,
                "Commercial Checking"
        )).thenReturn(true);

        assertThrows(
                DuplicateAccountTypeException.class,
                this::execute
        );

        verify(repository, never())
                .saveAndFlush(any(AccountType.class));

        verifyNoInteractions(auditPort);

        verify(receiptRepository, never())
                .insert(any(CommandReceipt.class));

        log.info("Duplicate product display name rejected");
    }

    /**
     * Verifies that callers without resolved Bank Admin
     * authority cannot access product or receipt data.
     */
    @Test
    void rejectsUnauthorizedActor() {

        when(bankScopePolicy.resolveActor())
                .thenThrow(
                        new UnauthorizedBankAdminException(
                                "Bank Admin access required"
                        )
                );

        assertThrows(
                UnauthorizedBankAdminException.class,
                this::execute
        );

        verifyNoInteractions(
                repository,
                writeAuthority,
                auditPort,
                transactionLock,
                receiptRepository
        );

        log.info("Unauthorized product creation rejected");
    }

    /**
     * Verifies that authorization failure after acquiring
     * the command lock prevents access to receipt data.
     *
     * This simulates failed authority revalidation;
     * actual row-lock behavior requires PostgreSQL tests.
     */
    @Test
    void rejectsFailedAuthorityRevalidation() {

        doNothing()
                .doThrow(
                        new UnauthorizedBankAdminException(
                                "Current Bank Admin authority required"
                        )
                )
                .when(writeAuthority)
                .requireCurrentAuthority(actor);

        assertThrows(
                UnauthorizedBankAdminException.class,
                this::execute
        );

        verify(transactionLock)
                .acquire(eq(scope), aryEq(keyDigest));

        verifyNoInteractions(
                repository,
                auditPort,
                receiptRepository
        );

        log.info("Failed authority revalidation rejected");
    }

    /**
     * Verifies that a retained resource ID cannot bypass
     * bank ownership during command replay.
     */
    @Test
    void rejectsMissingOrForeignBankReplayProduct() {

        UUID unavailableProductId = UUID.randomUUID();

        stubExistingReceipt(
                unavailableProductId,
                originalRequest()
        );

        // A scoped lookup cannot distinguish a missing
        // product from one belonging to another bank.
        when(repository.findByIdAndBankId(
                unavailableProductId,
                bankId
        )).thenReturn(Optional.empty());

        assertThrows(
                AccountTypeNotFoundException.class,
                this::execute
        );

        verify(repository).findByIdAndBankId(
                unavailableProductId,
                bankId
        );

        verify(repository, never())
                .saveAndFlush(any(AccountType.class));

        verifyNoInteractions(auditPort);

        verify(receiptRepository, never())
                .insert(any(CommandReceipt.class));

        log.info("Unavailable scoped replay result concealed");
    }

    /**
     * Verifies that mandatory audit failure prevents
     * creation of a successful command receipt.
     *
     * This test proves exception propagation, not physical
     * database rollback.
     */
    @Test
    void doesNotStoreReceiptWhenAuditFails() {

        stubSuccessfulPersistence();

        doThrow(new IllegalStateException(
                "Synthetic audit failure"
        )).when(auditPort)
                .appendSuccess(
                        any(AccountTypeCreatedAudit.class)
                );

        assertThrows(
                IllegalStateException.class,
                this::execute
        );

        verify(repository)
                .saveAndFlush(any(AccountType.class));

        verify(receiptRepository, never())
                .insert(any(CommandReceipt.class));

        log.info("Mandatory audit failure propagated");
    }

    /**
     * Verifies that receipt insertion failure is propagated
     * instead of returning a successful product response.
     */
    @Test
    void propagatesReceiptPersistenceFailure() {

        stubSuccessfulPersistence();

        doThrow(new DataIntegrityViolationException(
                "Synthetic receipt persistence failure"
        )).when(receiptRepository)
                .insert(any(CommandReceipt.class));

        assertThrows(
                DataIntegrityViolationException.class,
                this::execute
        );

        verify(auditPort)
                .appendSuccess(
                        any(AccountTypeCreatedAudit.class)
                );

        verify(repository, never())
                .findByIdAndBankId(
                        any(UUID.class),
                        any(UUID.class)
                );

        log.info("Mandatory receipt failure propagated");
    }

    /**
     * Verifies that incomplete creation requests cannot
     * reach product persistence or idempotency execution.
     */
    @Test
    void rejectsMissingInterestBearingAttribute() {

        AccountTypeCreateRequest invalidRequest =
                new AccountTypeCreateRequest(
                        "COMM_DDA",
                        AccountTypeFamily.DDA,
                        "Commercial Checking",
                        null,
                        "Create product catalog"
                );

        assertThrows(
                NullPointerException.class,
                () -> service.createAccountType(
                        invalidRequest,
                        KEY,
                        correlationId
                )
        );

        verifyNoInteractions(
                repository,
                auditPort,
                receiptRepository,
                transactionLock,
                writeAuthority
        );

        log.info("Incomplete creation command rejected");
    }

    /**
     * Verifies safe translation of a database-level
     * uniqueness violation caused by competing inserts.
     */
    @Test
    void translatesKnownDatabaseDuplicateCode() {

        ConstraintViolationException violation =
                mock(ConstraintViolationException.class);

        when(violation.getSQLState())
                .thenReturn("23505");

        when(violation.getConstraintName())
                .thenReturn("uq_account_type_code");

        DataIntegrityViolationException persistenceFailure =
                new DataIntegrityViolationException(
                        "Synthetic duplicate constraint",
                        violation
                );

        when(repository.saveAndFlush(
                any(AccountType.class)
        )).thenThrow(persistenceFailure);

        DuplicateAccountTypeException exception =
                assertThrows(
                        DuplicateAccountTypeException.class,
                        this::execute
                );

        assertEquals(
                "Product code already exists",
                exception.getMessage()
        );

        verifyNoInteractions(auditPort);

        verify(receiptRepository, never())
                .insert(any(CommandReceipt.class));

        log.info("Known product constraint translated");
    }

    /**
     * Verifies that unrelated database integrity failures
     * are not incorrectly classified as duplicate products.
     */
    @Test
    void preservesUnknownDatabaseIntegrityFailure() {

        DataIntegrityViolationException persistenceFailure =
                new DataIntegrityViolationException(
                        "Synthetic unrelated integrity failure"
                );

        when(repository.saveAndFlush(
                any(AccountType.class)
        )).thenThrow(persistenceFailure);

        DataIntegrityViolationException exception =
                assertThrows(
                        DataIntegrityViolationException.class,
                        this::execute
                );

        assertSame(persistenceFailure, exception);

        verifyNoInteractions(auditPort);

        verify(receiptRepository, never())
                .insert(any(CommandReceipt.class));

        log.info("Unrelated database failure preserved");
    }

    /**
     * Executes the original synthetic creation request.
     */
    private AccountTypeResponse execute() {

        return service.createAccountType(
                originalRequest(),
                KEY,
                correlationId
        );
    }

    /**
     * Creates a valid product creation request.
     */
    private AccountTypeCreateRequest originalRequest() {

        return new AccountTypeCreateRequest(
                "COMM_DDA",
                AccountTypeFamily.DDA,
                "Commercial Checking",
                false,
                "Create product catalog"
        );
    }

    /**
     * Simulates successful JPA persistence.
     *
     * Assigns the initial version that would normally be
     * established during the entity persistence lifecycle.
     * The saved entity is then available for scoped lookup.
     */
    private void stubSuccessfulPersistence() {

        when(repository.saveAndFlush(
                any(AccountType.class)
        )).thenAnswer(invocation -> {

            AccountType product =
                    invocation.getArgument(0);

            // Simulate the persisted version without
            // adding a public version setter to the entity.
            ReflectionTestUtils.setField(
                    product,
                    "version",
                    1L
            );

            when(repository.findByIdAndBankId(
                    product.getId(),
                    bankId
            )).thenReturn(Optional.of(product));

            return product;
        });
    }

    /**
     * Constructs a synthetic persisted product for
     * authorized command replay tests.
     */
    private AccountType persistedProduct() {

        AccountType product = AccountType.create(
                UUID.randomUUID(),
                bankId,
                "COMM_DDA",
                AccountTypeFamily.DDA,
                "Commercial Checking",
                false,
                actor.actorRef(),
                NOW.minusSeconds(60)
        );

        ReflectionTestUtils.setField(
                product,
                "version",
                1L
        );

        return product;
    }

    /**
     * Prepares an existing successful command receipt.
     *
     * Constructs the receipt before Mockito stubbing
     * to avoid nested-stubbing errors.
     */
    private void stubExistingReceipt(
            UUID productId,
            AccountTypeCreateRequest request
    ) {

        byte[] bodyDigest =
                AccountTypeCreateCommand
                        .from(request)
                        .bodyDigest();

        CommandReceipt receipt = CommandReceipt.success(
                UUID.randomUUID(),
                scope,
                keyDigest,
                bodyDigest,
                productId.toString(),
                201,
                NOW.minusSeconds(60)
        );

        when(receiptRepository.findByScopeAndKey(
                eq(scope),
                aryEq(keyDigest)
        )).thenReturn(Optional.of(receipt));
    }
}