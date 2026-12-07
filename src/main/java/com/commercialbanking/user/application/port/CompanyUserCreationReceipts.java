package com.commercialbanking.user.application.port;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Adapt the shared command-receipt service; no independent production store here.
 * Use bank/company/actor/route/key digest to serialize concurrent callers.
 * Retain successful receipts for 24 hours and compare the canonical body digest.
 * For a matching retry return its original member ID without invoking create.
 * Reject a changed body with 409. First use invokes create exactly once and saves
 * its ID and HTTP 201 receipt in the caller's transaction. Receipt/audit failure
 * must roll back the member. Never commit separately or retry inside an aborted transaction.
 */
public interface CompanyUserCreationReceipts {
    UUID execute(CompanyUserCreationAuthority.CreationScope scope, String route,
                 byte[] keyDigest, byte[] bodyDigest, Instant now, Supplier<UUID> create);
}