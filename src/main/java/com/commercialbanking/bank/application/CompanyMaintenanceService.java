package com.commercialbanking.bank.application;

import com.commercialbanking.bank.domain.Company;
import com.commercialbanking.bank.domain.CompanyAddress;
import com.commercialbanking.bank.infrastructure.persistence.CompanyRepository;
import com.commercialbanking.bank.web.CompanyMaintenanceRequest;
import com.commercialbanking.bank.web.CompanyMaintenanceResponse;
import jakarta.persistence.OptimisticLockException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Service
public class CompanyMaintenanceService {

    private final CompanyRepository companyRepository;
    private final BankScopePolicy bankScopePolicy;

    public CompanyMaintenanceService(
            CompanyRepository companyRepository,
            BankScopePolicy bankScopePolicy
    ) {
        this.companyRepository = companyRepository;
        this.bankScopePolicy = bankScopePolicy;
    }

    // Company and address changes commit together.
    // An exception causes the transaction to roll back.
    @Transactional
    public CompanyMaintenanceResponse updateCompany(
            UUID companyId,
            CompanyMaintenanceRequest request
    ) {
        UUID bankId = bankScopePolicy.resolveBankId();

        // The bank ID comes from the verified identity.
        Company company = companyRepository.findByIdAndBankId(companyId, bankId)
                .orElseThrow(() -> new CompanyNotFoundException(companyId));

        // Reject a stale request before modifying managed entities.
        if (!Objects.equals(company.getVersion(), request.expectedVersion())) {
            throw new OptimisticLockException(
                    "Company was modified. Reload it before submitting changes.");
        }

        Instant now = Instant.now();

        CompanyAddress businessAddress = updateBusinessAddress(
                company, request, now);

        CompanyAddress mailingAddress = updateMailingAddress(
                company, request, now);

        company.updateProfile(
                request.dbaName(),
                request.contactName(),
                request.contactEmail(),
                request.contactPhone(),
                businessAddress,
                mailingAddress,
                currentSubject(),
                now,
                request.expectedVersion()
        );

        // Flush executes the SQL and Hibernate's version checks.
        // The response then contains the updated version.
        Company saved = companyRepository.saveAndFlush(company);

        return mapToResponse(saved);
    }

    private CompanyAddress updateBusinessAddress(
            Company company,
            CompanyMaintenanceRequest request,
            Instant now
    ) {
        CompanyAddress address = company.getBusinessAddress();

        boolean supplied = request.businessAddressId() != null
                || request.businessStreet1() != null
                || request.businessStreet2() != null
                || request.businessCity() != null
                || request.businessStateCode() != null
                || request.businessPostalCode() != null;

        // An omitted address retains the existing address.
        if (!supplied) {
            return address;
        }

        verifyAddressId(request.businessAddressId(), address);

        if (address == null) {
            return CompanyAddress.createBusiness(
                    UUID.randomUUID(),
                    company.getId(),
                    request.businessStreet1(),
                    request.businessStreet2(),
                    request.businessCity(),
                    request.businessStateCode(),
                    request.businessPostalCode(),
                    now
            );
        }

        // Update the existing managed address using its current ID.
        address.updateDetails(
                request.businessStreet1(),
                request.businessStreet2(),
                request.businessCity(),
                request.businessStateCode(),
                request.businessPostalCode(),
                now
        );

        return address;
    }

    private CompanyAddress updateMailingAddress(
            Company company,
            CompanyMaintenanceRequest request,
            Instant now
    ) {
        CompanyAddress address = company.getMailingAddress();

        boolean supplied = request.mailingAddressId() != null
                || request.mailingStreet1() != null
                || request.mailingStreet2() != null
                || request.mailingCity() != null
                || request.mailingStateCode() != null
                || request.mailingPostalCode() != null;

        if (!supplied) {
            return address;
        }

        verifyAddressId(request.mailingAddressId(), address);

        if (address == null) {
            return CompanyAddress.createMailing(
                    UUID.randomUUID(),
                    company.getId(),
                    request.mailingStreet1(),
                    request.mailingStreet2(),
                    request.mailingCity(),
                    request.mailingStateCode(),
                    request.mailingPostalCode(),
                    now
            );
        }

        address.updateDetails(
                request.mailingStreet1(),
                request.mailingStreet2(),
                request.mailingCity(),
                request.mailingStateCode(),
                request.mailingPostalCode(),
                now
        );

        return address;
    }

    private void verifyAddressId(
            UUID requestedId,
            CompanyAddress currentAddress
    ) {
        // A supplied ID must identify this company's current address.
        if (requestedId != null
                && (currentAddress == null
                || !requestedId.equals(currentAddress.getId()))) {
            throw new IllegalArgumentException(
                    "Address ID does not match the company's current address");
        }
    }

    private String currentSubject() {
        var authentication = SecurityContextHolder.getContext()
                .getAuthentication();

        if (!(authentication instanceof JwtAuthenticationToken jwt)
                || !authentication.isAuthenticated()
                || jwt.getToken().getSubject() == null) {
            throw new UnauthorizedBankAdminException(
                    "Authenticated bank administrator is required");
        }

        return jwt.getToken().getSubject();
    }

    private CompanyMaintenanceResponse mapToResponse(Company company) {
        CompanyAddress business = company.getBusinessAddress();
        CompanyAddress mailing = company.getMailingAddress();

        var businessResponse =
                new CompanyMaintenanceResponse.BusinessAddressResponse(
                        business.getId(),
                        business.getStreet1(),
                        business.getStreet2(),
                        business.getCity(),
                        business.getStateCode(),
                        business.getPostalCode(),
                        business.getCountryCode()
                );

        CompanyMaintenanceResponse.MailingAddressResponse mailingResponse = null;

        if (mailing != null) {
            mailingResponse =
                    new CompanyMaintenanceResponse.MailingAddressResponse(
                            mailing.getId(),
                            mailing.getStreet1(),
                            mailing.getStreet2(),
                            mailing.getCity(),
                            mailing.getStateCode(),
                            mailing.getPostalCode(),
                            mailing.getCountryCode()
                    );
        }

        return new CompanyMaintenanceResponse(
                company.getId(),
                company.getCustomerRef(),
                company.getLegalName(),
                company.getDbaName(),
                company.getTaxIdRef(),
                company.getEntityType().name(),
                company.getRepresentativeRef(),
                company.getContactName(),
                company.getContactEmail(),
                company.getContactPhone(),
                businessResponse,
                mailingResponse,
                company.getRelationshipStatus().name(),
                company.getDigitalStatus().name(),
                company.getCreatedAt(),
                company.getUpdatedAt(),
                company.getVersion(),
                company.getEpoch()
        );
    }
}