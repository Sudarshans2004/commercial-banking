package com.commercialbanking.account.domain;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BankAccountTest {

    private static final Instant CREATED_AT =
            Instant.parse("2026-12-01T10:00:00Z");

    private static final Instant SUSPENDED_AT =
            Instant.parse("2026-12-02T10:00:00Z");

    private static final Instant RESTORED_AT =
            Instant.parse("2026-12-03T10:00:00Z");

    private BankAccount account;

    @BeforeEach
    void setUp() {

        // Simulate an existing source account loaded by JPA.
        // This does not introduce an account-opening factory.
        account = new BankAccount();
        // Existing descriptive information loaded from source inventory.
        ReflectionTestUtils.setField(
                account, "title", "Business Operating"
        );

        ReflectionTestUtils.setField(
                account, "purpose", BankAccountPurpose.OPERATING
        );
        ReflectionTestUtils.setField(
                account, "id", UUID.randomUUID()
        );

        ReflectionTestUtils.setField(
                account, "bankId", UUID.randomUUID()
        );

        ReflectionTestUtils.setField(
                account, "ownerCustomerRef", "CUSTOMER-001"
        );

        ReflectionTestUtils.setField(
                account, "status", BankAccountStatus.ACTIVE
        );

        ReflectionTestUtils.setField(
                account, "version", 1L
        );

        ReflectionTestUtils.setField(
                account, "epoch", 1L
        );

        ReflectionTestUtils.setField(
                account, "createdAt", CREATED_AT
        );

        ReflectionTestUtils.setField(
                account, "updatedAt", CREATED_AT
        );
    }

    @Test
    void shouldRecognizeActiveAccount() {

        assertTrue(account.isActive());
    }

    @Test
    void shouldValidateExactCustomerOwnership() {

        // Customer references must match exactly.
        assertTrue(account.isOwnedBy("CUSTOMER-001"));

        assertFalse(account.isOwnedBy("CUSTOMER-002"));

        assertFalse(account.isOwnedBy("customer-001"));

        assertFalse(account.isOwnedBy(null));
    }

    @Test
    void shouldSuspendAccountAndAdvanceEpoch() {

        account.suspend(
                "Security review required",
                SUSPENDED_AT
        );

        assertEquals(
                BankAccountStatus.SUSPENDED,
                account.getStatus()
        );

        assertEquals(2L, account.getEpoch());

        assertEquals(
                "Security review required",
                account.getReason()
        );

        assertEquals(
                SUSPENDED_AT,
                account.getUpdatedAt()
        );

        assertFalse(account.isActive());

        // Hibernate increments version during persistence,
        // not during an in-memory domain operation.
        assertEquals(1L, account.getVersion());
    }

    @Test
    void shouldRestoreWithoutResettingEpoch() {

        account.suspend(
                "Security review required",
                SUSPENDED_AT
        );

        account.restore(
                "Source account review completed",
                RESTORED_AT
        );

        assertEquals(
                BankAccountStatus.ACTIVE,
                account.getStatus()
        );

        // Previous reviews at epoch 1 remain stale.
        assertEquals(2L, account.getEpoch());

        assertTrue(account.isActive());
    }

    @Test
    void shouldCloseActiveAccount() {

        account.close(
                "Customer account closed",
                SUSPENDED_AT
        );

        assertEquals(
                BankAccountStatus.CLOSED,
                account.getStatus()
        );

        assertEquals(2L, account.getEpoch());

        assertFalse(account.isActive());
    }

    @Test
    void shouldCloseSuspendedAccount() {

        account.suspend(
                "Security review required",
                SUSPENDED_AT
        );

        account.close(
                "Customer account closed",
                RESTORED_AT
        );

        assertEquals(
                BankAccountStatus.CLOSED,
                account.getStatus()
        );

        assertEquals(3L, account.getEpoch());
    }

    @Test
    void shouldRejectRestorationOfClosedAccount() {

        account.close(
                "Customer account closed",
                SUSPENDED_AT
        );

        assertThrows(
                IllegalStateException.class,
                () -> account.restore(
                        "Attempt to restore",
                        RESTORED_AT
                )
        );

        assertEquals(
                BankAccountStatus.CLOSED,
                account.getStatus()
        );

        assertEquals(2L, account.getEpoch());
    }

    @Test
    void shouldRejectRepeatedSuspension() {

        account.suspend(
                "Security review required",
                SUSPENDED_AT
        );

        assertThrows(
                IllegalStateException.class,
                () -> account.suspend(
                        "Repeated suspension",
                        RESTORED_AT
                )
        );

        // A rejected transition must not advance the epoch.
        assertEquals(2L, account.getEpoch());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "abc", "1234"})
    void shouldRejectInvalidReason(String reason) {

        assertThrows(
                IllegalArgumentException.class,
                () -> account.suspend(reason, SUSPENDED_AT)
        );

        // Validation failure must leave the account unchanged.
        assertEquals(
                BankAccountStatus.ACTIVE,
                account.getStatus()
        );

        assertEquals(1L, account.getEpoch());

        assertEquals(
                CREATED_AT,
                account.getUpdatedAt()
        );
    }

    @Test
    void shouldRejectReasonExceedingMaximumLength() {

        assertThrows(
                IllegalArgumentException.class,
                () -> account.suspend(
                        "a".repeat(241),
                        SUSPENDED_AT
                )
        );

        assertTrue(account.isActive());

        assertEquals(1L, account.getEpoch());
    }

    @Test
    void shouldRejectModificationBeforeCurrentTimestamp() {

        assertThrows(
                IllegalArgumentException.class,
                () -> account.suspend(
                        "Security review required",
                        CREATED_AT.minusSeconds(1)
                )
        );

        assertTrue(account.isActive());

        assertEquals(1L, account.getEpoch());
    }

    @Test
    void shouldRejectMissingModificationTimestamp() {

        assertThrows(
                NullPointerException.class,
                () -> account.suspend(
                        "Security review required",
                        null
                )
        );

        assertTrue(account.isActive());

        assertEquals(1L, account.getEpoch());
    }

    @Test
    void shouldRejectEpochOverflowWithoutChangingAccount() {

        ReflectionTestUtils.setField(
                account, "epoch", Long.MAX_VALUE
        );

        assertThrows(
                ArithmeticException.class,
                () -> account.suspend(
                        "Security review required",
                        SUSPENDED_AT
                )
        );

        assertTrue(account.isActive());

        assertEquals(
                Long.MAX_VALUE,
                account.getEpoch()
        );
    }
    @Test
    void shouldUpdateTitleAndPurposeWithoutAdvancingEpoch() {

        boolean changed = account.updateMetadata(
                "Employee Payroll",
                BankAccountPurpose.PAYROLL,
                "Correct account classification",
                SUSPENDED_AT
        );

        assertTrue(changed);

        assertEquals(
                "Employee Payroll",
                account.getTitle()
        );

        assertEquals(
                BankAccountPurpose.PAYROLL,
                account.getPurpose()
        );

        assertEquals(
                "Correct account classification",
                account.getReason()
        );

        assertEquals(
                SUSPENDED_AT,
                account.getUpdatedAt()
        );

        // Descriptive changes must not withdraw access.
        assertEquals(1L, account.getEpoch());

        assertEquals(
                BankAccountStatus.ACTIVE,
                account.getStatus()
        );

        // Hibernate manages version during persistence.
        assertEquals(1L, account.getVersion());

        assertTrue(account.isOwnedBy("CUSTOMER-001"));
    }
    @Test
    void shouldUpdateTitleWithoutChangingPurpose() {

        boolean changed = account.updateMetadata(
                "  Corporate Operating Account  ",
                BankAccountPurpose.OPERATING,
                "Correct account display title",
                SUSPENDED_AT
        );

        assertTrue(changed);

        // Surrounding whitespace should be normalized.
        assertEquals(
                "Corporate Operating Account",
                account.getTitle()
        );

        assertEquals(
                BankAccountPurpose.OPERATING,
                account.getPurpose()
        );

        assertEquals(1L, account.getEpoch());
    }
    @Test
    void shouldUpdatePurposeWithoutChangingTitle() {

        boolean changed = account.updateMetadata(
                "Business Operating",
                BankAccountPurpose.RESERVE,
                "Correct business purpose",
                SUSPENDED_AT
        );

        assertTrue(changed);

        assertEquals(
                "Business Operating",
                account.getTitle()
        );

        assertEquals(
                BankAccountPurpose.RESERVE,
                account.getPurpose()
        );

        assertEquals(1L, account.getEpoch());
    }
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "   "})
    void shouldRejectInvalidAccountTitle(String title) {

        assertThrows(
                IllegalArgumentException.class,
                () -> account.updateMetadata(
                        title,
                        BankAccountPurpose.PAYROLL,
                        "Correct account classification",
                        SUSPENDED_AT
                )
        );

        // Rejected input must not partially modify the account.
        assertEquals(
                "Business Operating",
                account.getTitle()
        );

        assertEquals(
                BankAccountPurpose.OPERATING,
                account.getPurpose()
        );

        assertEquals(1L, account.getEpoch());

        assertEquals(
                CREATED_AT,
                account.getUpdatedAt()
        );
    }
    @Test
    void shouldRejectAccountTitleExceedingMaximumLength() {

        assertThrows(
                IllegalArgumentException.class,
                () -> account.updateMetadata(
                        "A".repeat(101),
                        BankAccountPurpose.PAYROLL,
                        "Correct account title",
                        SUSPENDED_AT
                )
        );

        assertEquals(
                "Business Operating",
                account.getTitle()
        );

        assertEquals(
                BankAccountPurpose.OPERATING,
                account.getPurpose()
        );
    }
    @Test
    void shouldRejectMissingAccountPurpose() {

        assertThrows(
                IllegalArgumentException.class,
                () -> account.updateMetadata(
                        "Employee Payroll",
                        null,
                        "Correct account classification",
                        SUSPENDED_AT
                )
        );

        // The valid title must not be applied when purpose is invalid.
        assertEquals(
                "Business Operating",
                account.getTitle()
        );

        assertEquals(
                BankAccountPurpose.OPERATING,
                account.getPurpose()
        );
    }
    @Test
    void shouldRejectMetadataUpdateWithoutValidReason() {

        assertThrows(
                IllegalArgumentException.class,
                () -> account.updateMetadata(
                        "Employee Payroll",
                        BankAccountPurpose.PAYROLL,
                        "abc",
                        SUSPENDED_AT
                )
        );

        assertEquals(
                "Business Operating",
                account.getTitle()
        );

        assertEquals(
                BankAccountPurpose.OPERATING,
                account.getPurpose()
        );

        assertEquals(
                CREATED_AT,
                account.getUpdatedAt()
        );
    }
    @Test
    void shouldRejectMetadataUpdateWithEarlierTimestamp() {

        assertThrows(
                IllegalArgumentException.class,
                () -> account.updateMetadata(
                        "Employee Payroll",
                        BankAccountPurpose.PAYROLL,
                        "Correct account classification",
                        CREATED_AT.minusSeconds(1)
                )
        );

        assertEquals(
                "Business Operating",
                account.getTitle()
        );

        assertEquals(
                BankAccountPurpose.OPERATING,
                account.getPurpose()
        );

        assertEquals(
                CREATED_AT,
                account.getUpdatedAt()
        );
    }
    @Test
    void shouldNotModifyAccountWhenMetadataIsUnchanged() {

        boolean changed = account.updateMetadata(
                "Business Operating",
                BankAccountPurpose.OPERATING,
                "Verify account classification",
                SUSPENDED_AT
        );

        assertFalse(changed);

        // Identical metadata must not create an artificial update.
        assertEquals(
                CREATED_AT,
                account.getUpdatedAt()
        );

        assertNull(account.getReason());

        assertEquals(1L, account.getVersion());

        assertEquals(1L, account.getEpoch());
    }
}