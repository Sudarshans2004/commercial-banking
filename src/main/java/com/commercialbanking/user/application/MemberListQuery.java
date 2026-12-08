package com.commercialbanking.user.application;

import java.util.Locale;
import java.util.Set;

public record MemberListQuery(String status, String search, int pageSize) {
    private static final Set<String> STATUSES =
            Set.of("INVITED", "ACTIVE", "SUSPENDED", "DEACTIVATED");

    public MemberListQuery {
        if (pageSize < 1 || pageSize > 100) {
            throw CompanyUserListException.malformed();
        }
        if (status != null && !STATUSES.contains(status)) {
            throw CompanyUserListException.malformed();
        }
        search = search == null ? "" : search.strip().toLowerCase(Locale.ROOT);
        if (search.length() > 140 || search.codePoints().anyMatch(Character::isISOControl)) {
            throw CompanyUserListException.malformed();
        }
    }
}
