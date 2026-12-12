package com.commercialbanking.bankingservice.domain.policy;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import com.commercialbanking.bankingservice.domain.policy
        .ProductServiceCompatibilityPolicy.ProductParent;

import com.commercialbanking.bankingservice.domain.policy
        .ProductServicePolicyException.Reason;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Verifies product-service parent validation before
 * any compatibility mapping can be mutated.
 *
 * Covers bank ownership, resource identity,
 * parent lifecycle and service scope.
 */
class ProductServiceCompatibilityPolicyTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID FOREIGN_BANK_ID =
            UUID.randomUUID();

    private static final UUID PRODUCT_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private final BankService service =
            mock(BankService.class);

    private final ProductServiceCompatibilityPolicy policy =
            new ProductServiceCompatibilityPolicy();

    @BeforeEach
    void setUp() {

        // Default to an active account-scoped service
        // owned by the authenticated bank.
        when(service.getId())
                .thenReturn(SERVICE_ID);

        when(service.getBankId())
                .thenReturn(BANK_ID);

        when(service.getScope())
                .thenReturn(BankServiceScope.ACCOUNT);

        when(service.getStatus())
                .thenReturn(BankServiceStatus.ACTIVE);
    }

    private ProductParent activeProduct() {

        return new ProductParent(
                PRODUCT_ID,
                BANK_ID,
                true
        );
    }

    private ProductParent retiredProduct() {

        return new ProductParent(
                PRODUCT_ID,
                BANK_ID,
                false
        );
    }

    /**
     * Reuse the same trusted identifiers for each
     * compatibility policy invocation.
     */
    private void validate(
            ProductParent product,
            BankService candidate,
            boolean supported
    ) {

        policy.validateCompatibility(
                BANK_ID,
                PRODUCT_ID,
                SERVICE_ID,
                product,
                candidate,
                supported
        );
    }

    /**
     * Verify the exact exception type and its
     * classification rather than accepting any
     * RuntimeException as a successful test.
     */
    private void assertRejected(
            Reason expected,
            Runnable operation
    ) {

        ProductServicePolicyException failure =
                assertThrowsExactly(
                        ProductServicePolicyException.class,
                        operation::run
                );

        assertEquals(
                expected,
                failure.getReason()
        );
    }

    /**
     * Both supported and unsupported decisions are
     * valid for active same-bank account resources.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAllowActiveSameBankParents(
            boolean supported
    ) {

        assertDoesNotThrow(
                () -> validate(
                        activeProduct(),
                        service,
                        supported
                )
        );
    }

    @Test
    void shouldRejectMissingProduct() {

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                () -> validate(
                        null,
                        service,
                        true
                )
        );

        // Do not evaluate foreign or unavailable
        // resource lifecycle information.
        verify(service, never()).getStatus();
    }

    @Test
    void shouldRejectMissingService() {

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                () -> validate(
                        activeProduct(),
                        null,
                        true
                )
        );
    }

    /**
     * FR-036:
     * A foreign-bank account product must never be
     * used in the current bank's compatibility mapping.
     */
    @Test
    void shouldRejectForeignBankProduct() {

        ProductParent foreignProduct =
                new ProductParent(
                        PRODUCT_ID,
                        FOREIGN_BANK_ID,
                        true
                );

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                () -> validate(
                        foreignProduct,
                        service,
                        true
                )
        );

        verify(service, never()).getScope();

        verify(service, never()).getStatus();
    }

    @Test
    void shouldRejectForeignBankService() {

        when(service.getBankId())
                .thenReturn(FOREIGN_BANK_ID);

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                () -> validate(
                        activeProduct(),
                        service,
                        true
                )
        );

        verify(service, never()).getScope();

        verify(service, never()).getStatus();
    }

    /**
     * Defence in depth:
     * A server-loaded product must match the
     * requested account product identity.
     */
    @Test
    void shouldRejectUnexpectedProductIdentity() {

        ProductParent unexpectedProduct =
                new ProductParent(
                        UUID.randomUUID(),
                        BANK_ID,
                        true
                );

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                () -> validate(
                        unexpectedProduct,
                        service,
                        true
                )
        );
    }

    @Test
    void shouldRejectUnexpectedServiceIdentity() {

        when(service.getId())
                .thenReturn(UUID.randomUUID());

        assertRejected(
                Reason.RESOURCE_NOT_FOUND,
                () -> validate(
                        activeProduct(),
                        service,
                        true
                )
        );
    }

    /**
     * Retired products cannot receive newly enabled
     * or restored compatibility.
     */
    @Test
    void shouldRejectEnablingForRetiredProduct() {

        assertRejected(
                Reason.INACTIVE_PARENT,
                () -> validate(
                        retiredProduct(),
                        service,
                        true
                )
        );
    }

    /**
     * Product compatibility must never bypass the
     * terminal retirement of a bank service.
     */
    @Test
    void shouldRejectEnablingForRetiredService() {

        when(service.getStatus())
                .thenReturn(BankServiceStatus.RETIRED);

        assertRejected(
                Reason.INACTIVE_PARENT,
                () -> validate(
                        activeProduct(),
                        service,
                        true
                )
        );
    }

    /**
     * Restrictive decisions can pass parent validation
     * even when an account product has been retired.
     *
     * Mapping existence and downstream invalidation
     * remain application-level responsibilities.
     */
    @Test
    void shouldPermitRestrictiveDecisionForRetiredProduct() {

        assertDoesNotThrow(
                () -> validate(
                        retiredProduct(),
                        service,
                        false
                )
        );
    }

    @Test
    void shouldPermitRestrictiveDecisionForRetiredService() {

        when(service.getStatus())
                .thenReturn(BankServiceStatus.RETIRED);

        assertDoesNotThrow(
                () -> validate(
                        activeProduct(),
                        service,
                        false
                )
        );
    }

    /**
     * Account product compatibility must not
     * configure COMPANY-scoped services.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRejectCompanyScopedService(
            boolean supported
    ) {

        when(service.getScope())
                .thenReturn(BankServiceScope.COMPANY);

        assertRejected(
                Reason.UNSUPPORTED_SCOPE,
                () -> validate(
                        activeProduct(),
                        service,
                        supported
                )
        );
    }

    /**
     * Unexpected persisted scope information
     * must fail closed.
     */
    @Test
    void shouldRejectMissingServiceScope() {

        when(service.getScope())
                .thenReturn(null);

        assertRejected(
                Reason.UNSUPPORTED_SCOPE,
                () -> validate(
                        activeProduct(),
                        service,
                        true
                )
        );
    }

    @Test
    void shouldRejectMissingServiceStatusWhenEnabling() {

        when(service.getStatus())
                .thenReturn(null);

        assertRejected(
                Reason.INACTIVE_PARENT,
                () -> validate(
                        activeProduct(),
                        service,
                        true
                )
        );
    }

    /**
     * Parent validation must never change the
     * existing bank service definition.
     */
    @Test
    void shouldNotMutateBankService() {

        validate(
                activeProduct(),
                service,
                true
        );

        verify(service, never())
                .updateDisplayName(anyString(), any());

        verify(service, never())
                .retire(any());
    }
}