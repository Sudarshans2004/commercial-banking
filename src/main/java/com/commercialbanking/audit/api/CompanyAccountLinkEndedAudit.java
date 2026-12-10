package com.commercialbanking.audit.api;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable evidence of successful digital link withdrawal.
 *
 * FR-026, FR-037 and FR-038.
 *
 * The source account remains unchanged. The audit target
 * is the exact digital association that has ended.
 */
public record CompanyAccountLinkEndedAudit(
        UUID bankId,
        UUID companyId,
        String actorRef,
        UUID linkId,
        UUID accountId,
        UUID correlationId,
        Instant eventAt,
        String reason,
        long beforeVersion,
        long afterVersion
) {

    public CompanyAccountLinkEndedAudit {

        Objects.requireNonNull(bankId, "Bank ID is required");
        Objects.requireNonNull(companyId, "Company ID is required");
        Objects.requireNonNull(linkId, "Link ID is required");
        Objects.requireNonNull(accountId, "Account ID is required");
        Objects.requireNonNull(correlationId, "Correlation ID is required");
        Objects.requireNonNull(eventAt, "Event time is required");

        validateText(actorRef, 160, "Actor reference");
        validateText(reason, 240, "Audit reason");

        if (reason.strip().length() < 5) {
            throw new IllegalArgumentException(
                    "Audit reason is too short"
            );
        }

        // A successful withdrawal must increment the link version once.
        if (beforeVersion < 1
            || beforeVersion == Long.MAX_VALUE
            || afterVersion != beforeVersion + 1) {

            throw new IllegalArgumentException(
                    "Invalid account link version transition"
            );
        }
    }

    public String action() {
        return "COMPANY_ACCOUNT_LINK.END";
    }

    public String targetType() {
        return "COMPANY_ACCOUNT_LINK";
    }

    // Withdrawal is the only supported transition.
    public String beforeStatus() {
        return "LINKED";
    }

    public String afterStatus() {
        return "ENDED";
    }

    private static void validateText(
            String value,
            int maxLength,
            String field
    ) {

        if (value == null
            || value.isBlank()
            || value.length() > maxLength
            || value.indexOf('\0') >= 0
            || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(value)) {

            throw new IllegalArgumentException("Invalid " + field);
        }
    }
}