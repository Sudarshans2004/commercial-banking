package com.commercialbanking.user.application.port;

import java.time.Instant;
import java.util.UUID;

/**
 * Append success evidence in the SAME transaction.
 * Throw on failure. No REQUIRES_NEW.
 */
public interface CompanyUserCreationAudit {

    void memberCreated(
            CompanyUserCreationAuthority.CreationScope scope,
            UUID memberId,
            Instant eventAt,
            UUID correlationId
    );
}