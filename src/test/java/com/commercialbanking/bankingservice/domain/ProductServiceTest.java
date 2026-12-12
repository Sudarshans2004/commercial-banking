package com.commercialbanking.bankingservice.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies local product-service compatibility
 * domain behavior independently of persistence.
 *
 * Parent validation, transaction behavior and actual
 * Hibernate version advancement are tested separately.
 */
class ProductServiceTest {

    private static final UUID ID =
            UUID.randomUUID();

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID ACCOUNT_TYPE_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final String ACTOR =
            "bank-admin:" + UUID.randomUUID();

    private static final Instant CREATED_AT =
            Instant.parse("2026-12-10T10:00:00Z");

    private ProductService create(boolean supported) {

        return ProductService.create(
                ID,
                BANK_ID,
                ACCOUNT_TYPE_ID,
                SERVICE_ID,
                supported,
                ACTOR,
                CREATED_AT
        );
    }

    /**
     * Verify explicit creation of both supported
     * and unsupported compatibility decisions.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCreateCompatibility(boolean supported) {

        ProductService compatibility =
                create(supported);

        assertEquals(ID, compatibility.getId());

        assertEquals(
                BANK_ID,
                compatibility.getBankId()
        );

        assertEquals(
                ACCOUNT_TYPE_ID,
                compatibility.getAccountTypeId()
        );

        assertEquals(
                SERVICE_ID,
                compatibility.getServiceId()
        );

        assertEquals(
                supported,
                compatibility.isSupported()
        );

        assertEquals(
                ACTOR,
                compatibility.getCreatedBy()
        );

        assertEquals(
                CREATED_AT,
                compatibility.getCreatedAt()
        );

        assertEquals(
                CREATED_AT,
                compatibility.getUpdatedAt()
        );

        // The new entity remains identifiable as new
        // until its persistence lifecycle begins.
        assertNull(compatibility.getVersion());
    }

    @Test
    void shouldInitializePersistedVersion() {

        ProductService compatibility = create(true);

        // Simulate the JPA lifecycle callback.
        // Real persistence is verified in integration tests.
        ReflectionTestUtils.invokeMethod(
                compatibility,
                "initializeVersion"
        );

        assertEquals(
                1L,
                compatibility.getVersion()
        );
    }

    /**
     * The initialization callback must not overwrite
     * an existing resource version.
     */
    @Test
    void shouldPreserveExistingVersion() {

        ProductService compatibility = create(true);

        ReflectionTestUtils.setField(
                compatibility,
                "version",
                5L
        );

        ReflectionTestUtils.invokeMethod(
                compatibility,
                "initializeVersion"
        );

        assertEquals(
                5L,
                compatibility.getVersion()
        );
    }

    /**
     * Withdrawal changes the local compatibility flag.
     * Downstream invalidation is not performed by the entity.
     */
    @Test
    void shouldWithdrawCompatibility() {

        ProductService compatibility = create(true);

        Instant changedAt =
                CREATED_AT.plusSeconds(60);

        boolean changed = compatibility.updateSupported(
                false,
                changedAt
        );

        assertTrue(changed);

        assertFalse(compatibility.isSupported());

        assertEquals(
                changedAt,
                compatibility.getUpdatedAt()
        );

        assertEquals(
                CREATED_AT,
                compatibility.getCreatedAt()
        );
    }

    /**
     * Restoration changes local compatibility only.
     * It does not reactivate any historical grants.
     */
    @Test
    void shouldRestoreCompatibility() {

        ProductService compatibility = create(false);

        Instant changedAt =
                CREATED_AT.plusSeconds(60);

        boolean changed = compatibility.updateSupported(
                true,
                changedAt
        );

        assertTrue(changed);

        assertTrue(compatibility.isSupported());

        assertEquals(
                changedAt,
                compatibility.getUpdatedAt()
        );
    }

    /**
     * Repeated identical decisions must not
     * modify the entity timestamp.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldPreserveUnchangedCompatibility(
            boolean supported
    ) {

        ProductService compatibility =
                create(supported);

        ReflectionTestUtils.setField(
                compatibility,
                "version",
                2L
        );

        boolean changed = compatibility.updateSupported(
                supported,
                CREATED_AT.plusSeconds(60)
        );

        assertFalse(changed);

        assertEquals(
                supported,
                compatibility.isSupported()
        );

        assertEquals(
                CREATED_AT,
                compatibility.getUpdatedAt()
        );

        assertEquals(
                2L,
                compatibility.getVersion()
        );
    }

    /**
     * The domain entity must not manually advance
     * the Hibernate-managed optimistic lock version.
     */
    @Test
    void shouldLeaveVersionManagementToHibernate() {

        ProductService compatibility = create(true);

        ReflectionTestUtils.setField(
                compatibility,
                "version",
                2L
        );

        compatibility.updateSupported(
                false,
                CREATED_AT.plusSeconds(60)
        );

        assertEquals(
                2L,
                compatibility.getVersion()
        );
    }

    @Test
    void shouldRejectMissingBankId() {

        assertThrows(
                NullPointerException.class,
                () -> ProductService.create(
                        ID,
                        null,
                        ACCOUNT_TYPE_ID,
                        SERVICE_ID,
                        true,
                        ACTOR,
                        CREATED_AT
                )
        );
    }

    @Test
    void shouldRejectMissingAccountTypeId() {

        assertThrows(
                NullPointerException.class,
                () -> ProductService.create(
                        ID,
                        BANK_ID,
                        null,
                        SERVICE_ID,
                        true,
                        ACTOR,
                        CREATED_AT
                )
        );
    }

    @Test
    void shouldRejectMissingServiceId() {

        assertThrows(
                NullPointerException.class,
                () -> ProductService.create(
                        ID,
                        BANK_ID,
                        ACCOUNT_TYPE_ID,
                        null,
                        true,
                        ACTOR,
                        CREATED_AT
                )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            " ",
            "   "
    })
    void shouldRejectBlankCreator(String actor) {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> ProductService.create(
                        ID,
                        BANK_ID,
                        ACCOUNT_TYPE_ID,
                        SERVICE_ID,
                        true,
                        actor,
                        CREATED_AT
                )
        );
    }

    @Test
    void shouldRejectOversizedCreator() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> ProductService.create(
                        ID,
                        BANK_ID,
                        ACCOUNT_TYPE_ID,
                        SERVICE_ID,
                        true,
                        "A".repeat(161),
                        CREATED_AT
                )
        );
    }

    @Test
    void shouldRejectMissingCreationTimestamp() {

        assertThrows(
                NullPointerException.class,
                () -> ProductService.create(
                        ID,
                        BANK_ID,
                        ACCOUNT_TYPE_ID,
                        SERVICE_ID,
                        true,
                        ACTOR,
                        null
                )
        );
    }

    @Test
    void shouldRejectBackdatedMaintenance() {

        ProductService compatibility = create(true);

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> compatibility.updateSupported(
                        false,
                        CREATED_AT.minusSeconds(1)
                )
        );

        // Rejection must leave the original state intact.
        assertTrue(compatibility.isSupported());

        assertEquals(
                CREATED_AT,
                compatibility.getUpdatedAt()
        );
    }

    @Test
    void shouldRejectMissingMaintenanceTimestamp() {

        ProductService compatibility = create(true);

        assertThrows(
                NullPointerException.class,
                () -> compatibility.updateSupported(
                        false,
                        null
                )
        );

        assertTrue(compatibility.isSupported());
    }
}