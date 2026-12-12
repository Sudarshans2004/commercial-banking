package com.commercialbanking.bankingservice.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CompanyServiceTest {

    private static final UUID ID = UUID.randomUUID();

    private static final UUID BANK_ID = UUID.randomUUID();

    private static final UUID COMPANY_ID = UUID.randomUUID();

    private static final UUID SERVICE_ID = UUID.randomUUID();

    private static final String ACTOR =
            "bank-admin:" + UUID.randomUUID();

    private static final String CREATION_REASON =
            "Approved company service provisioning";

    private static final Instant CREATED =
            Instant.parse("2026-12-11T06:00:00Z");

    private static final Instant CHANGED =
            CREATED.plusSeconds(60);

    private static final Instant RESTORED =
            CREATED.plusSeconds(120);

    private CompanyService create() {

        return CompanyService.create(
                ID,
                BANK_ID,
                COMPANY_ID,
                SERVICE_ID,
                ACTOR,
                CREATION_REASON,
                CREATED
        );
    }

    /**
     * Initial provisioning starts enabled with
     * an independent review generation.
     */
    @Test
    void shouldCreateEnabledCompanyService() {

        CompanyService service = create();

        assertEquals(ID, service.getId());
        assertEquals(BANK_ID, service.getBankId());
        assertEquals(COMPANY_ID, service.getCompanyId());
        assertEquals(SERVICE_ID, service.getServiceId());

        assertEquals(
                CompanyServiceStatus.ENABLED,
                service.getStatus()
        );

        assertEquals(1L, service.getEpoch());
        assertNull(service.getVersion());

        assertEquals(ACTOR, service.getCreatedBy());
        assertEquals(CREATION_REASON, service.getReason());
        assertEquals(CREATED, service.getCreatedAt());
        assertEquals(CREATED, service.getUpdatedAt());
    }

    /**
     * Verify the lifecycle callback used when the
     * entity is initially persisted.
     */
    @Test
    void shouldInitializePersistedVersion() {

        CompanyService service = create();

        ReflectionTestUtils.invokeMethod(
                service,
                "initializeVersion"
        );

        assertEquals(1L, service.getVersion());
    }

    /**
     * Existing persisted versions must not be reset.
     */
    @Test
    void shouldPreserveExistingVersion() {

        CompanyService service = create();

        ReflectionTestUtils.setField(
                service,
                "version",
                5L
        );

        ReflectionTestUtils.invokeMethod(
                service,
                "initializeVersion"
        );

        assertEquals(5L, service.getVersion());
    }

    /**
     * FR-027:
     * Suspension advances the review generation.
     */
    @Test
    void shouldSuspendEnabledCompanyService() {

        CompanyService service = create();

        assertTrue(
                service.suspend(
                        "Suspend company Statements service",
                        CHANGED
                )
        );

        assertEquals(
                CompanyServiceStatus.SUSPENDED,
                service.getStatus()
        );

        assertEquals(2L, service.getEpoch());

        assertEquals(
                "Suspend company Statements service",
                service.getReason()
        );

        assertEquals(CHANGED, service.getUpdatedAt());
        assertEquals(CREATED, service.getCreatedAt());
        assertEquals(ACTOR, service.getCreatedBy());
    }

    /**
     * FR-028:
     * Restoration preserves the advanced generation.
     */
    @Test
    void shouldRestoreWithoutResettingEpoch() {

        CompanyService service = create();

        service.suspend(
                "Approved service suspension",
                CHANGED
        );

        assertTrue(
                service.restore(
                        "Approved service restoration",
                        RESTORED
                )
        );

        assertEquals(
                CompanyServiceStatus.ENABLED,
                service.getStatus()
        );

        assertEquals(2L, service.getEpoch());
        assertEquals(RESTORED, service.getUpdatedAt());

        assertEquals(
                "Approved service restoration",
                service.getReason()
        );
    }

    /**
     * Each independent withdrawal creates a new
     * review generation.
     */
    @Test
    void shouldAdvanceEpochOnSecondSuspension() {

        CompanyService service = create();

        service.suspend(
                "First service suspension",
                CHANGED
        );

        service.restore(
                "Approved service restoration",
                RESTORED
        );

        service.suspend(
                "Second service suspension",
                RESTORED.plusSeconds(60)
        );

        assertEquals(
                CompanyServiceStatus.SUSPENDED,
                service.getStatus()
        );

        assertEquals(3L, service.getEpoch());
    }

    /**
     * Repeated suspension is not another withdrawal.
     */
    @Test
    void shouldPreserveAlreadySuspendedService() {

        CompanyService service = create();

        service.suspend(
                "Initial suspension reason",
                CHANGED
        );

        assertFalse(
                service.suspend(
                        "Repeated suspension request",
                        RESTORED
                )
        );

        assertEquals(2L, service.getEpoch());
        assertEquals(CHANGED, service.getUpdatedAt());

        assertEquals(
                "Initial suspension reason",
                service.getReason()
        );
    }

    /**
     * An already enabled association must not
     * be unnecessarily modified.
     */
    @Test
    void shouldPreserveAlreadyEnabledService() {

        CompanyService service = create();

        assertFalse(
                service.restore(
                        "Repeated enable request",
                        CHANGED
                )
        );

        assertEquals(1L, service.getEpoch());
        assertEquals(CREATED, service.getUpdatedAt());

        assertEquals(
                CREATION_REASON,
                service.getReason()
        );
    }

    /**
     * Domain operations must not manually increment
     * Hibernate's optimistic version.
     */
    @Test
    void shouldLeaveVersionManagementToHibernate() {

        CompanyService service = create();

        ReflectionTestUtils.setField(
                service,
                "version",
                1L
        );

        service.suspend(
                "Approved service suspension",
                CHANGED
        );

        assertEquals(1L, service.getVersion());

        service.restore(
                "Approved service restoration",
                RESTORED
        );

        assertEquals(1L, service.getVersion());
    }

    /**
     * Reject invalid audit reasons during initial
     * provisioning and subsequent lifecycle changes.
     */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "abc", "abcd"})
    void shouldRejectInvalidReason(String reason) {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> CompanyService.create(
                        ID,
                        BANK_ID,
                        COMPANY_ID,
                        SERVICE_ID,
                        ACTOR,
                        reason,
                        CREATED
                )
        );

        CompanyService service = create();

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> service.suspend(reason, CHANGED)
        );

        service.suspend(
                "Approved suspension reason",
                CHANGED
        );

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> service.restore(reason, RESTORED)
        );

        assertEquals(
                CompanyServiceStatus.SUSPENDED,
                service.getStatus()
        );

        assertEquals(2L, service.getEpoch());
        assertEquals(CHANGED, service.getUpdatedAt());
    }

    @Test
    void shouldRejectOversizedReason() {

        CompanyService service = create();

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> service.suspend(
                        "a".repeat(241),
                        CHANGED
                )
        );

        assertEquals(
                CompanyServiceStatus.ENABLED,
                service.getStatus()
        );
    }

    @Test
    void shouldRejectNullCharacterInReason() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> create().suspend(
                        "Invalid\0reason",
                        CHANGED
                )
        );
    }

    @Test
    void shouldRejectMalformedUnicode() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> create().suspend(
                        "Invalid " + (char) 0xD800,
                        CHANGED
                )
        );
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" "})
    void shouldRejectInvalidActor(String actor) {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> CompanyService.create(
                        ID,
                        BANK_ID,
                        COMPANY_ID,
                        SERVICE_ID,
                        actor,
                        CREATION_REASON,
                        CREATED
                )
        );
    }

    /**
     * The audit actor must fit the persisted column.
     */
    @Test
    void shouldRejectOversizedActor() {

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> CompanyService.create(
                        ID,
                        BANK_ID,
                        COMPANY_ID,
                        SERVICE_ID,
                        "a".repeat(161),
                        CREATION_REASON,
                        CREATED
                )
        );
    }

    /**
     * Every provisioning association must identify
     * its exact bank, company and service.
     */
    @Test
    void shouldRequireAllResourceIdentifiers() {

        assertThrowsExactly(
                NullPointerException.class,
                () -> CompanyService.create(
                        null, BANK_ID, COMPANY_ID, SERVICE_ID,
                        ACTOR, CREATION_REASON, CREATED
                )
        );

        assertThrowsExactly(
                NullPointerException.class,
                () -> CompanyService.create(
                        ID, null, COMPANY_ID, SERVICE_ID,
                        ACTOR, CREATION_REASON, CREATED
                )
        );

        assertThrowsExactly(
                NullPointerException.class,
                () -> CompanyService.create(
                        ID, BANK_ID, null, SERVICE_ID,
                        ACTOR, CREATION_REASON, CREATED
                )
        );

        assertThrowsExactly(
                NullPointerException.class,
                () -> CompanyService.create(
                        ID, BANK_ID, COMPANY_ID, null,
                        ACTOR, CREATION_REASON, CREATED
                )
        );
    }

    @Test
    void shouldRejectMissingTimestamps() {

        assertThrowsExactly(
                NullPointerException.class,
                () -> CompanyService.create(
                        ID,
                        BANK_ID,
                        COMPANY_ID,
                        SERVICE_ID,
                        ACTOR,
                        CREATION_REASON,
                        null
                )
        );

        assertThrowsExactly(
                NullPointerException.class,
                () -> create().suspend(
                        "Approved service suspension",
                        null
                )
        );
    }

    @Test
    void shouldRejectBackdatedChange() {

        CompanyService service = create();

        assertThrowsExactly(
                IllegalArgumentException.class,
                () -> service.suspend(
                        "Approved service suspension",
                        CREATED.minusSeconds(1)
                )
        );

        assertEquals(
                CompanyServiceStatus.ENABLED,
                service.getStatus()
        );

        assertEquals(1L, service.getEpoch());
    }

    /**
     * Epoch overflow must fail before any state
     * modification occurs.
     */
    @Test
    void shouldRejectEpochOverflowWithoutChangingState() {

        CompanyService service = create();

        ReflectionTestUtils.setField(
                service,
                "epoch",
                Long.MAX_VALUE
        );

        assertThrowsExactly(
                ArithmeticException.class,
                () -> service.suspend(
                        "Approved service suspension",
                        CHANGED
                )
        );

        assertEquals(
                CompanyServiceStatus.ENABLED,
                service.getStatus()
        );

        assertEquals(Long.MAX_VALUE, service.getEpoch());
        assertEquals(CREATED, service.getUpdatedAt());
        assertEquals(CREATION_REASON, service.getReason());
    }
}