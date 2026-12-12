package com.commercialbanking.bankingservice.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BankServiceTest {

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final String ACTOR =
            "bank-admin-test";

    private static final Instant CREATED =
            Instant.parse("2026-12-10T05:00:00Z");

    private static final Instant UPDATED =
            CREATED.plusSeconds(60);

    private BankService createService() {

        return BankService.create(
                SERVICE_ID,
                BANK_ID,
                BankServiceCode.STATEMENTS,
                "Statements",
                BankServiceScope.ACCOUNT,
                ACTOR,
                CREATED
        );
    }

    @Test
    void shouldCreateActiveBankService() {

        BankService service = createService();

        assertEquals(SERVICE_ID, service.getId());
        assertEquals(BANK_ID, service.getBankId());

        assertEquals(
                BankServiceCode.STATEMENTS,
                service.getServiceCode()
        );

        assertEquals(
                BankServiceScope.ACCOUNT,
                service.getScope()
        );

        assertEquals(
                BankServiceStatus.ACTIVE,
                service.getStatus()
        );

        assertEquals("Statements", service.getDisplayName());
        assertEquals(ACTOR, service.getCreatedBy());
        assertEquals(CREATED, service.getCreatedAt());
        assertEquals(CREATED, service.getUpdatedAt());
        assertEquals(1L, service.getEpoch());

        // The version must remain null before persistence.
        assertNull(service.getVersion());

        assertTrue(service.isActive());
    }

    @ParameterizedTest
    @EnumSource(BankServiceCode.class)
    void shouldSupportApprovedAccountScopedServices(
            BankServiceCode serviceCode
    ) {

        BankService service = BankService.create(
                SERVICE_ID,
                BANK_ID,
                serviceCode,
                serviceCode.name(),
                BankServiceScope.ACCOUNT,
                ACTOR,
                CREATED
        );

        assertEquals(serviceCode, service.getServiceCode());
        assertTrue(service.isActive());
    }

    @Test
    void shouldRejectUnapprovedCompanyScope() {

        assertThrows(
                IllegalArgumentException.class,
                () -> BankService.create(
                        SERVICE_ID,
                        BANK_ID,
                        BankServiceCode.BALANCE,
                        "Balance",
                        BankServiceScope.COMPANY,
                        ACTOR,
                        CREATED
                )
        );
    }

    @Test
    void shouldRejectBlankDisplayName() {

        assertThrows(
                IllegalArgumentException.class,
                () -> BankService.create(
                        SERVICE_ID,
                        BANK_ID,
                        BankServiceCode.STATEMENTS,
                        " ",
                        BankServiceScope.ACCOUNT,
                        ACTOR,
                        CREATED
                )
        );
    }

    @Test
    void shouldRejectOversizedDisplayName() {

        assertThrows(
                IllegalArgumentException.class,
                () -> BankService.create(
                        SERVICE_ID,
                        BANK_ID,
                        BankServiceCode.STATEMENTS,
                        "A".repeat(91),
                        BankServiceScope.ACCOUNT,
                        ACTOR,
                        CREATED
                )
        );
    }

    @Test
    void shouldRejectInvalidCreationActor() {

        assertThrows(
                IllegalArgumentException.class,
                () -> BankService.create(
                        SERVICE_ID,
                        BANK_ID,
                        BankServiceCode.STATEMENTS,
                        "Statements",
                        BankServiceScope.ACCOUNT,
                        "",
                        CREATED
                )
        );
    }

    @Test
    void shouldRejectReservedServiceIdentifier() {

        assertThrows(
                IllegalArgumentException.class,
                () -> BankService.create(
                        new UUID(0L, 0L),
                        BANK_ID,
                        BankServiceCode.STATEMENTS,
                        "Statements",
                        BankServiceScope.ACCOUNT,
                        ACTOR,
                        CREATED
                )
        );
    }

    @Test
    void shouldUpdateDisplayNameWithoutAdvancingEpoch() {

        BankService service = createService();

        boolean changed = service.updateDisplayName(
                "Account Statements",
                UPDATED
        );

        assertTrue(changed);

        assertEquals(
                "Account Statements",
                service.getDisplayName()
        );

        assertEquals(UPDATED, service.getUpdatedAt());

        // Descriptive changes must not invalidate grants.
        assertEquals(1L, service.getEpoch());
        assertTrue(service.isActive());
    }

    @Test
    void shouldAvoidUnnecessaryMetadataUpdate() {

        BankService service = createService();

        boolean changed = service.updateDisplayName(
                " Statements ",
                UPDATED
        );

        assertFalse(changed);
        assertEquals(CREATED, service.getUpdatedAt());
        assertEquals(1L, service.getEpoch());
    }

    @Test
    void shouldRetireServiceAndAdvanceSecurityEpoch() {

        BankService service = createService();

        service.retire(UPDATED);

        assertEquals(
                BankServiceStatus.RETIRED,
                service.getStatus()
        );

        assertFalse(service.isActive());
        assertEquals(2L, service.getEpoch());
        assertEquals(UPDATED, service.getUpdatedAt());

        // Retirement preserves the original identities.
        assertEquals(SERVICE_ID, service.getId());
        assertEquals(BANK_ID, service.getBankId());
        assertEquals(CREATED, service.getCreatedAt());
    }

    @Test
    void shouldRejectRepeatedRetirement() {

        BankService service = createService();

        service.retire(UPDATED);

        assertThrows(
                IllegalStateException.class,
                () -> service.retire(
                        UPDATED.plusSeconds(60)
                )
        );

        // A rejected transition must not advance the epoch.
        assertEquals(2L, service.getEpoch());
        assertEquals(UPDATED, service.getUpdatedAt());
    }

    @Test
    void shouldRejectMetadataChangesAfterRetirement() {

        BankService service = createService();

        service.retire(UPDATED);

        assertThrows(
                IllegalStateException.class,
                () -> service.updateDisplayName(
                        "New Statements",
                        UPDATED.plusSeconds(60)
                )
        );

        assertEquals("Statements", service.getDisplayName());
        assertEquals(2L, service.getEpoch());
    }

    @Test
    void shouldRejectBackwardModificationTime() {

        BankService service = createService();

        assertThrows(
                IllegalArgumentException.class,
                () -> service.retire(
                        CREATED.minusSeconds(1)
                )
        );

        // Rejected validation must leave state unchanged.
        assertTrue(service.isActive());
        assertEquals(1L, service.getEpoch());
        assertEquals(CREATED, service.getUpdatedAt());
    }

    @Test
    void shouldRejectReactivationOfRetiredService() {

        assertFalse(
                BankServiceStatus.RETIRED.canTransitionTo(
                        BankServiceStatus.ACTIVE
                )
        );
    }
}