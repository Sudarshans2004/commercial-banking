package com.commercialbanking.bankingservice.domain.policy;

import com.commercialbanking.bankingservice.domain.ProductService;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import static com.commercialbanking.bankingservice.domain.policy
        .ProductServiceMutationPolicy.Decision.*;

/**
 * Verifies conditional compatibility creation and updates.
 *
 * FR-037 - Prevent lost updates and unsafe overwrites.
 */
class ProductServiceMutationPolicyTest {

    private final ProductServiceMutationPolicy policy =
            new ProductServiceMutationPolicy();

    private final ProductService mapping =
            mock(ProductService.class);

    /**
     * First creation is permitted for an absent mapping.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAllowCreateWhenMappingIsAbsent(
            boolean supported
    ) {

        assertEquals(
                CREATE,
                policy.decide(
                        ProductServicePrecondition.forCreation(),
                        Optional.empty(),
                        supported
                )
        );
    }

    /**
     * Create-only requests must never overwrite
     * an existing compatibility decision.
     */
    @Test
    void shouldRejectCreateWhenMappingAlreadyExists() {

        assertThrowsExactly(
                ProductServicePreconditionFailedException.class,
                () -> policy.decide(
                        ProductServicePrecondition.forCreation(),
                        Optional.of(mapping),
                        true
                )
        );

        verify(mapping, never()).isSupported();
    }

    /**
     * Version-checked updates cannot silently create
     * an absent compatibility mapping.
     */
    @Test
    void shouldRejectUpdateWhenMappingIsAbsent() {

        assertThrowsExactly(
                ProductServicePreconditionFailedException.class,
                () -> policy.decide(
                        ProductServicePrecondition.forUpdate(1L),
                        Optional.empty(),
                        true
                )
        );
    }

    /**
     * Both withdrawal and restoration are recognized
     * as changes when the supplied version matches.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAllowChangedCompatibility(
            boolean currentSupported
    ) {

        when(mapping.getVersion())
                .thenReturn(2L);

        when(mapping.isSupported())
                .thenReturn(currentSupported);

        assertEquals(
                UPDATE,
                policy.decide(
                        ProductServicePrecondition.forUpdate(2L),
                        Optional.of(mapping),
                        !currentSupported
                )
        );
    }

    /**
     * Identical compatibility decisions require no
     * further mutation under the proposed PUT contract.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldPreserveUnchangedCompatibility(
            boolean supported
    ) {

        when(mapping.getVersion())
                .thenReturn(2L);

        when(mapping.isSupported())
                .thenReturn(supported);

        assertEquals(
                UNCHANGED,
                policy.decide(
                        ProductServicePrecondition.forUpdate(2L),
                        Optional.of(mapping),
                        supported
                )
        );

        verify(mapping, never())
                .updateSupported(anyBoolean(), any());
    }

    /**
     * Both older and unexpected future versions fail
     * before evaluating the requested supported state.
     */
    @ParameterizedTest
    @ValueSource(longs = {1L, 3L})
    void shouldRejectMismatchedVersion(
            long expectedVersion
    ) {

        when(mapping.getVersion())
                .thenReturn(2L);

        assertThrowsExactly(
                ProductServicePreconditionFailedException.class,
                () -> policy.decide(
                        ProductServicePrecondition.forUpdate(
                                expectedVersion
                        ),
                        Optional.of(mapping),
                        true
                )
        );

        // A stale request cannot bypass version
        // validation by submitting an unchanged value.
        verify(mapping, never()).isSupported();
    }

    /**
     * An invalid stored version is an internal
     * integrity failure, not a valid compatibility state.
     */
    @Test
    void shouldRejectMissingPersistedVersion() {

        when(mapping.getVersion())
                .thenReturn(null);

        assertThrowsExactly(
                IllegalStateException.class,
                () -> policy.decide(
                        ProductServicePrecondition.forUpdate(1L),
                        Optional.of(mapping),
                        true
                )
        );
    }

    @Test
    void shouldRejectInvalidPersistedVersion() {

        when(mapping.getVersion())
                .thenReturn(0L);

        assertThrowsExactly(
                IllegalStateException.class,
                () -> policy.decide(
                        ProductServicePrecondition.forUpdate(1L),
                        Optional.of(mapping),
                        true
                )
        );
    }

    /**
     * Validation must not perform the actual mutation.
     * The application service owns that responsibility.
     */
    @Test
    void shouldNotMutateExistingMapping() {

        when(mapping.getVersion())
                .thenReturn(1L);

        when(mapping.isSupported())
                .thenReturn(true);

        assertEquals(
                UPDATE,
                policy.decide(
                        ProductServicePrecondition.forUpdate(1L),
                        Optional.of(mapping),
                        false
                )
        );

        verify(mapping, never())
                .updateSupported(anyBoolean(), any());
    }

    @ParameterizedTest
    @ValueSource(longs = {-1L, 0L})
    void shouldRejectInvalidExpectedVersion(
            long expectedVersion
    ) {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> ProductServicePrecondition.forUpdate(
                        expectedVersion
                )
        );
    }

    @Test
    void shouldRejectConflictingPreconditionModes() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> new ProductServicePrecondition(
                        true,
                        1L
                )
        );
    }

    @Test
    void shouldRejectMissingExpectedVersion() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> new ProductServicePrecondition(
                        false,
                        null
                )
        );
    }

    @Test
    void shouldCreateValidCreationPrecondition() {

        var precondition =
                ProductServicePrecondition.forCreation();

        assertTrue(precondition.createOnly());

        assertNull(precondition.expectedVersion());
    }

    @Test
    void shouldCreateValidUpdatePrecondition() {

        var precondition =
                ProductServicePrecondition.forUpdate(2L);

        assertFalse(precondition.createOnly());

        assertEquals(
                2L,
                precondition.expectedVersion()
        );
    }
}