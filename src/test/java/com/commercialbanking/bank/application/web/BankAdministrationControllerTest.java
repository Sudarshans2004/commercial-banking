package com.commercialbanking.bank.application.web;

import com.commercialbanking.bank.application.BankProfileApplicationService;
import com.commercialbanking.bank.application.CompanyRegistrationService;
import com.commercialbanking.bank.application.DuplicateCompanyException;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;
import com.commercialbanking.security.FoundationSecurity;
import com.commercialbanking.bank.web.BankAdministrationController;
import com.commercialbanking.bank.web.BankProfileResponse;
import com.commercialbanking.bank.web.CompanyRegistrationRequest;
import com.commercialbanking.bank.web.CompanyRegistrationResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import com.commercialbanking.bank.application.CompanyMaintenanceService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.commercialbanking.bank.web.BankAdministrationErrors;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.commercialbanking.bank.web.CompanyMaintenanceRequest;
import com.commercialbanking.bank.web.CompanyMaintenanceResponse;
import org.mockito.ArgumentCaptor;
import com.commercialbanking.security.SessionStatusVerifier;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@WebMvcTest(BankAdministrationController.class)
@Import({
        FoundationSecurity.class,
        BankAdministrationErrors.class
})
@TestPropertySource(properties = {
        "app.identity.bank-staff.issuer-uri=https://keycloak/realms/bank-staff",
        "app.identity.company.issuer-uri=https://keycloak/realms/company",
        "app.identity.audience=commercial-banking-api",

        // Isolate MVC and route authorization tests from live
        // identity event integration and Redis-backed sessions.
        // Session enforcement is verified in dedicated security tests.
        "app.identity.events.enabled=false"
})
class BankAdministrationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private BankProfileApplicationService bankProfileService;
    @MockitoBean
    private CompanyMaintenanceService companyMaintenanceService;

    @MockitoBean
    private CompanyRegistrationService companyRegistrationService;
    /**
     * Supplies the session verification dependency required
     * by the shared security configuration.
     *
     * Controller slice tests use synthetic JWT authentication.
     * Actual session verification is tested independently.
     */
    @MockitoBean
    private SessionStatusVerifier sessionStatusVerifier;
    private UUID bankId;
    private Jwt bankStaffJwt;

    @BeforeEach
    void setUp() {
        bankId = UUID.randomUUID();
        bankStaffJwt = testJwt("https://keycloak/realms/bank-staff", "bank-admin-001");
    }

    @Test
    void registerCompany_success_returns201() throws Exception {
        when(companyRegistrationService.registerCompany(any()))
                .thenReturn(validResponse());

        mockMvc.perform(post("/api/bank/companies")
                        .with(jwt().jwt(bankStaffJwt))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequestJson()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerRef").value("CUST-12345"))
                .andExpect(jsonPath("$.digitalStatus").value("PENDING"))
                .andExpect(jsonPath("$.relationshipStatus").value("APPROVED"))
                .andExpect(jsonPath("$.id").exists());
    }

    @Test
    void registerCompany_duplicateCustomerRef_returns409() throws Exception {
        when(companyRegistrationService.registerCompany(any()))
                .thenThrow(new DuplicateCompanyException(
                        "Company already registered for customer reference: CUST-12345"));

        mockMvc.perform(post("/api/bank/companies")
                        .with(jwt().jwt(bankStaffJwt))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequestJson()))
                .andExpect(status().isConflict());
    }

    @Test
    void registerCompany_unauthorizedAdmin_returns403() throws Exception {
        when(companyRegistrationService.registerCompany(any()))
                .thenThrow(new UnauthorizedBankAdminException("Bank Admin not registered"));

        mockMvc.perform(post("/api/bank/companies")
                        .with(jwt().jwt(bankStaffJwt))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequestJson()))
                .andExpect(status().isForbidden());
    }

    @Test
    void registerCompany_invalidRequest_returns400() throws Exception {
        mockMvc.perform(post("/api/bank/companies")
                        .with(jwt().jwt(bankStaffJwt))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void registerCompany_companyToken_returns403() throws Exception {
        Jwt companyJwt = testJwt("https://keycloak/realms/company", "company-user-001");

        mockMvc.perform(post("/api/bank/companies")
                        .with(jwt().jwt(companyJwt))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequestJson()))
                .andExpect(status().isForbidden());
    }

    @Test
    void getBankProfile_success_returns200() throws Exception {
        Instant now = Instant.now();
        when(bankProfileService.getBankProfile())
                .thenReturn(new BankProfileResponse(
                        bankId, "BANK001", "Test Bank", "support@test.com",
                        "admin", now, now, 1L));

        mockMvc.perform(get("/api/bank/profile")
                        .with(jwt().jwt(bankStaffJwt)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bankCode").value("BANK001"));
    }

    /**
     * Builds the application service's response for the controller success test.
     *
     * Version 2 represents the mocked result of updating version 1.
     * Actual database version increments are tested in repository tests.
     */
    private CompanyMaintenanceResponse validMaintenanceResponse(UUID companyId) {
        Instant now = Instant.now();

        return new CompanyMaintenanceResponse(
                companyId,
                "CUST-12345",
                "ABC Manufacturing LLC",
                "ABC Updated",
                "12-3456789",
                "LLC",
                "REP-001",
                "Jane Smith",
                "jane@abc.com",
                "+12125550999",
                new CompanyMaintenanceResponse.BusinessAddressResponse(
                        UUID.randomUUID(),
                        "123 Industrial Blvd",
                        "Suite 400",
                        "New York",
                        "NY",
                        "10001",
                        "US"
                ),
                null,
                "APPROVED",
                "PENDING",
                now,
                now,
                2L,
                1L
        );
    }

    private Jwt testJwt(String issuer, String subject) {
        Instant now = Instant.now();
        return Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .claim("iss", issuer)
                .claim("sub", subject)
                .claim("aud", List.of("commercial-banking-api"))
                .claim("amr", List.of("pwd", "otp"))
                .issuedAt(now.minusSeconds(600))
                .expiresAt(now.plusSeconds(3600))
                .build();
    }

    private String validRequestJson() {
        return """
                {
                  "customerRef": "CUST-12345",
                  "legalName": "ABC Manufacturing LLC",
                  "dbaName": "ABC Mfg",
                  "taxIdRef": "12-3456789",
                  "entityType": "LLC",
                  "representativeRef": "REP-001",
                  "contactName": "John Smith",
                  "contactEmail": "john@abc.com",
                  "contactPhone": "+12125550123",
                  "businessAddress": {
                    "street1": "123 Industrial Blvd",
                    "street2": "Suite 400",
                    "city": "New York",
                    "stateCode": "NY",
                    "postalCode": "10001",
                    "countryCode": "US"
                  }
                }
                """;
    }

    private CompanyRegistrationResponse validResponse() {
        Instant now = Instant.now();
        return new CompanyRegistrationResponse(
                UUID.randomUUID(), "CUST-12345", "ABC Manufacturing LLC", "ABC Mfg",
                "12-3456789", CompanyRegistrationRequest.CompanyEntityType.LLC,
                "REP-001", "John Smith", "john@abc.com", "+12125550123",
                new CompanyRegistrationResponse.BusinessAddressResponse(
                        UUID.randomUUID(), "123 Industrial Blvd", "Suite 400",
                        "New York", "NY", "10001", "US"),
                null,
                "APPROVED", "PENDING", now, now, 1L, 1L
        );
    }
}