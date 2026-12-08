package com.commercialbanking.user.security;

import com.commercialbanking.security.CurrentCompanyIdentity;
import com.commercialbanking.user.application.port.CompanyUserCreationAuthority;
import com.commercialbanking.user.persistence.CompanyUserRepository;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class DatabaseCompanyUserCreationAuthority
        implements CompanyUserCreationAuthority {

    private final CurrentCompanyIdentity currentIdentity;
    private final CompanyUserRepository repository;

    public DatabaseCompanyUserCreationAuthority(
            CurrentCompanyIdentity currentIdentity,
            CompanyUserRepository repository) {

        this.currentIdentity = currentIdentity;
        this.repository = repository;
    }

    /**
     * Resolves and protects the administrator's current
     * business authority for a company member creation command.
     *
     * The caller must own the transaction so authorization
     * locks remain held throughout member creation.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public CreationScope requireCreationScope() {

        // STEP 1:
        // Obtain the identity established by shared authentication.
        // Never accept issuer, subject or tenant from request JSON.
        var identity = currentIdentity.requireIdentity();


        // STEP 2:
        // Reuse D2.1 authorization to identify the candidate company.
        // This initial lookup does not yet protect against concurrent
        // changes, so the relevant facts are revalidated below.
        var companyId = repository.findAuthorizedPrimaryCompanyId(
                        identity.issuer(),
                        identity.subject())
                .orElseThrow(
                        DatabaseCompanyUserCreationAuthority::denied);


        // STEP 3:
        // Lock and revalidate the company before accessing
        // the administrator's membership.
        var bankId = repository.lockActiveCompany(companyId)
                .orElseThrow(
                        DatabaseCompanyUserCreationAuthority::denied);


        // STEP 4:
        // Lock and revalidate the authenticated administrator.
        // Prevent concurrent membership suspension or modification
        // of the identity and MFA enrollment state.
        var memberId = repository.lockActiveMember(
                        companyId,
                        identity.issuer(),
                        identity.subject())
                .orElseThrow(
                        DatabaseCompanyUserCreationAuthority::denied);


        // STEP 5:
        // Verify and protect the current primary role binding.
        repository.lockPrimaryUserManagementBinding(
                        companyId,
                        memberId)
                .orElseThrow(
                        DatabaseCompanyUserCreationAuthority::denied);


        // STEP 6:
        // Return server-derived authority information.
        // Use the stable local membership UUID as the actor reference.
        return new CreationScope(
                bankId,
                companyId,
                memberId.toString()
        );
    }

    /**
     * Return a generic denial without revealing which internal
     * authorization condition failed.
     */
    private static AccessDeniedException denied() {

        return new AccessDeniedException(
                "Company administrator authority is required"
        );
    }
}