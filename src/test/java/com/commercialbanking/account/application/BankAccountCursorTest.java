package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BankAccountCursorTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID FOREIGN_BANK_ID =
            UUID.randomUUID();

    private static final UUID PRODUCT_ID =
            UUID.randomUUID();

    private static final UUID ACCOUNT_ID =
            UUID.randomUUID();

    /**
     * Verifies the default page size defined
     * by the architecture.
     */
    @Test
    void shouldApplyDefaultPageSize() {

        BankAccountInventoryQuery query =
                new BankAccountInventoryQuery(
                        null, null, null,
                        null, null, null
                );

        assertEquals(25, query.pageSize());

        assertNull(query.cursor());

        assertNull(query.search());
    }

    /**
     * Optional search text is normalized before
     * repository execution and cursor generation.
     */
    @Test
    void shouldNormalizeSearchText() {

        BankAccountInventoryQuery query =
                new BankAccountInventoryQuery(
                        null, null, null,
                        "  Payroll  ",
                        100,
                        null
                );

        assertEquals("Payroll", query.search());

        assertEquals(100, query.pageSize());

        BankAccountInventoryQuery blankSearch =
                new BankAccountInventoryQuery(
                        null, null, null,
                        "   ", 25, null
                );

        assertNull(blankSearch.search());
    }

    /**
     * Invalid page sizes must not reach persistence.
     */
    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 101})
    void shouldRejectInvalidPageSize(
            int pageSize
    ) {

        assertThrows(
                InvalidBankAccountQueryException.class,
                () -> new BankAccountInventoryQuery(
                        null, null, null,
                        null, pageSize, null
                )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void shouldRejectBlankCursor(
            String cursor
    ) {

        assertThrows(
                InvalidBankAccountQueryException.class,
                () -> new BankAccountInventoryQuery(
                        null, null, null,
                        null, 25, cursor
                )
        );
    }

    @Test
    void shouldRejectExcessiveSearchLength() {

        assertThrows(
                InvalidBankAccountQueryException.class,
                () -> new BankAccountInventoryQuery(
                        null, null, null,
                        "a".repeat(101),
                        25,
                        null
                )
        );
    }

    @Test
    void shouldRejectControlCharactersInSearch() {

        assertThrows(
                InvalidBankAccountQueryException.class,
                () -> new BankAccountInventoryQuery(
                        null, null, null,
                        "Payroll\nAccount",
                        25,
                        null
                )
        );
    }

    /**
     * Encoding and decoding must preserve
     * the complete UUID continuation position.
     */
    @Test
    void shouldEncodeAndDecodeCursor() {

        String cursor = BankAccountCursor.encode(
                BANK_ID,
                firstPageQuery(),
                ACCOUNT_ID
        );

        assertNotNull(cursor);

        assertEquals(66, cursor.length());

        assertTrue(
                cursor.matches("[A-Za-z0-9_-]+")
        );

        UUID decoded = BankAccountCursor.decode(
                BANK_ID,
                continuationQuery(cursor)
        );

        assertEquals(ACCOUNT_ID, decoded);
    }

    @Test
    void shouldReturnNoPositionForFirstPage() {

        assertNull(
                BankAccountCursor.decode(
                        BANK_ID,
                        firstPageQuery()
                )
        );
    }

    /**
     * An unchanged cursor issued for another bank
     * must not be accepted.
     */
    @Test
    void shouldRejectCursorFromAnotherBank() {

        String cursor = BankAccountCursor.encode(
                BANK_ID,
                firstPageQuery(),
                ACCOUNT_ID
        );

        assertThrows(
                InvalidBankAccountQueryException.class,
                () -> BankAccountCursor.decode(
                        FOREIGN_BANK_ID,
                        continuationQuery(cursor)
                )
        );
    }

    /**
     * Every inventory filter participates in
     * the cursor fingerprint.
     */
    @Test
    void shouldRejectCursorWhenQueryFiltersChange() {

        String cursor = BankAccountCursor.encode(
                BANK_ID,
                firstPageQuery(),
                ACCOUNT_ID
        );

        assertAll(

                // Changed lifecycle filter.
                () -> assertInvalidCursor(
                        new BankAccountInventoryQuery(
                                BankAccountStatus.CLOSED,
                                BankAccountPurpose.PAYROLL,
                                PRODUCT_ID,
                                "Payroll",
                                2,
                                cursor
                        )
                ),

                // Changed business purpose.
                () -> assertInvalidCursor(
                        new BankAccountInventoryQuery(
                                BankAccountStatus.ACTIVE,
                                BankAccountPurpose.RESERVE,
                                PRODUCT_ID,
                                "Payroll",
                                2,
                                cursor
                        )
                ),

                // Changed product.
                () -> assertInvalidCursor(
                        new BankAccountInventoryQuery(
                                BankAccountStatus.ACTIVE,
                                BankAccountPurpose.PAYROLL,
                                UUID.randomUUID(),
                                "Payroll",
                                2,
                                cursor
                        )
                ),

                // Changed search.
                () -> assertInvalidCursor(
                        new BankAccountInventoryQuery(
                                BankAccountStatus.ACTIVE,
                                BankAccountPurpose.PAYROLL,
                                PRODUCT_ID,
                                "Operating",
                                2,
                                cursor
                        )
                ),

                // Changed page size.
                () -> assertInvalidCursor(
                        new BankAccountInventoryQuery(
                                BankAccountStatus.ACTIVE,
                                BankAccountPurpose.PAYROLL,
                                PRODUCT_ID,
                                "Payroll",
                                10,
                                cursor
                        )
                )
        );
    }

    /**
     * Malformed and unsupported cursor formats
     * must produce a controlled validation error.
     */
    @Test
    void shouldRejectMalformedCursors() {

        assertInvalidCursor(
                continuationQuery("not-a-valid-cursor")
        );

        assertInvalidCursor(
                continuationQuery("!".repeat(66))
        );

        assertInvalidCursor(
                continuationQuery("a".repeat(66))
        );

        assertThrows(
                InvalidBankAccountQueryException.class,
                () -> continuationQuery("a".repeat(129))
        );

        // Modify the format version of a valid cursor.
        String valid = BankAccountCursor.encode(
                BANK_ID,
                firstPageQuery(),
                ACCOUNT_ID
        );

        byte[] decoded =
                Base64.getUrlDecoder().decode(valid);

        decoded[0] = 2;

        String unsupportedVersion =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(decoded);

        assertInvalidCursor(
                continuationQuery(unsupportedVersion)
        );
    }

    /**
     * Changing the position without regenerating
     * the fingerprint must invalidate the cursor.
     *
     * This tests corruption detection, not
     * cryptographic signature verification.
     */
    @Test
    void shouldRejectModifiedContinuationPosition() {

        String cursor = BankAccountCursor.encode(
                BANK_ID,
                firstPageQuery(),
                ACCOUNT_ID
        );

        byte[] decoded =
                Base64.getUrlDecoder().decode(cursor);

        // Byte zero is the format version.
        // Byte one is part of the account UUID.
        decoded[1] ^= 1;

        String modified =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(decoded);

        assertInvalidCursor(
                continuationQuery(modified)
        );
    }

    /**
     * Subsequent page cursors must preserve the
     * original filters while advancing the position.
     */
    @Test
    void shouldGenerateCursorForSubsequentPage() {

        String firstCursor = BankAccountCursor.encode(
                BANK_ID,
                firstPageQuery(),
                ACCOUNT_ID
        );

        UUID secondAccountId = UUID.randomUUID();

        String secondCursor = BankAccountCursor.encode(
                BANK_ID,
                continuationQuery(firstCursor),
                secondAccountId
        );

        assertNotEquals(
                firstCursor,
                secondCursor
        );

        assertEquals(
                secondAccountId,
                BankAccountCursor.decode(
                        BANK_ID,
                        continuationQuery(secondCursor)
                )
        );
    }

    private BankAccountInventoryQuery firstPageQuery() {

        return new BankAccountInventoryQuery(
                BankAccountStatus.ACTIVE,
                BankAccountPurpose.PAYROLL,
                PRODUCT_ID,
                "Payroll",
                2,
                null
        );
    }

    private BankAccountInventoryQuery continuationQuery(
            String cursor
    ) {

        return new BankAccountInventoryQuery(
                BankAccountStatus.ACTIVE,
                BankAccountPurpose.PAYROLL,
                PRODUCT_ID,
                "Payroll",
                2,
                cursor
        );
    }

    private void assertInvalidCursor(
            BankAccountInventoryQuery query
    ) {

        assertThrows(
                InvalidBankAccountQueryException.class,
                () -> BankAccountCursor.decode(
                        BANK_ID,
                        query
                )
        );
    }
}