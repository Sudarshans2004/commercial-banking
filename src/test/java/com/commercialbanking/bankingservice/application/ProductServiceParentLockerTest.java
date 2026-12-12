package com.commercialbanking.bankingservice.application;

import com.commercialbanking.account.api.AccountProductLockFacade;
import com.commercialbanking.account.api.AccountProductLockFacade.LockedProduct;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;
import com.commercialbanking.bankingservice.domain.ProductService;

import com.commercialbanking.bankingservice.domain.policy.ProductServiceCompatibilityPolicy;
import com.commercialbanking.bankingservice.domain.policy.ProductServicePolicyException;
import com.commercialbanking.bankingservice.domain.policy.ProductServicePolicyException.Reason;

import com.commercialbanking.bankingservice.infrastructure.persistence.BankServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.ProductServiceRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Verifies compatibility parent locking order,
 * ownership validation and fail-closed behavior.
 *
 * Uses the real compatibility policy.
 * Repository operations are mocked.
 */
class ProductServiceParentLockerTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID PRODUCT_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private final AccountProductLockFacade productFacade =
            mock(AccountProductLockFacade.class);

    private final BankServiceRepository serviceRepository =
            mock(BankServiceRepository.class);

    private final ProductServiceRepository compatibilityRepository =
            mock(ProductServiceRepository.class);

    private final BankService service =
            mock(BankService.class);

    private final ProductService mapping =
            mock(ProductService.class);

    private final ProductServiceCompatibilityPolicy policy =
            new ProductServiceCompatibilityPolicy();

    private final ProductServiceParentLocker locker =
            new ProductServiceParentLocker(

                    productFacade,

                    serviceRepository,

                    compatibilityRepository,

                    policy
            );

    @BeforeEach
    void setUp() {

        when(service.getId())
                .thenReturn(SERVICE_ID);

        when(service.getBankId())
                .thenReturn(BANK_ID);

        when(service.getStatus())
                .thenReturn(BankServiceStatus.ACTIVE);

        when(service.getScope())
                .thenReturn(BankServiceScope.ACCOUNT);

        when(mapping.getBankId())
                .thenReturn(BANK_ID);

        when(mapping.getAccountTypeId())
                .thenReturn(PRODUCT_ID);

        when(mapping.getServiceId())
                .thenReturn(SERVICE_ID);
    }

    private void configureParents(boolean productActive) {

        when(productFacade.lockProduct(
                BANK_ID,
                PRODUCT_ID
        )).thenReturn(
                Optional.of(
                        new LockedProduct(
                                PRODUCT_ID,
                                BANK_ID,
                                productActive
                        )
                )
        );

        when(serviceRepository.lockByIdAndBankId(
                SERVICE_ID,
                BANK_ID
        )).thenReturn(Optional.of(service));
    }

    private Optional<ProductService> lock(
            boolean supported
    ) {

        return locker.lockAndValidate(

                BANK_ID,

                PRODUCT_ID,

                SERVICE_ID,

                supported
        );
    }

    private void assertRejected(
            Reason expected,
            Runnable operation
    ) {

        var failure = assertThrowsExactly(
                ProductServicePolicyException.class,
                operation::run
        );

        assertEquals(
                expected,
                failure.getReason()
        );
    }

    /**
     * All compatibility writers must acquire the
     * parent and mapping locks in the same order.
     */
    @Test
    void shouldAcquireLocksInExpectedOrder() {

        configureParents(true);

        when(compatibilityRepository.lockByPair(
                BANK_ID,
                PRODUCT_ID,
                SERVICE_ID
        )).thenReturn(Optional.of(mapping));

        assertSame(
                mapping,
                lock(true).orElseThrow()
        );

        var ordered = inOrder(

                productFacade,

                serviceRepository,

                compatibilityRepository
        );

        ordered.verify(productFacade)
                .lockProduct(
                        BANK_ID,
                        PRODUCT_ID
                );

        ordered.verify(serviceRepository)
                .lockByIdAndBankId(
                        SERVICE_ID,
                        BANK_ID
                );

        ordered.verify(compatibilityRepository)
                .lockByPair(
                        BANK_ID,
                        PRODUCT_ID,
                        SERVICE_ID
                );
    }

    /**
     * Missing mappings are permitted as lookup results.
     * The mutation policy determines whether creation
     * is authorized by the supplied precondition.
     */
    @Test
    void shouldReturnEmptyForAbsentCompatibility() {

        configureParents(true);

        when(compatibilityRepository.lockByPair(
                BANK_ID,
                PRODUCT_ID,
                SERVICE_ID
        )).thenReturn(Optional.empty());

        assertTrue(lock(true).isEmpty());
    }

    @Test
    void shouldRejectMissingProductBeforeServiceLookup() {

        when(productFacade.lockProduct(
                BANK_ID,
                PRODUCT_ID
        )).thenReturn(Optional.empty());

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                () -> lock(true)
        );

        verifyNoInteractions(
                serviceRepository,
                compatibilityRepository
        );
    }

    @Test
    void shouldRejectMissingServiceBeforeMappingLookup() {

        when(productFacade.lockProduct(
                BANK_ID,
                PRODUCT_ID
        )).thenReturn(
                Optional.of(
                        new LockedProduct(
                                PRODUCT_ID,
                                BANK_ID,
                                true
                        )
                )
        );

        when(serviceRepository.lockByIdAndBankId(
                SERVICE_ID,
                BANK_ID
        )).thenReturn(Optional.empty());

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                () -> lock(true)
        );

        verifyNoInteractions(compatibilityRepository);
    }

    /**
     * Real policy validation must reject a retired
     * account product before compatibility mutation.
     */
    @Test
    void shouldRejectEnablingForRetiredProduct() {

        configureParents(false);

        assertRejected(
                Reason.INACTIVE_PARENT,
                () -> lock(true)
        );

        verifyNoInteractions(compatibilityRepository);
    }

    @Test
    void shouldRejectEnablingForRetiredService() {

        configureParents(true);

        when(service.getStatus())
                .thenReturn(BankServiceStatus.RETIRED);

        assertRejected(
                Reason.INACTIVE_PARENT,
                () -> lock(true)
        );

        verifyNoInteractions(compatibilityRepository);
    }

    @Test
    void shouldRejectIncompatibleServiceScope() {

        configureParents(true);

        when(service.getScope())
                .thenReturn(BankServiceScope.COMPANY);

        assertRejected(
                Reason.UNSUPPORTED_SCOPE,
                () -> lock(true)
        );

        verifyNoInteractions(compatibilityRepository);
    }

    /**
     * Restrictive decisions may continue through
     * parent validation under the current policy.
     *
     * Downstream invalidation remains mandatory.
     */
    @Test
    void shouldPermitWithdrawalForRetiredProduct() {

        configureParents(false);

        when(compatibilityRepository.lockByPair(
                BANK_ID,
                PRODUCT_ID,
                SERVICE_ID
        )).thenReturn(Optional.of(mapping));

        assertSame(
                mapping,
                lock(false).orElseThrow()
        );
    }

    /**
     * Reject an unexpected mapping returned by
     * the repository rather than exposing or mutating it.
     */
    @Test
    void shouldRejectUnexpectedMappingBank() {

        configureParents(true);

        when(mapping.getBankId())
                .thenReturn(UUID.randomUUID());

        when(compatibilityRepository.lockByPair(
                BANK_ID,
                PRODUCT_ID,
                SERVICE_ID
        )).thenReturn(Optional.of(mapping));

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                () -> lock(true)
        );

        verify(mapping, never())
                .updateSupported(anyBoolean(), any());
    }

    @Test
    void shouldRejectUnexpectedMappingProduct() {

        configureParents(true);

        when(mapping.getAccountTypeId())
                .thenReturn(UUID.randomUUID());

        when(compatibilityRepository.lockByPair(
                BANK_ID,
                PRODUCT_ID,
                SERVICE_ID
        )).thenReturn(Optional.of(mapping));

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                () -> lock(true)
        );
    }

    @Test
    void shouldRejectUnexpectedMappingService() {

        configureParents(true);

        when(mapping.getServiceId())
                .thenReturn(UUID.randomUUID());

        when(compatibilityRepository.lockByPair(
                BANK_ID,
                PRODUCT_ID,
                SERVICE_ID
        )).thenReturn(Optional.of(mapping));

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                () -> lock(true)
        );
    }

    /**
     * Parent locking is preparatory only.
     * It must not create or modify compatibility.
     */
    @Test
    void shouldNotMutateCompatibility() {

        configureParents(true);

        when(compatibilityRepository.lockByPair(
                BANK_ID,
                PRODUCT_ID,
                SERVICE_ID
        )).thenReturn(Optional.of(mapping));

        lock(false);

        verify(compatibilityRepository, never())
                .saveAndFlush(any(ProductService.class));

        verify(mapping, never())
                .updateSupported(anyBoolean(), any());
    }
}