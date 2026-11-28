package com.commercialbanking.user.application;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MemberCursorTest {
    private final MemberCursor cursors = new MemberCursor();
    private final UUID company = UUID.randomUUID();
    private final MemberListQuery query = new MemberListQuery("INVITED", "  Alice ", 25);

    @Test
    void preservesAnchorAndBindsScopeAndFilters() {
        UUID anchor = UUID.randomUUID();
        String token = cursors.encode(company, query, anchor);
        assertEquals(anchor, cursors.decode(token, company, query));
        assertThrows(CompanyUserListException.class,
                () -> cursors.decode(token, UUID.randomUUID(), query));
        assertThrows(CompanyUserListException.class,
                () -> cursors.decode(token, company, new MemberListQuery("ACTIVE", "alice", 25)));
        assertThrows(CompanyUserListException.class,
                () -> cursors.decode(token, company, new MemberListQuery("INVITED", "bob", 25)));
        assertEquals(anchor, cursors.decode(token, company, new MemberListQuery("INVITED", "ALICE", 100)));
    }

    @Test
    void rejectsMalformedAndUnknownVersionTokens() {
        for (String token : new String[]{"", " ", "!!!", "a".repeat(500)}) {
            assertThrows(CompanyUserListException.class, () -> cursors.decode(token, company, query));
        }
        byte[] token = java.util.Base64.getUrlDecoder().decode(
                cursors.encode(company, query, UUID.randomUUID()));
        token[0] = 2;
        String unsupported = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(token);
        assertThrows(CompanyUserListException.class, () -> cursors.decode(unsupported, company, query));
    }

    @Test
    void validatesQueryBeforePersistence() {
        for (int size : new int[]{-1, 0, 101}) {
            assertThrows(CompanyUserListException.class, () -> new MemberListQuery(null, null, size));
        }
        assertThrows(CompanyUserListException.class, () -> new MemberListQuery("UNKNOWN", null, 25));
        assertThrows(CompanyUserListException.class, () -> new MemberListQuery(null, "x".repeat(141), 25));
        assertThrows(CompanyUserListException.class, () -> new MemberListQuery(null, "a\nb", 25));
    }
}
