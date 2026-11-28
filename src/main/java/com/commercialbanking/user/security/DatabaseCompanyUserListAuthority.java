package com.commercialbanking.user.security;

import com.commercialbanking.security.CurrentCompanyIdentity;
import com.commercialbanking.user.application.port.CompanyUserListAuthority;
import com.commercialbanking.user.persistence.CompanyUserRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class DatabaseCompanyUserListAuthority
        implements CompanyUserListAuthority {

    private final CurrentCompanyIdentity currentIdentity;
    private final CompanyUserRepository repository;

    public DatabaseCompanyUserListAuthority(
            CurrentCompanyIdentity currentIdentity,
            CompanyUserRepository repository) {

        this.currentIdentity = currentIdentity;
        this.repository = repository;
    }

    @Override
    public UUID requireActivePrimaryCompanyId() {

        CurrentCompanyIdentity.Identity identity =
                currentIdentity.requireIdentity();

        return repository.findAuthorizedPrimaryCompanyId(
                        identity.issuer(),
                        identity.subject())
                .orElseThrow(() -> new AccessDeniedException(
                        "Company administrator authority is required"));
    }
}
