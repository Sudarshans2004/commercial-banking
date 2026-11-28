package com.commercialbanking.user.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.criteria.Predicate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class CompanyUserListingImpl implements CompanyUserListing {
    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public List<CompanyUserEntity> listCompanyUsers(UUID companyId, String status, String search,
                                                    Instant afterCreatedAt, UUID afterId, int limit) {
        java.util.Objects.requireNonNull(companyId, "companyId");
        if (limit < 1 || limit > 101 || (afterCreatedAt == null) != (afterId == null)) {
            throw new IllegalArgumentException("Invalid page boundary");
        }
        var cb = entityManager.getCriteriaBuilder();
        var query = cb.createQuery(CompanyUserEntity.class);
        var member = query.from(CompanyUserEntity.class);
        List<Predicate> conditions = new ArrayList<>();
        conditions.add(cb.equal(member.get("companyId"), companyId));
        if (status != null) {
            conditions.add(cb.equal(member.get("status"), status));
        }
        if (search != null && !search.isEmpty()) {
            String pattern = "%" + search.replace("!", "!!")
                    .replace("%", "!%").replace("_", "!_") + "%";
            conditions.add(cb.or(
                    cb.like(cb.lower(member.get("username")), pattern, '!'),
                    cb.like(cb.lower(member.get("firstName")), pattern, '!'),
                    cb.like(cb.lower(member.get("lastName")), pattern, '!')));
        }
        if (afterId != null) {
            conditions.add(cb.or(
                    cb.greaterThan(member.<Instant>get("createdAt"), afterCreatedAt),
                    cb.and(cb.equal(member.get("createdAt"), afterCreatedAt),
                            cb.greaterThan(member.<UUID>get("id"), afterId))));
        }
        query.select(member).where(conditions.toArray(Predicate[]::new))
                .orderBy(cb.asc(member.get("createdAt")), cb.asc(member.get("id")));
        return entityManager.createQuery(query).setMaxResults(limit).getResultList();
    }
}
