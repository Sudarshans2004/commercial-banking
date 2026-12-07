package com.commercialbanking.account.domain.policy;

import com.commercialbanking.account.domain.AccountType;
import com.commercialbanking.account.domain.AccountTypeStatus;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for account product maintenance policy.
 *
 * Verifies optimistic version validation and supported
 * lifecycle transitions independently of persistence,
 * authentication and HTTP request processing.
 *
 * Related requirements: FR-002 and BR-002.
 */
class AccountProductPolicyTest {

    private static final Logger log =
            LoggerFactory.getLogger(AccountProductPolicyTest.class);

    private final AccountProductPolicy policy =
            new AccountProductPolicy();

    /**
     * Verifies that an ACTIVE product can be retired
     * using its current persisted version.
     */
    @Test
    void allowsRetirementOfActiveProduct() {

        AccountType product =
                mockProduct(AccountTypeStatus.ACTIVE, 1L);

        assertDoesNotThrow(() ->
                policy.validateMaintenance(
                        product,
                        AccountTypeStatus.RETIRED,
                        1L
                )
        );

        log.info("Active product retirement policy verified");
    }

    /**
     * Verifies that metadata-only maintenance is allowed
     * without requesting a lifecycle status change.
     */
    @Test
    void allowsMetadataOnlyMaintenance() {

        AccountType product =
                mockProduct(AccountTypeStatus.ACTIVE, 1L);

        assertDoesNotThrow(() ->
                policy.validateMaintenance(product, null, 1L)
        );

        log.info("Metadata-only maintenance policy verified");
    }

    /**
     * Verifies that requesting an existing RETIRED status
     * does not require an additional lifecycle transition.
     */
    @Test
    void allowsUnchangedRetiredStatus() {

        AccountType product =
                mockProduct(AccountTypeStatus.RETIRED, 2L);

        assertDoesNotThrow(() ->
                policy.validateMaintenance(
                        product,
                        AccountTypeStatus.RETIRED,
                        2L
                )
        );

        log.info("Unchanged retirement status verified");
    }

    /**
     * Verifies that unsupported product reactivation
     * requests are rejected.
     */
    @Test
    void rejectsUnsupportedProductReactivation() {

        AccountType product =
                mockProduct(AccountTypeStatus.RETIRED, 2L);

        assertThrows(
                AccountProductTransitionException.class,
                () -> policy.validateMaintenance(
                        product,
                        AccountTypeStatus.ACTIVE,
                        2L
                )
        );

        log.info("Unsupported product reactivation correctly rejected");
    }

    /**
     * Verifies that a stale expected version is rejected
     * before the lifecycle transition is evaluated.
     */
    @Test
    void rejectsStaleExpectedVersion() {

        AccountType product = mock(AccountType.class);

        when(product.getVersion()).thenReturn(2L);

        assertThrows(
                OptimisticLockException.class,
                () -> policy.validateMaintenance(
                        product,
                        AccountTypeStatus.RETIRED,
                        1L
                )
        );

        // Confirm that version rejection occurs before
        // reading or evaluating the product status.
        verify(product, never()).getStatus();

        log.info("Stale account product version correctly rejected");
    }

    /**
     * Verifies that maintenance requires a valid
     * expected version.
     */
    @Test
    void rejectsMissingExpectedVersion() {

        AccountType product = mock(AccountType.class);

        assertThrows(
                IllegalArgumentException.class,
                () -> policy.validateMaintenance(
                        product,
                        AccountTypeStatus.RETIRED,
                        null
                )
        );

        log.info("Missing expected product version correctly rejected");
    }

    /**
     * Verifies that a product that has not yet been
     * persisted cannot undergo maintenance.
     */
    @Test
    void rejectsUnpersistedProductMaintenance() {

        AccountType product = mock(AccountType.class);

        when(product.getVersion()).thenReturn(null);

        assertThrows(
                IllegalStateException.class,
                () -> policy.validateMaintenance(
                        product,
                        AccountTypeStatus.RETIRED,
                        1L
                )
        );

        log.info("Unpersisted product maintenance correctly rejected");
    }

    /**
     * Creates a simulated persisted account product
     * for isolated domain policy testing.
     *
     * No database writes or actual lifecycle mutations
     * are performed by this helper.
     *
     * @param status simulated persisted product status
     * @param version simulated persisted product version
     * @return mocked account product
     */
    private AccountType mockProduct(
            AccountTypeStatus status,
            Long version
    ) {

        AccountType product = mock(AccountType.class);

        when(product.getStatus()).thenReturn(status);
        when(product.getVersion()).thenReturn(version);

        return product;
    }
}