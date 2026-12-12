package com.commercialbanking.bankingservice.domain.policy;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Verifies lifecycle and concurrency validation
 * before any bank service mutation.
 *
 * Requirements:
 * FR-007 - Bank service catalog lifecycle.
 * FR-037 - Concurrent update protection.
 * FR-038 - Audit integrity.
 */
class BankServiceMaintenancePolicyTest {

    private final BankService service =
            mock(BankService.class);

    private final BankServiceMaintenancePolicy policy =
            new BankServiceMaintenancePolicy();

    @BeforeEach
    void setUp() {

        // Simulate an existing persisted service.
        when(service.getVersion()).thenReturn(2L);

        when(service.getStatus())
                .thenReturn(BankServiceStatus.ACTIVE);

        when(service.getDisplayName())
                .thenReturn("Account Statements");
    }

    /**
     * An active service may receive a new display name
     * when the submitted resource version is current.
     */
    @Test
    void shouldAllowActiveServiceRename() {

        assertDoesNotThrow(
                () -> policy.validateMaintenance(
                        service,
                        "Monthly Statements",
                        null,
                        2L
                )
        );

        // Validation must not mutate the entity.
        verify(service, never())
                .updateDisplayName(anyString(), any());

        verify(service, never())
                .retire(any());
    }

    /**
     * An active service may transition to RETIRED.
     */
    @Test
    void shouldAllowActiveServiceRetirement() {

        assertDoesNotThrow(
                () -> policy.validateMaintenance(
                        service,
                        null,
                        BankServiceStatus.RETIRED,
                        2L
                )
        );

        // The policy validates but does not perform retirement.
        verify(service, never())
                .retire(any());
    }

    /**
     * A display name change and retirement may be
     * requested within the same maintenance operation.
     */
    @Test
    void shouldAllowCombinedRenameAndRetirement() {

        assertDoesNotThrow(
                () -> policy.validateMaintenance(
                        service,
                        "Legacy Statements",
                        BankServiceStatus.RETIRED,
                        2L
                )
        );
    }

    /**
     * A stale version must be rejected before
     * evaluating the requested lifecycle transition.
     */
    @Test
    void shouldRejectStaleVersion() {

        assertThrows(
                OptimisticLockException.class,
                () -> policy.validateMaintenance(
                        service,
                        "Monthly Statements",
                        null,
                        1L
                )
        );

        // Version validation takes precedence over
        // lifecycle and metadata validation.
        verify(service, never()).getStatus();
    }

    /**
     * A future version is also invalid because
     * it does not match the persisted resource version.
     */
    @Test
    void shouldRejectUnexpectedFutureVersion() {

        assertThrows(
                OptimisticLockException.class,
                () -> policy.validateMaintenance(
                        service,
                        null,
                        BankServiceStatus.RETIRED,
                        3L
                )
        );
    }

    /**
     * Retired service definitions cannot be renamed
     * under the current terminal lifecycle policy.
     */
    @Test
    void shouldRejectRetiredServiceRename() {

        when(service.getStatus())
                .thenReturn(BankServiceStatus.RETIRED);

        assertThrows(
                BankServiceTransitionException.class,
                () -> policy.validateMaintenance(
                        service,
                        "Renamed Retired Service",
                        null,
                        2L
                )
        );
    }

    /**
     * Retirement is terminal.
     * A retired service cannot return to ACTIVE.
     */
    @Test
    void shouldRejectRetiredServiceReactivation() {

        when(service.getStatus())
                .thenReturn(BankServiceStatus.RETIRED);

        assertThrows(
                BankServiceTransitionException.class,
                () -> policy.validateMaintenance(
                        service,
                        null,
                        BankServiceStatus.ACTIVE,
                        2L
                )
        );
    }

    /**
     * Repeated retirement must not generate another
     * successful lifecycle mutation.
     */
    @Test
    void shouldRejectRepeatedRetirement() {

        when(service.getStatus())
                .thenReturn(BankServiceStatus.RETIRED);

        assertThrows(
                BankServiceTransitionException.class,
                () -> policy.validateMaintenance(
                        service,
                        null,
                        BankServiceStatus.RETIRED,
                        2L
                )
        );
    }

    /**
     * An unchanged display name must produce the exact
     * business exception mapped to HTTP 422.
     *
     * Using assertThrowsExactly prevents a generic
     * IllegalArgumentException from satisfying this test.
     */
    @Test
    void shouldRejectUnchangedDisplayName() {

        assertThrowsExactly(
                BankServiceNoChangeException.class,
                () -> policy.validateMaintenance(
                        service,
                        "Account Statements",
                        null,
                        2L
                )
        );

        // A rejected no-op request must not mutate the entity.
        verify(service, never())
                .updateDisplayName(anyString(), any());

        verify(service, never())
                .retire(any());
    }

    /**
     * Submitting the existing ACTIVE status without
     * changing any metadata is also a no-op request.
     */
    @Test
    void shouldRejectUnchangedStatus() {

        assertThrowsExactly(
                BankServiceNoChangeException.class,
                () -> policy.validateMaintenance(
                        service,
                        null,
                        BankServiceStatus.ACTIVE,
                        2L
                )
        );

        verify(service, never())
                .updateDisplayName(anyString(), any());

        verify(service, never())
                .retire(any());
    }

    /**
     * An unchanged lifecycle status is acceptable
     * when a valid metadata change is requested.
     */
    @Test
    void shouldAllowRenameWithUnchangedActiveStatus() {

        assertDoesNotThrow(
                () -> policy.validateMaintenance(
                        service,
                        "Monthly Statements",
                        BankServiceStatus.ACTIVE,
                        2L
                )
        );
    }

    /**
     * Zero and negative expected versions represent
     * invalid internal method arguments.
     *
     * They must produce IllegalArgumentException,
     * not BankServiceNoChangeException.
     */
    @ParameterizedTest
    @ValueSource(longs = {-1L, 0L})
    void shouldRejectInvalidExpectedVersion(
            long expectedVersion
    ) {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> policy.validateMaintenance(
                        service,
                        "Monthly Statements",
                        null,
                        expectedVersion
                )
        );

        // Reject the invalid argument before accessing
        // the persisted resource state.
        verify(service, never()).getVersion();
    }

    /**
     * A service without a persisted resource version
     * cannot participate in versioned maintenance.
     */
    @Test
    void shouldRejectUnpersistedService() {

        when(service.getVersion())
                .thenReturn(null);

        assertThrows(
                IllegalStateException.class,
                () -> policy.validateMaintenance(
                        service,
                        "Monthly Statements",
                        null,
                        2L
                )
        );
    }
}