package com.commercialbanking.account.application;

import java.util.List;

/**
 * Immutable application-level page of company
 * account link projections.
 *
 * nextCursor is null when no additional page exists.
 *
 * No unscoped totals or internal persistence
 * entities are returned.
 */
public record CompanyAccountLinkPage(

        List<CompanyAccountLinkItem> items,

        String nextCursor,

        int pageSize

) {

    public CompanyAccountLinkPage {

        // Prevent callers from modifying returned page data.
        items = List.copyOf(items);
    }
}
