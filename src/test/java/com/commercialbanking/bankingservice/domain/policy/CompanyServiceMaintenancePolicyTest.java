package com.commercialbanking.bankingservice.domain.policy;

import com.commercialbanking.bankingservice.application.CompanyServiceNoChangeException;
import com.commercialbanking.bankingservice.domain.CompanyService;
import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CompanyServiceMaintenancePolicyTest {

    private final CompanyServiceMaintenancePolicy policy =
            new CompanyServiceMaintenancePolicy();

    private CompanyService current;

    @BeforeEach
    void setUp() {

        current = mock(CompanyService.class);

        when(current.getVersion()).thenReturn(2L);

        when(current.getEpoch()).thenReturn(2L);

        when(current.getStatus())
                .thenReturn(CompanyServiceStatus.ENABLED);
    }

    @Test
    void shouldAllowSuspension() {

        assertDoesNotThrow(() -> policy.validateTransition(
                current,
                CompanyServiceStatus.SUSPENDED,
                2L
        ));
    }

    @Test
    void shouldAllowRestoration() {

        when(current.getStatus())
                .thenReturn(CompanyServiceStatus.SUSPENDED);

        assertDoesNotThrow(() -> policy.validateTransition(
                current,
                CompanyServiceStatus.ENABLED,
                2L
        ));
    }

    /**
     * Repeating the current status must not
     * result in another successful mutation.
     */
    @ParameterizedTest
    @EnumSource(CompanyServiceStatus.class)
    void shouldRejectUnchangedStatus(
            CompanyServiceStatus status
    ) {

        when(current.getStatus()).thenReturn(status);

        assertThrowsExactly(
                CompanyServiceNoChangeException.class,
                () -> policy.validateTransition(
                        current,
                        status,
                        2L
                )
        );
    }

    @ParameterizedTest
    @ValueSource(longs = {1L, 3L})
    void shouldRejectStaleVersion(long expectedVersion) {

        assertThrowsExactly(
                OptimisticLockException.class,
                () -> policy.validateTransition(
                        current,
                        CompanyServiceStatus.SUSPENDED,
                        expectedVersion
                )
        );
    }

    /**
     * A stale request must fail before no-change validation.
     */
    @Test
    void shouldCheckVersionBeforeLifecycle() {

        assertThrowsExactly(
                OptimisticLockException.class,
                () -> policy.validateTransition(
                        current,
                        CompanyServiceStatus.ENABLED,
                        1L
                )
        );
    }

    @ParameterizedTest
    @ValueSource(longs = {-1L, 0L})
    void shouldRejectInvalidExpectedVersion(long version) {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> policy.validateTransition(
                        current,
                        CompanyServiceStatus.SUSPENDED,
                        version
                )
        );
    }

    @Test
    void shouldRejectMissingPersistedVersion() {

        when(current.getVersion()).thenReturn(null);

        assertThrowsExactly(
                IllegalStateException.class,
                () -> policy.validateTransition(
                        current,
                        CompanyServiceStatus.SUSPENDED,
                        2L
                )
        );
    }

    @Test
    void shouldRejectInvalidPersistedVersion() {

        when(current.getVersion()).thenReturn(0L);

        assertThrowsExactly(
                IllegalStateException.class,
                () -> policy.validateTransition(
                        current,
                        CompanyServiceStatus.SUSPENDED,
                        2L
                )
        );
    }

    @Test
    void shouldRejectInvalidPersistedEpoch() {

        when(current.getEpoch()).thenReturn(0L);

        assertThrowsExactly(
                IllegalStateException.class,
                () -> policy.validateTransition(
                        current,
                        CompanyServiceStatus.SUSPENDED,
                        2L
                )
        );
    }

    @Test
    void shouldRejectMissingPersistedStatus() {

        when(current.getStatus()).thenReturn(null);

        assertThrowsExactly(
                IllegalStateException.class,
                () -> policy.validateTransition(
                        current,
                        CompanyServiceStatus.SUSPENDED,
                        2L
                )
        );
    }

    @Test
    void shouldRejectMissingRequestedStatus() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> policy.validateTransition(
                        current,
                        null,
                        2L
                )
        );
    }

    @Test
    void shouldRejectMissingProvisioning() {

        assertThrowsExactly(
                NullPointerException.class,
                () -> policy.validateTransition(
                        null,
                        CompanyServiceStatus.SUSPENDED,
                        2L
                )
        );
    }
}