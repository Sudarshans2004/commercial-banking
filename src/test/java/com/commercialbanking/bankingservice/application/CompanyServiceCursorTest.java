package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CompanyServiceCursorTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID LAST_ID =
            UUID.randomUUID();

    @Test
    void shouldRoundTripUnfilteredCursor() {

        String cursor = CompanyServiceCursor.encode(
                BANK_ID,
                COMPANY_ID,
                null,
                LAST_ID
        );

        assertEquals(
                LAST_ID,
                CompanyServiceCursor.decode(
                        cursor,
                        BANK_ID,
                        COMPANY_ID,
                        null
                )
        );
    }

    @Test
    void shouldRoundTripStatusFilteredCursor() {

        String cursor = CompanyServiceCursor.encode(
                BANK_ID,
                COMPANY_ID,
                CompanyServiceStatus.ENABLED,
                LAST_ID
        );

        assertEquals(
                LAST_ID,
                CompanyServiceCursor.decode(
                        cursor,
                        BANK_ID,
                        COMPANY_ID,
                        CompanyServiceStatus.ENABLED
                )
        );
    }

    @Test
    void shouldTreatNullCursorAsFirstPage() {

        assertNull(
                CompanyServiceCursor.decode(
                        null,
                        BANK_ID,
                        COMPANY_ID,
                        null
                )
        );
    }

    /**
     * Prevent reuse of another bank's continuation cursor.
     */
    @Test
    void shouldRejectForeignBankCursor() {

        String cursor = CompanyServiceCursor.encode(
                UUID.randomUUID(),
                COMPANY_ID,
                null,
                LAST_ID
        );

        assertThrowsExactly(
                CompanyServiceQueryException.class,
                () -> CompanyServiceCursor.decode(
                        cursor,
                        BANK_ID,
                        COMPANY_ID,
                        null
                )
        );
    }

    @Test
    void shouldRejectForeignCompanyCursor() {

        String cursor = CompanyServiceCursor.encode(
                BANK_ID,
                UUID.randomUUID(),
                null,
                LAST_ID
        );

        assertThrowsExactly(
                CompanyServiceQueryException.class,
                () -> CompanyServiceCursor.decode(
                        cursor,
                        BANK_ID,
                        COMPANY_ID,
                        null
                )
        );
    }

    @Test
    void shouldRejectChangedStatusFilter() {

        String cursor = CompanyServiceCursor.encode(
                BANK_ID,
                COMPANY_ID,
                CompanyServiceStatus.ENABLED,
                LAST_ID
        );

        assertThrowsExactly(
                CompanyServiceQueryException.class,
                () -> CompanyServiceCursor.decode(
                        cursor,
                        BANK_ID,
                        COMPANY_ID,
                        CompanyServiceStatus.SUSPENDED
                )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            " ",
            "invalid!",
            "YWJj"
    })
    void shouldRejectMalformedCursor(String cursor) {

        assertThrowsExactly(
                CompanyServiceQueryException.class,
                () -> CompanyServiceCursor.decode(
                        cursor,
                        BANK_ID,
                        COMPANY_ID,
                        null
                )
        );
    }

    @Test
    void shouldRejectOversizedCursor() {

        assertThrowsExactly(
                CompanyServiceQueryException.class,
                () -> CompanyServiceCursor.decode(
                        "A".repeat(257),
                        BANK_ID,
                        COMPANY_ID,
                        null
                )
        );
    }

    @Test
    void shouldRejectNonCanonicalEncoding() {

        String cursor = CompanyServiceCursor.encode(
                BANK_ID,
                COMPANY_ID,
                null,
                LAST_ID
        );

        assertThrowsExactly(
                CompanyServiceQueryException.class,
                () -> CompanyServiceCursor.decode(
                        cursor + "=",
                        BANK_ID,
                        COMPANY_ID,
                        null
                )
        );
    }
}