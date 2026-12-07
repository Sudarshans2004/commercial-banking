package com.commercialbanking.bank.application;

import com.commercialbanking.bank.domain.Company;
import com.commercialbanking.bank.domain.CompanyAddress;
import com.commercialbanking.bank.infrastructure.persistence.CompanyRepository;
import com.commercialbanking.bank.web.CompanyRegistrationRequest;
import com.commercialbanking.bank.web.CompanyRegistrationResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.UUID;

/**
 * Application service for company registration (FR-003).
 * Orchestrates: scope validation → duplicate check → entity creation → persistence → response mapping.
 *
 * Business Flow:
 * 1. Resolve bank ID from authenticated Bank Admin (via BankScopePolicy)
 * 2. Check for duplicate (bank_id, customer_ref) → 409 if exists
 * 3. Create Company entity with PENDING digital status, APPROVED relationship
 * 4. Persist (cascade saves addresses)
 * 5. Map to response DTO
 */
@Service
public class CompanyRegistrationService {

    private final CompanyRepository companyRepository;
    private final BankScopePolicy bankScopePolicy;

    public CompanyRegistrationService(CompanyRepository companyRepository,
                                      BankScopePolicy bankScopePolicy) {
        this.companyRepository = companyRepository;
        this.bankScopePolicy = bankScopePolicy;
    }

    /**
     * Registers a new company for the authenticated bank admin.
     *
     * @param request validated registration request
     * @return registration response with server-generated ID
     * @throws DuplicateCompanyException if (bank_id, customer_ref) already exists
     * @throws UnauthorizedBankAdminException if caller lacks bank scope
     */
    @Transactional
    public CompanyRegistrationResponse registerCompany(CompanyRegistrationRequest request) {
        // 1. Resolve bank scope from authenticated principal (FR-001 authentication already done)
        UUID bankId = bankScopePolicy.resolveBankId();
        String createdBy = extractSubjectRef();  // JWT subject from Keycloak
        Instant now = Instant.now();

        // 2. Check for duplicate customer reference within this bank (BR-003)
        if (companyRepository.findByBankIdAndCustomerRef(bankId, request.customerRef()).isPresent()) {
            throw DuplicateCompanyException.forCustomerRef(request.customerRef());
        }

        // 3. Create business address (required per FR-003)
        UUID businessAddressId = UUID.randomUUID();
        CompanyAddress businessAddress = CompanyAddress.createBusiness(
                businessAddressId, null,  // companyId set by JPA cascade
                request.businessAddress().street1(),
                request.businessAddress().street2(),
                request.businessAddress().city(),
                request.businessAddress().stateCode(),
                request.businessAddress().postalCode(),
                now
        );

        // 4. Create mailing address (optional)
        CompanyAddress mailingAddress = null;
        if (request.mailingAddress() != null) {
            UUID mailingAddressId = UUID.randomUUID();
            mailingAddress = CompanyAddress.createMailing(
                    mailingAddressId, null,
                    request.mailingAddress().street1(),
                    request.mailingAddress().street2(),
                    request.mailingAddress().city(),
                    request.mailingAddress().stateCode(),
                    request.mailingAddress().postalCode(),
                    now
            );
        }

        // 5. Create company entity via factory method (enforces business rules)
        UUID companyId = UUID.randomUUID();
        Company company = Company.register(
                companyId,
                bankId,
                request.customerRef(),
                request.legalName(),
                request.dbaName(),
                request.taxIdRef(),
                Company.EntityType.valueOf(request.entityType().name()),
                request.representativeRef(),
                request.contactName(),
                request.contactEmail(),
                request.contactPhone(),
                businessAddress,
                mailingAddress,
                createdBy,
                now
        );

        // 6. Persist (cascade saves addresses via Company.address relationships)
        Company saved = companyRepository.save(company);

        // 7. Map to response DTO
        return mapToResponse(saved);
    }

    /**
     * Extracts the Keycloak subject (sub claim) from the JWT authentication.
     * Used as created_by audit field.
     */
    private String extractSubjectRef() {
        var authentication = org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication();
        if (authentication instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken jwtAuth) {
            return jwtAuth.getToken().getSubject();
        }
        return "unknown";
    }

    /**
     * Maps persisted Company entity to response DTO.
     */
    private CompanyRegistrationResponse mapToResponse(Company company) {
        // Build business address response
        CompanyRegistrationResponse.BusinessAddressResponse businessAddrResp = null;
        if (company.getBusinessAddress() != null) {
            var ba = company.getBusinessAddress();
            businessAddrResp = new CompanyRegistrationResponse.BusinessAddressResponse(
                    ba.getId(), ba.getStreet1(), ba.getStreet2(), ba.getCity(),
                    ba.getStateCode(), ba.getPostalCode(), ba.getCountryCode()
            );
        }

        // Build mailing address response (optional)
        CompanyRegistrationResponse.MailingAddressResponse mailingAddrResp = null;
        if (company.getMailingAddress() != null) {
            var ma = company.getMailingAddress();
            mailingAddrResp = new CompanyRegistrationResponse.MailingAddressResponse(
                    ma.getId(), ma.getStreet1(), ma.getStreet2(), ma.getCity(),
                    ma.getStateCode(), ma.getPostalCode(), ma.getCountryCode()
            );
        }

        return new CompanyRegistrationResponse(
                company.getId(),
                company.getCustomerRef(),
                company.getLegalName(),
                company.getDbaName(),
                company.getTaxIdRef(),
                CompanyRegistrationRequest.CompanyEntityType.valueOf(company.getEntityType().name()),
                company.getRepresentativeRef(),
                company.getContactName(),
                company.getContactEmail(),
                company.getContactPhone(),
                businessAddrResp,
                mailingAddrResp,
                company.getRelationshipStatus().name(),  // "APPROVED"
                company.getDigitalStatus().name(),       // "PENDING"
                company.getCreatedAt(),
                company.getUpdatedAt(),
                company.getVersion(),
                company.getEpoch()
        );
    }
}