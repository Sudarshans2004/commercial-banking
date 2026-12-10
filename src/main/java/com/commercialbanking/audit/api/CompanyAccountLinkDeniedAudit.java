package com.commercialbanking.audit.api;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Redacted evidence of a denied account link operation.
 *
 * FR-036, FR-038 and BR-038.
 *
 * Only trusted bank and actor scope may be retained.
 * Requested company and link identifiers are excluded.
 */
public record CompanyAccountLinkDeniedAudit(
        UUID bankId,
        String actorRef,
        UUID correlationId,
        Instant eventAt,
        Operation operation,
        DenialReason reason
) {

    public CompanyAccountLinkDeniedAudit {

        Objects.requireNonNull(bankId, "Bank ID is required");
        Objects.requireNonNull(correlationId, "Correlation ID is required");
        Objects.requireNonNull(eventAt, "Event time is required");
        Objects.requireNonNull(operation, "Operation is required");
        Objects.requireNonNull(reason, "Denial reason is required");

        if (actorRef == null
            || actorRef.isBlank()
            || actorRef.length() > 160
            || actorRef.indexOf('\0') >= 0
            || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(actorRef)) {

            throw new IllegalArgumentException(
                    "Invalid audit actor reference"
            );
        }
    }

    public String action() {
        return operation.action;
    }

    public String targetType() {
        return "COMPANY_ACCOUNT_LINK";
    }

    // Restrict audit actions to supported operations.
    public enum Operation {

        CREATE("COMPANY_ACCOUNT_LINK.CREATE"),
        END("COMPANY_ACCOUNT_LINK.END");

        private final String action;

        Operation(String action) {
            this.action = action;
        }
    }

    // Never persist raw exception messages as denial reasons.
    public enum DenialReason {

        ACTION_FORBIDDEN,
        RESOURCE_NOT_FOUND
    }
}