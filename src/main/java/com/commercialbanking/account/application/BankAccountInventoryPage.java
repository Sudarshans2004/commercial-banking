package com.commercialbanking.account.application;

import java.util.List;

/**
 * Represents a single page of the authorized bank's
 * source account inventory.
 *
 * This is an internal application result, not the
 * final HTTP response envelope.
 *
 * The controller will later map this result into the
 * existing shared API response contract.
 */
public record BankAccountInventoryPage(

        List<BankAccountInventoryItem> items,

        String nextCursor,

        int pageSize

) {

    public BankAccountInventoryPage {

        // Prevent callers from modifying the returned
        // inventory collection after page construction.
        items = List.copyOf(items);
    }
}