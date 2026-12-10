package com.commercialbanking.account.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CompanyAccountLinkTest {

    private static final UUID BANK_ID = UUID.randomUUID();

    private static final UUID COMPANY_ID = UUID.randomUUID();

    private static final UUID ACCOUNT_ID = UUID.randomUUID();

    private static final String ACTOR =
            "bank-admin-test";

    private static final String LINK_REASON =
            "Verified company ownership";

    private static final Instant CREATED_AT =
            Instant.parse("2026-12-01T10:00:00Z");

    private static final Instant ENDED_AT =
            Instant.parse("2026-12-02T10:00:00Z");

    /**
     * Creates a valid domain fixture.
     *
     * Actual ownership and authorization checks will be
     * tested separately in the application-service layer.
     */
    private CompanyAccountLink createLink() {

        return CompanyAccountLink.link(
                UUID.randomUUID(),
                BANK_ID,
                COMPANY_ID,
                ACCOUNT_ID,
                ACTOR,
                LINK_REASON,
                CREATED_AT
        );
    }

    @Test
    void shouldCreateLiveDigitalAccountLink() {

        CompanyAccountLink link = createLink();

        assertNotNull(link.getId());

        assertEquals(BANK_ID, link.getBankId());

        assertEquals(COMPANY_ID, link.getCompanyId());

        assertEquals(ACCOUNT_ID, link.getAccountId());

        assertEquals(
                CompanyAccountLinkStatus.LINKED,
                link.getStatus()
        );

        assertTrue(link.isLinked());

        assertNull(link.getEndedAt());

        assertEquals(ACTOR, link.getCreatedBy());

        assertEquals(LINK_REASON, link.getReason());

        assertEquals(CREATED_AT, link.getCreatedAt());

        assertEquals(CREATED_AT, link.getUpdatedAt());

            // A new link receives its persisted version during
             // the Hibernate persistence lifecycle.
        assertNull(link.getVersion());    }

    @Test
    void shouldEndLinkAndPreserveHistoricalIdentity() {

        CompanyAccountLink link = createLink();

        UUID originalLinkId = link.getId();

        link.end(
                "Digital access withdrawn",
                ENDED_AT
        );

        assertEquals(
                CompanyAccountLinkStatus.ENDED,
                link.getStatus()
        );

        assertFalse(link.isLinked());

        assertEquals(ENDED_AT, link.getEndedAt());

        assertEquals(ENDED_AT, link.getUpdatedAt());

        assertEquals(
                "Digital access withdrawn",
                link.getReason()
        );

        // Ending the link must preserve historical identity.
        assertEquals(originalLinkId, link.getId());

        assertEquals(BANK_ID, link.getBankId());

        assertEquals(COMPANY_ID, link.getCompanyId());

        assertEquals(ACCOUNT_ID, link.getAccountId());

        assertEquals(ACTOR, link.getCreatedBy());

        assertEquals(CREATED_AT, link.getCreatedAt());

        // Hibernate manages the persisted version.
// A new link receives its persisted version during
// the Hibernate persistence lifecycle.
        assertNull(link.getVersion());    }

    @Test
    void shouldRejectEndingAnAlreadyEndedLink() {

        CompanyAccountLink link = createLink();

        link.end(
                "Digital access withdrawn",
                ENDED_AT
        );

        assertThrows(
                IllegalStateException.class,
                () -> link.end(
                        "Repeated link withdrawal",
                        ENDED_AT.plusSeconds(60)
                )
        );

        // Rejected operations must preserve history.
        assertEquals(ENDED_AT, link.getEndedAt());

        assertEquals(
                "Digital access withdrawn",
                link.getReason()
        );
    }

    @Test
    void shouldCreateNewIdentityWhenRelinkingAccount() {

        CompanyAccountLink oldLink = createLink();

        oldLink.end(
                "Digital access withdrawn",
                ENDED_AT
        );

        // Relinking creates a separate domain object
        // with a fresh identity.
        CompanyAccountLink newLink =
                CompanyAccountLink.link(
                        UUID.randomUUID(),
                        BANK_ID,
                        COMPANY_ID,
                        ACCOUNT_ID,
                        ACTOR,
                        "Verified account relinking",
                        ENDED_AT.plusSeconds(60)
                );

        assertNotEquals(
                oldLink.getId(),
                newLink.getId()
        );

        assertEquals(
                oldLink.getAccountId(),
                newLink.getAccountId()
        );

        assertEquals(
                CompanyAccountLinkStatus.ENDED,
                oldLink.getStatus()
        );

        assertTrue(newLink.isLinked());

        assertNull(newLink.getEndedAt());

// The replacement link has not yet been persisted.
// Its initial version is assigned during @PrePersist.
        assertNull(newLink.getVersion());    }

    @Test
    void shouldRejectReservedZeroLinkIdentifier() {

        assertThrows(
                IllegalArgumentException.class,
                () -> CompanyAccountLink.link(
                        new UUID(0L, 0L),
                        BANK_ID,
                        COMPANY_ID,
                        ACCOUNT_ID,
                        ACTOR,
                        LINK_REASON,
                        CREATED_AT
                )
        );
    }

    @Test
    void shouldRejectMissingRequiredIdentifiers() {

        assertAll(

                () -> assertThrows(
                        NullPointerException.class,
                        () -> CompanyAccountLink.link(
                                null,
                                BANK_ID,
                                COMPANY_ID,
                                ACCOUNT_ID,
                                ACTOR,
                                LINK_REASON,
                                CREATED_AT
                        )
                ),

                () -> assertThrows(
                        NullPointerException.class,
                        () -> CompanyAccountLink.link(
                                UUID.randomUUID(),
                                null,
                                COMPANY_ID,
                                ACCOUNT_ID,
                                ACTOR,
                                LINK_REASON,
                                CREATED_AT
                        )
                ),

                () -> assertThrows(
                        NullPointerException.class,
                        () -> CompanyAccountLink.link(
                                UUID.randomUUID(),
                                BANK_ID,
                                null,
                                ACCOUNT_ID,
                                ACTOR,
                                LINK_REASON,
                                CREATED_AT
                        )
                ),

                () -> assertThrows(
                        NullPointerException.class,
                        () -> CompanyAccountLink.link(
                                UUID.randomUUID(),
                                BANK_ID,
                                COMPANY_ID,
                                null,
                                ACTOR,
                                LINK_REASON,
                                CREATED_AT
                        )
                )
        );
    }

    @Test
    void shouldRejectInvalidCreatorIdentity() {

        String[] invalidActors = {
                null,
                "",
                "   ",
                "a".repeat(161)
        };

        for (String actor : invalidActors) {

            assertThrows(
                    IllegalArgumentException.class,
                    () -> CompanyAccountLink.link(
                            UUID.randomUUID(),
                            BANK_ID,
                            COMPANY_ID,
                            ACCOUNT_ID,
                            actor,
                            LINK_REASON,
                            CREATED_AT
                    )
            );
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "abc", "1234"})
    void shouldRejectInvalidBusinessReason(String reason) {

        // Creation requires valid business justification.
        assertThrows(
                IllegalArgumentException.class,
                () -> CompanyAccountLink.link(
                        UUID.randomUUID(),
                        BANK_ID,
                        COMPANY_ID,
                        ACCOUNT_ID,
                        ACTOR,
                        reason,
                        CREATED_AT
                )
        );

        CompanyAccountLink link = createLink();

        // Withdrawal requires valid justification as well.
        assertThrows(
                IllegalArgumentException.class,
                () -> link.end(reason, ENDED_AT)
        );

        // Failed validation must leave the link unchanged.
        assertTrue(link.isLinked());

        assertNull(link.getEndedAt());

        assertEquals(LINK_REASON, link.getReason());

        assertEquals(CREATED_AT, link.getUpdatedAt());
    }

    @Test
    void shouldRejectReasonExceedingMaximumLength() {

        String reason = "a".repeat(241);

        assertThrows(
                IllegalArgumentException.class,
                () -> CompanyAccountLink.link(
                        UUID.randomUUID(),
                        BANK_ID,
                        COMPANY_ID,
                        ACCOUNT_ID,
                        ACTOR,
                        reason,
                        CREATED_AT
                )
        );

        CompanyAccountLink link = createLink();

        assertThrows(
                IllegalArgumentException.class,
                () -> link.end(reason, ENDED_AT)
        );

        assertTrue(link.isLinked());
    }

    @Test
    void shouldRejectEndTimestampBeforeCreation() {

        CompanyAccountLink link = createLink();

        assertThrows(
                IllegalArgumentException.class,
                () -> link.end(
                        "Digital access withdrawn",
                        CREATED_AT.minusSeconds(1)
                )
        );

        assertTrue(link.isLinked());

        assertNull(link.getEndedAt());

        assertEquals(CREATED_AT, link.getUpdatedAt());
    }

    @Test
    void shouldRejectMissingTimestamp() {

        assertThrows(
                NullPointerException.class,
                () -> CompanyAccountLink.link(
                        UUID.randomUUID(),
                        BANK_ID,
                        COMPANY_ID,
                        ACCOUNT_ID,
                        ACTOR,
                        LINK_REASON,
                        null
                )
        );

        CompanyAccountLink link = createLink();

        assertThrows(
                NullPointerException.class,
                () -> link.end(
                        "Digital access withdrawn",
                        null
                )
        );

        assertTrue(link.isLinked());

        assertNull(link.getEndedAt());
    }
}