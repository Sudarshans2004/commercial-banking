package com.commercialbanking.bankingservice.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ServicePermissionTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID MAPPING_ID =
            UUID.randomUUID();

    // Synthetic identifier for isolated domain tests.
    // Production permission IDs must come from V2 catalog rows.
    private static final UUID PERMISSION_ID =
            UUID.randomUUID();

    private static final Instant NOW =
            Instant.parse("2026-12-10T05:00:00Z");

    private BankService createService() {

        return BankService.create(
                SERVICE_ID,
                BANK_ID,
                BankServiceCode.STATEMENTS,
                "Statements",
                BankServiceScope.ACCOUNT,
                "bank-admin-test",
                NOW
        );
    }

    @Test
    void shouldCreateValidServicePermissionMapping() {

        BankService service = createService();

        ServicePermission mapping =
                ServicePermission.create(
                        MAPPING_ID,
                        service,
                        PERMISSION_ID,
                        "STATEMENTS.VIEW",
                        "ACCOUNT"
                );

        assertEquals(
                MAPPING_ID,
                mapping.getId()
        );

        assertEquals(
                BANK_ID,
                mapping.getBankId()
        );

        assertEquals(
                SERVICE_ID,
                mapping.getServiceId()
        );

        assertEquals(
                PERMISSION_ID,
                mapping.getPermissionId()
        );

        // New assigned-ID entities must retain
        // null version until persistence.
        assertNull(mapping.getVersion());
    }

    @Test
    void shouldSupportStatementsDownloadMapping() {

        assertDoesNotThrow(
                () -> ServicePermission.create(
                        MAPPING_ID,
                        createService(),
                        PERMISSION_ID,
                        "STATEMENTS.DOWNLOAD",
                        "ACCOUNT"
                )
        );
    }

    @Test
    void shouldRejectForeignServicePermission() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ServicePermission.create(
                        MAPPING_ID,
                        createService(),
                        PERMISSION_ID,
                        "BALANCE.VIEW",
                        "ACCOUNT"
                )
        );
    }

    @Test
    void shouldRejectRetiredService() {

        BankService service = createService();

        service.retire(NOW.plusSeconds(60));

        assertThrows(
                IllegalStateException.class,
                () -> ServicePermission.create(
                        MAPPING_ID,
                        service,
                        PERMISSION_ID,
                        "STATEMENTS.VIEW",
                        "ACCOUNT"
                )
        );
    }

    @Test
    void shouldRejectIncorrectPermissionScope() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ServicePermission.create(
                        MAPPING_ID,
                        createService(),
                        PERMISSION_ID,
                        "STATEMENTS.VIEW",
                        "COMPANY"
                )
        );
    }

    @Test
    void shouldRejectReservedPermissionIdentifier() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ServicePermission.create(
                        MAPPING_ID,
                        createService(),
                        new UUID(0L, 0L),
                        "STATEMENTS.VIEW",
                        "ACCOUNT"
                )
        );
    }

    @Test
    void shouldRejectReservedMappingIdentifier() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ServicePermission.create(
                        new UUID(0L, 0L),
                        createService(),
                        PERMISSION_ID,
                        "STATEMENTS.VIEW",
                        "ACCOUNT"
                )
        );
    }

    @Test
    void shouldRejectMissingPermissionIdentifier() {

        assertThrows(
                NullPointerException.class,
                () -> ServicePermission.create(
                        MAPPING_ID,
                        createService(),
                        null,
                        "STATEMENTS.VIEW",
                        "ACCOUNT"
                )
        );
    }

    @Test
    void shouldRejectMissingService() {

        assertThrows(
                NullPointerException.class,
                () -> ServicePermission.create(
                        MAPPING_ID,
                        null,
                        PERMISSION_ID,
                        "STATEMENTS.VIEW",
                        "ACCOUNT"
                )
        );
    }
}