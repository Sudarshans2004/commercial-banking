package com.commercialbanking.user.application;

import com.commercialbanking.user.application.port.CompanyUserListAuthority;
import com.commercialbanking.user.persistence.CompanyUserEntity;
import com.commercialbanking.user.persistence.CompanyUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CompanyUserListService {
    private final ObjectProvider<CompanyUserListAuthority> authorityProvider;
    private final CompanyUserRepository repository;
    private final MemberCursor cursors;

    public CompanyUserListService(ObjectProvider<CompanyUserListAuthority> authorityProvider,
                                  CompanyUserRepository repository, MemberCursor cursors) {
        this.authorityProvider = authorityProvider;
        this.repository = repository;
        this.cursors = cursors;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Result list(String status, String search, int pageSize, String cursor) {
        CompanyUserListAuthority authority = authorityProvider.getIfAvailable();
        if (authority == null) {
            throw CompanyUserListException.unavailable();
        }
        UUID companyId = authority.requireActivePrimaryCompanyId();
        if (companyId == null) {
            throw CompanyUserListException.unavailable();
        }
        MemberListQuery query = new MemberListQuery(status, search, pageSize);
        Instant afterCreatedAt = null;
        UUID afterId = null;
        if (cursor != null) {
            UUID anchorId = cursors.decode(cursor, companyId, query);
            CompanyUserEntity anchor = repository.findByIdAndCompanyId(anchorId, companyId)
                    .orElseThrow(CompanyUserListException::malformed);
            afterCreatedAt = anchor.getCreatedAt();
            afterId = anchor.getId();
        }
        List<CompanyUserEntity> rows = repository.listCompanyUsers(companyId, query.status(),
                query.search(), afterCreatedAt, afterId, pageSize + 1);
        boolean hasMore = rows.size() > pageSize;
        List<CompanyUserEntity> selected = rows.subList(0, Math.min(pageSize, rows.size()));
        String nextCursor = hasMore
                ? cursors.encode(companyId, query, selected.getLast().getId()) : null;
        return new Result(selected.stream().map(CompanyUserSummary::from).toList(), nextCursor, pageSize);
    }

    public record Result(List<CompanyUserSummary> data, String nextCursor, int pageSize) {}
}
