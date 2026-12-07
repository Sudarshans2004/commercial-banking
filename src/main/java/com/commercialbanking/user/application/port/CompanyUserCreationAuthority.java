package com.commercialbanking.user.application.port;

import java.util.Objects;
import java.util.UUID;

/**
 * Developer 1 integration port. Revalidate live identity, session/MFA, active
 * member/company and protected primary authority. Derive every value server-side.
 * Hold locks protecting those local parent facts until the caller commits.
 * Missing authentication throws AuthenticationException; denial throws AccessDeniedException.
 */
public interface CompanyUserCreationAuthority {
    CreationScope requireCreationScope();

    /** An authorization result for this command; never accepted as request JSON. */
    record CreationScope(UUID bankId, UUID companyId, String actorRef) {
        public CreationScope {
            Objects.requireNonNull(bankId);
            Objects.requireNonNull(companyId);
            if (actorRef == null || actorRef.isBlank() || actorRef.length() > 160) {
                throw new IllegalArgumentException("Invalid actor reference");
            }
        }
    }
}