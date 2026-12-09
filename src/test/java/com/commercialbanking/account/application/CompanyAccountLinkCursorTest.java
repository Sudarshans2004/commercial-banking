package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.CompanyAccountLinkStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies listing query validation and
 * scope-bound continuation cursor behavior.
 */
class CompanyAccountLinkCursorTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID LINK_ID =
            UUID.randomUUID();

    @Test
    void shouldApplyDefaultQueryParameters() {

        var query = CompanyAccountLinkQuery.from(

                COMPANY_ID,

                null,

                null,

                null
        );

        assertEquals(25, query.pageSize());

        assertNull(query.status());

        assertNull(query.cursor());
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 101})
    void shouldRejectInvalidPageSize(int size) {

        assertThrows(

                InvalidCompanyAccountLinkQueryException.class,

                () -> CompanyAccountLinkQuery.from(
                        COMPANY_ID, null, size, null
                )
        );
    }

    @Test
    void shouldAcceptValidStatusFilter() {

        var query = CompanyAccountLinkQuery.from(

                COMPANY_ID, "ENDED", 100, null
        );

        assertEquals(
                CompanyAccountLinkStatus.ENDED,
                query.status()
        );

        assertEquals(100, query.pageSize());
    }

    @Test
    void shouldRejectInvalidLinkStatus() {

        assertThrows(

                InvalidCompanyAccountLinkQueryException.class,

                () -> CompanyAccountLinkQuery.from(
                        COMPANY_ID, "ACTIVE", 25, null
                )
        );
    }

    @Test
    void shouldRejectMissingCompanyId() {

        assertThrows(

                InvalidCompanyAccountLinkQueryException.class,

                () -> CompanyAccountLinkQuery.from(
                        null, null, 25, null
                )
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "invalid", "abc=="})
    void shouldRejectMalformedCursor(String cursor) {

        assertThrows(

                InvalidCompanyAccountLinkQueryException.class,

                () -> query(cursor)
        );
    }

    @Test
    void shouldReturnNullPositionForFirstPage() {

        assertNull(

                CompanyAccountLinkCursor.decode(
                        BANK_ID, query(null)
                )
        );
    }

    @Test
    void shouldEncodeAndDecodeContinuationPosition() {

        String cursor = createCursor();

        assertEquals(66, cursor.length());

        assertEquals(

                LINK_ID,

                CompanyAccountLinkCursor.decode(
                        BANK_ID, query(cursor)
                )
        );
    }

    /**
     * An existing cursor cannot be reused unchanged
     * under another bank's authorized scope.
     */
    @Test
    void shouldRejectDifferentBankScope() {

        assertThrows(

                InvalidCompanyAccountLinkQueryException.class,

                () -> CompanyAccountLinkCursor.decode(

                        UUID.randomUUID(),

                        query(createCursor())
                )
        );
    }

    @Test
    void shouldRejectDifferentCompanyScope() {

        var changedQuery = new CompanyAccountLinkQuery(

                UUID.randomUUID(),

                CompanyAccountLinkStatus.LINKED,

                25,

                createCursor()
        );

        assertThrows(

                InvalidCompanyAccountLinkQueryException.class,

                () -> CompanyAccountLinkCursor.decode(
                        BANK_ID, changedQuery
                )
        );
    }

    @Test
    void shouldRejectChangedStatusFilter() {

        var changedQuery = new CompanyAccountLinkQuery(

                COMPANY_ID,

                CompanyAccountLinkStatus.ENDED,

                25,

                createCursor()
        );

        assertThrows(

                InvalidCompanyAccountLinkQueryException.class,

                () -> CompanyAccountLinkCursor.decode(
                        BANK_ID, changedQuery
                )
        );
    }

    @Test
    void shouldRejectChangedPageSize() {

        var changedQuery = new CompanyAccountLinkQuery(

                COMPANY_ID,

                CompanyAccountLinkStatus.LINKED,

                50,

                createCursor()
        );

        assertThrows(

                InvalidCompanyAccountLinkQueryException.class,

                () -> CompanyAccountLinkCursor.decode(
                        BANK_ID, changedQuery
                )
        );
    }

    /**
     * Changing the stored position without updating
     * its fingerprint must invalidate the cursor.
     */
    @Test
    void shouldRejectModifiedContinuationPosition() {

        byte[] payload = Base64.getUrlDecoder()
                .decode(createCursor());

        payload[1] ^= 1;

        String modified = Base64.getUrlEncoder()

                .withoutPadding()

                .encodeToString(payload);

        assertThrows(

                InvalidCompanyAccountLinkQueryException.class,

                () -> CompanyAccountLinkCursor.decode(
                        BANK_ID, query(modified)
                )
        );
    }

    @Test
    void shouldRejectUnsupportedCursorFormatVersion() {

        byte[] payload = Base64.getUrlDecoder()
                .decode(createCursor());

        payload[0] = 2;

        String modified = Base64.getUrlEncoder()

                .withoutPadding()

                .encodeToString(payload);

        assertThrows(

                InvalidCompanyAccountLinkQueryException.class,

                () -> CompanyAccountLinkCursor.decode(
                        BANK_ID, query(modified)
                )
        );
    }

    private String createCursor() {

        return CompanyAccountLinkCursor.encode(

                BANK_ID,

                query(null),

                LINK_ID
        );
    }

    private CompanyAccountLinkQuery query(String cursor) {

        return new CompanyAccountLinkQuery(

                COMPANY_ID,

                CompanyAccountLinkStatus.LINKED,

                25,

                cursor
        );
    }
}