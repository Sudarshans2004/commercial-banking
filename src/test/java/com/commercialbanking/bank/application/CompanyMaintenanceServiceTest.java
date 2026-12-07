package com.commercialbanking.bank.application;

import com.commercialbanking.bank.domain.Company;
import com.commercialbanking.bank.domain.CompanyAddress;
import com.commercialbanking.bank.infrastructure.persistence.CompanyRepository;
import com.commercialbanking.bank.web.CompanyMaintenanceRequest;
import com.commercialbanking.bank.web.CompanyMaintenanceResponse;
import jakarta.persistence.OptimisticLockException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Unit tests for FR-004 Company Maintenance.
 *
 * <p>Uses real domain objects and mocked persistence dependencies
 * to verify service behavior and bank-scoped repository access.</p>
 *
 * <p>Database version increments and transaction rollback require
 * separate persistence integration tests.</p>
 */
@ExtendWith(MockitoExtension.class)
class CompanyMaintenanceServiceTest {

    @Mock
    private CompanyRepository companyRepository;

    @Mock
    private BankScopePolicy bankScopePolicy;

    @InjectMocks
    private CompanyMaintenanceService service;

    private UUID bankId;
    private UUID companyId;
    private Company company;

    @BeforeEach
    void setUp() {
        bankId = UUID.randomUUID();
        companyId = UUID.randomUUID();

        Instant now = Instant.now();

        CompanyAddress address = CompanyAddress.createBusiness(
                UUID.randomUUID(),
                companyId,
                "123 Industrial Blvd",
                "Suite 400",
                "New York",
                "NY",
                "10001",
                now
        );

        company = Company.register(
                companyId,
                bankId,
                "CUST-12345",
                "ABC Manufacturing LLC",
                "ABC Mfg",
                "12-3456789",
                Company.EntityType.LLC,
                "REP-001",
                "John Smith",
                "john@abc.com",
                "+12125550123",
                address,
                null,
                "bank-admin-001",
                now
        );

        // Simulate a company already loaded from the database.
        // Hibernate normally populates this field during persistence.
        ReflectionTestUtils.setField(company, "version", 1L);

        Jwt token = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .claim("iss", "https://keycloak/realms/bank-staff")
                .claim("sub", "bank-admin-001")
                .claim("amr", List.of("pwd", "otp"))
                .build();

        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(
                new JwtAuthenticationToken(token, List.of())
        );
        SecurityContextHolder.setContext(context);
    }

    @AfterEach
    void tearDown() {
        // Prevent authentication from leaking into another test.
        SecurityContextHolder.clearContext();
    }

    /**
     * Updates editable profile fields and retains omitted addresses.
     */
    @Test
    void updateCompany_success_updatesProfileAndRetainsAddress() {
        when(bankScopePolicy.resolveBankId()).thenReturn(bankId);
        when(companyRepository.findByIdAndBankId(companyId, bankId))
                .thenReturn(Optional.of(company));
        when(companyRepository.saveAndFlush(company))
                .thenReturn(company);

        UUID originalAddressId = company.getBusinessAddress().getId();

        CompanyMaintenanceResponse response =
                service.updateCompany(companyId, validRequest(1L));

        assertAll(
                () -> assertEquals(companyId, response.id()),
                () -> assertEquals("New DBA", response.dbaName()),
                () -> assertEquals("Jane Doe", response.contactName()),
                () -> assertEquals("jane@abc.com", response.contactEmail()),
                () -> assertEquals("+12125550999", response.contactPhone()),
                () -> assertEquals(originalAddressId, response.businessAddress().id()),
                () -> assertNull(response.mailingAddress()),
                () -> assertEquals("CUST-12345", response.customerRef()),
                () -> assertEquals("ABC Manufacturing LLC", response.legalName()),
                () -> assertEquals(1L, response.epoch())
        );

        verify(companyRepository).findByIdAndBankId(companyId, bankId);
        verify(companyRepository).saveAndFlush(company);
    }

    /**
     * Rejects a stale version before changing the loaded entity.
     */
    @Test
    void updateCompany_staleVersion_rejectsUpdate() {
        when(bankScopePolicy.resolveBankId()).thenReturn(bankId);
        when(companyRepository.findByIdAndBankId(companyId, bankId))
                .thenReturn(Optional.of(company));

        assertThrows(
                OptimisticLockException.class,
                () -> service.updateCompany(companyId, validRequest(99L))
        );

        assertEquals("ABC Mfg", company.getDbaName());
        assertEquals("John Smith", company.getContactName());

        verify(companyRepository, never()).saveAndFlush(any(Company.class));
    }

    /**
     * Returns the same application error whenever the scoped lookup
     * finds no company, including a company outside the current bank.
     */
    @Test
    void updateCompany_missingWithinBank_throwsCompanyNotFound() {
        when(bankScopePolicy.resolveBankId()).thenReturn(bankId);
        when(companyRepository.findByIdAndBankId(companyId, bankId))
                .thenReturn(Optional.empty());

        assertThrows(
                CompanyNotFoundException.class,
                () -> service.updateCompany(companyId, validRequest(1L))
        );

        verify(companyRepository).findByIdAndBankId(companyId, bankId);
        verify(companyRepository, never()).saveAndFlush(any(Company.class));
    }

    /**
     * Stops before repository access when bank administrator
     * verification fails.
     */
    @Test
    void updateCompany_unauthorizedAdmin_doesNotAccessRepository() {
        when(bankScopePolicy.resolveBankId())
                .thenThrow(new UnauthorizedBankAdminException(
                        "Bank Admin not registered"));

        assertThrows(
                UnauthorizedBankAdminException.class,
                () -> service.updateCompany(companyId, validRequest(1L))
        );

        verifyNoInteractions(companyRepository);
    }

    private CompanyMaintenanceRequest validRequest(long expectedVersion) {
        return new CompanyMaintenanceRequest(
                "New DBA",
                "Jane Doe",
                "jane@abc.com",
                "+12125550999",

                // Business address omitted.
                null, null, null, null, null, null,

                // Mailing address omitted.
                null, null, null, null, null, null,

                expectedVersion
        );
    }
    /**
     * Updates the existing business address while preserving its identity
     * and association with the company.
     */
    @Test
    void updateCompany_businessAddress_updatesExistingAddress() {
        when(bankScopePolicy.resolveBankId()).thenReturn(bankId);
        when(companyRepository.findByIdAndBankId(companyId, bankId))
                .thenReturn(Optional.of(company));
        when(companyRepository.saveAndFlush(company)).thenReturn(company);

        CompanyAddress originalAddress = company.getBusinessAddress();
        UUID originalAddressId = originalAddress.getId();
        Instant originalCreatedAt = originalAddress.getCreatedAt();

        CompanyMaintenanceRequest request = new CompanyMaintenanceRequest(
                "New DBA",
                "Jane Doe",
                "jane@abc.com",
                "+12125550999",

                // Complete replacement values for the existing business address.
                originalAddressId,
                "456 New St",
                "Suite 500",
                "Boston",
                "MA",
                "02101",

                // Mailing address omitted.
                null, null, null, null, null, null,

                1L
        );

        CompanyMaintenanceResponse response =
                service.updateCompany(companyId, request);

        assertAll(
                () -> assertSame(originalAddress, company.getBusinessAddress()),
                () -> assertEquals(originalAddressId, response.businessAddress().id()),
                () -> assertEquals(companyId, originalAddress.getCompanyId()),
                () -> assertEquals(originalCreatedAt, originalAddress.getCreatedAt()),
                () -> assertEquals("456 New St", response.businessAddress().street1()),
                () -> assertEquals("Suite 500", response.businessAddress().street2()),
                () -> assertEquals("Boston", response.businessAddress().city()),
                () -> assertEquals("MA", response.businessAddress().stateCode()),
                () -> assertEquals("02101", response.businessAddress().postalCode())
        );

        verify(companyRepository).saveAndFlush(company);
    }

    /**
     * Creates a mailing address when the company has none and the request
     * supplies complete mailing address details.
     */
    @Test
    void updateCompany_newMailingAddress_createsAddressForCompany() {
        when(bankScopePolicy.resolveBankId()).thenReturn(bankId);
        when(companyRepository.findByIdAndBankId(companyId, bankId))
                .thenReturn(Optional.of(company));
        when(companyRepository.saveAndFlush(company)).thenReturn(company);

        UUID originalBusinessAddressId = company.getBusinessAddress().getId();

        CompanyMaintenanceRequest request = new CompanyMaintenanceRequest(
                "New DBA",
                "Jane Doe",
                "jane@abc.com",
                "+12125550999",

                // Business address omitted.
                null, null, null, null, null, null,

                // New mailing address. Its ID is generated by the service.
                null,
                "PO Box 1000",
                null,
                "New York",
                "NY",
                "10001",

                1L
        );

        CompanyMaintenanceResponse response =
                service.updateCompany(companyId, request);

        assertNotNull(response.mailingAddress());

        CompanyAddress mailingAddress = company.getMailingAddress();

        assertAll(
                () -> assertNotNull(response.mailingAddress().id()),
                () -> assertEquals(mailingAddress.getId(), response.mailingAddress().id()),
                () -> assertEquals(companyId, mailingAddress.getCompanyId()),
                () -> assertEquals(
                        CompanyAddress.AddressKind.MAILING,
                        mailingAddress.getKind()
                ),
                () -> assertEquals("PO Box 1000", response.mailingAddress().street1()),
                () -> assertEquals("US", response.mailingAddress().countryCode()),
                () -> assertEquals(
                        originalBusinessAddressId,
                        response.businessAddress().id()
                )
        );

        verify(companyRepository).saveAndFlush(company);
    }

    /**
     * Rejects a supplied address ID that does not match the company's
     * current business address.
     */
    @Test
    void updateCompany_mismatchedBusinessAddressId_rejectsUpdate() {
        when(bankScopePolicy.resolveBankId()).thenReturn(bankId);
        when(companyRepository.findByIdAndBankId(companyId, bankId))
                .thenReturn(Optional.of(company));

        CompanyAddress originalAddress = company.getBusinessAddress();

        CompanyMaintenanceRequest request = new CompanyMaintenanceRequest(
                "New DBA",
                "Jane Doe",
                "jane@abc.com",
                "+12125550999",

                // ID differs from this company's existing business address.
                UUID.randomUUID(),
                "456 New St",
                "Suite 500",
                "Boston",
                "MA",
                "02101",

                null, null, null, null, null, null,

                1L
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.updateCompany(companyId, request)
        );

        assertAll(
                () -> assertSame(originalAddress, company.getBusinessAddress()),
                () -> assertEquals("123 Industrial Blvd", originalAddress.getStreet1()),
                () -> assertEquals("ABC Mfg", company.getDbaName())
        );

        verify(companyRepository, never()).saveAndFlush(any(Company.class));
    }
}