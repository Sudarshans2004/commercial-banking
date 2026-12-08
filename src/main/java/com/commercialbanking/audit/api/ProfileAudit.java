package com.commercialbanking.audit.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable audit evidence for a successful company user
 * profile modification.
 *
 * The event records tenant information, the authenticated actor,
 * the affected member and the entity version transition.
 *
 * Actual contact values are intentionally excluded to prevent
 * unnecessary storage of personally identifiable information.
 *
 * Related requirements: FR-038, BR-038 and AT-038.
 */
public record ProfileAudit(

        // Tenant identifiers for audit isolation and traceability.
        UUID bank,
        UUID company,

        // Authenticated administrator performing the operation.
        String actor,

        // Company user whose profile was modified.
        UUID member,

        // Links the audit event to the originating request.
        UUID correlation,

        // Timestamp of the profile modification.
        Instant at,

        // Entity version before the profile update.
        long previous,

        // Entity version after Hibernate flushes the update.
        long current,

        // Indicates whether the first name was changed.
        boolean first,

        // Indicates whether the last name was changed.
        boolean last,

        // Indicates whether the phone number was changed.
        boolean phone

) {
}
