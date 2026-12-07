package com.commercialbanking.common.idempotency;

import java.util.Objects;
import java.util.UUID;

/**
 * Immutable authorization scope for an idempotent command.
 *
 * Identifies the authenticated actor, bank, optional company
 * tenant and server-defined command route.
 *
 * Scope values must be resolved by trusted application
 * services after authorization.
 *
 * Related requirements: FR-036, FR-041 and BR-041.
 *
 * @param bankId authorized bank identifier
 * @param companyId authorized company, or null for bank scope
 * @param actorRef stable authenticated actor reference
 * @param route server-defined command route
 */
public record CommandScope(
        UUID bankId,
        UUID companyId,
        String actorRef,
        String route
) {

    /**
     * Validates mandatory command scope attributes against
     * the command_receipt database constraints.
     */
    public CommandScope {

        Objects.requireNonNull(
                bankId, "Bank ID is required"
        );

        validateText(actorRef, 160, "Actor reference");
        validateText(route, 80, "Command route");
    }

    /**
     * Indicates whether this command operates within
     * bank scope without an individual company tenant.
     *
     * @return true for a bank-scoped command
     */
    public boolean isBankScoped() {
        return companyId == null;
    }

    /**
     * Validates required scope text without altering its
     * identity or silently normalizing its value.
     *
     * @param value scope attribute
     * @param maxLength maximum character count
     * @param field safe field description
     */
    private static void validateText(
            String value,
            int maxLength,
            String field
    ) {

        if (value == null
                || value.isBlank()
                || value.indexOf('\0') >= 0
                || value.codePointCount(
                0, value.length()
        ) > maxLength) {

            throw new IllegalArgumentException(
                    field + " is invalid"
            );
        }
    }
}