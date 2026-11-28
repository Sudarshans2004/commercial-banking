package com.commercialbanking.user.persistence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface CompanyUserListing {
    List<CompanyUserEntity> listCompanyUsers(
            UUID companyId,
            String status,
            String search,
            Instant afterCreatedAt,
            UUID afterId,
            int limit
    );
}
