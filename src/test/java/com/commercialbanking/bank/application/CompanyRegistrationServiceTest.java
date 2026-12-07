package com.commercialbanking.bank.application;

import com.commercialbanking.bank.domain.Company;
import com.commercialbanking.bank.infrastructure.persistence.CompanyRepository;
import com.commercialbanking.bank.web.CompanyRegistrationRequest;
import com.commercialbanking.bank.web.CompanyRegistrationResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CompanyRegistrationServiceTest {

    @Mock
    private CompanyRepository companyRepository;

    @Mock
    private BankScopePolicy bankScopePolicy;

    @InjectMocks
    private CompanyRegistrationService service;

    private UUID bankId;
    private String subjectRef;
    private Instant now;

    @BeforeEach
    void setUp() {
        bankId = UUID.randomUUID();
        subjectRef = "bank-admin-001";
        now = Instant.now();

        // Mock BankScopePolicy to return bankId
        when(bankScopePolicy.resolveBankId()).thenReturn(bankId);

        // Mock JWT authentication in SecurityContext
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .issuer("https://keycloak/realms/bank-staff")
                .subject(subjectRef)
                .claim("amr", java.util.List.of("pwd", "otp"))
                .build();

        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt)
        );
    }

    @Test
    void registerCompany_success_createsPendingCompany() {
        // Arrange
        CompanyRegistrationRequest request = validRequest();
        when(companyRepository.findByBankIdAndCustomerRef(bankId, request.customerRef()))
                .thenReturn(Optional.empty());

        // Use AtomicReference to capture saved company (lambda-friendly)
        AtomicReference<Company> savedCompanyRef = new AtomicReference<>();
        when(companyRepository.save(any(Company.class))).thenAnswer(inv -> {
            Company saved = inv.getArgument(0);
            savedCompanyRef.set(saved);
            return saved;
        });

        // Act
        CompanyRegistrationResponse response = service.registerCompany(request);

        // Assert
        assertNotNull(response);
        assertEquals(request.customerRef(), response.customerRef());
        assertEquals(request.legalName(), response.legalName());
        assertEquals("APPROVED", response.relationshipStatus());
        assertEquals("PENDING", response.digitalStatus());
        assertNotNull(response.id());
        assertNotNull(response.createdAt());
        assertNull(response.version());
        assertEquals(1L, response.epoch());

        // Verify address IDs generated
        assertNotNull(response.businessAddress());
        assertNotNull(response.businessAddress().id());

        // Verify repository calls
        verify(companyRepository).findByBankIdAndCustomerRef(bankId, request.customerRef());
        verify(companyRepository).save(any(Company.class));
    }

    @Test
    void registerCompany_duplicateCustomerRef_throwsException() {
        // Arrange
        CompanyRegistrationRequest request = validRequest();
        Company existing = mock(Company.class);
        when(companyRepository.findByBankIdAndCustomerRef(bankId, request.customerRef()))
                .thenReturn(Optional.of(existing));

        // Act & Assert
        DuplicateCompanyException ex = assertThrows(
                DuplicateCompanyException.class,
                () -> service.registerCompany(request)
        );
        assertTrue(ex.getMessage().contains(request.customerRef()));

        // Verify no save attempted
        verify(companyRepository, never()).save(any());
    }

    @Test
    void registerCompany_unauthorizedAdmin_throwsException() {
        // Arrange
        when(bankScopePolicy.resolveBankId())
                .thenThrow(new UnauthorizedBankAdminException("Bank Admin not registered"));

        // Act & Assert
        assertThrows(UnauthorizedBankAdminException.class,
                () -> service.registerCompany(validRequest()));
    }

    @Test
    void registerCompany_withMailingAddress_includesInResponse() {
        // Arrange
        CompanyRegistrationRequest request = validRequest();
        request = new CompanyRegistrationRequest(
                request.customerRef(), request.legalName(), request.dbaName(),
                request.taxIdRef(), request.entityType(), request.representativeRef(),
                request.contactName(), request.contactEmail(), request.contactPhone(),
                request.businessAddress(),
                new CompanyRegistrationRequest.MailingAddressRequest(
                        "PO Box 1000", null, "New York", "NY", "10001", "US"
                )
        );
        when(companyRepository.findByBankIdAndCustomerRef(bankId, request.customerRef()))
                .thenReturn(Optional.empty());
        when(companyRepository.save(any(Company.class))).thenAnswer(inv -> inv.getArgument(0));

        // Act
        CompanyRegistrationResponse response = service.registerCompany(request);

        // Assert
        assertNotNull(response.mailingAddress());
        assertEquals("PO Box 1000", response.mailingAddress().street1());
    }

    private CompanyRegistrationRequest validRequest() {
        return new CompanyRegistrationRequest(
                "CUST-12345",
                "ABC Manufacturing LLC",
                "ABC Mfg",
                "12-3456789",
                CompanyRegistrationRequest.CompanyEntityType.LLC,
                "REP-001",
                "John Smith",
                "john@abc.com",
                "+12125550123",
                new CompanyRegistrationRequest.BusinessAddressRequest(
                        "123 Industrial Blvd", "Suite 400", "New York", "NY", "10001", "US"
                ),
                null
        );
    }
}