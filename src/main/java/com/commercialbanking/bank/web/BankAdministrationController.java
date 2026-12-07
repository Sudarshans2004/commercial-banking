package com.commercialbanking.bank.web;

import com.commercialbanking.bank.application.BankProfileApplicationService;
import com.commercialbanking.bank.application.CompanyRegistrationService;
import com.commercialbanking.bank.application.DuplicateCompanyException;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.commercialbanking.bank.application.CompanyMaintenanceService;
import java.util.UUID;
/**
 * REST controller for Bank Administration operations.
 * All endpoints require authenticated Bank Admin with valid bank scope.
 *
 * Base path: /api/bank
 *
 * Security: Protected by FoundationSecurity → multi-issuer JWT + MFA validation
 * Scope: BankScopePolicy resolves bank_id from authenticated principal
 */
@RestController
@RequestMapping("/api/bank")
public class BankAdministrationController {

    private final BankProfileApplicationService bankProfileApplicationService;
    private final CompanyRegistrationService companyRegistrationService;
    private final CompanyMaintenanceService companyMaintenanceService;
    /**
     * Supplies the application services used by bank administration endpoints.
     */
    public BankAdministrationController(
            BankProfileApplicationService bankProfileApplicationService,
            CompanyRegistrationService companyRegistrationService,
            CompanyMaintenanceService companyMaintenanceService
    ) {
        this.bankProfileApplicationService = bankProfileApplicationService;
        this.companyRegistrationService = companyRegistrationService;
        this.companyMaintenanceService = companyMaintenanceService;
    }

    // ============================================================
    // FR-002: Bank Profile (Already Implemented)
    // ============================================================

    /**
     * GET /api/bank/profile
     * Returns the authenticated bank admin's bank profile.
     *
     * Response: 200 OK with BankProfileResponse
     * Errors: 401 Unauthorized, 403 Forbidden (inactive/disabled admin)
     */
    @GetMapping("/profile")
    public ResponseEntity<BankProfileResponse> getBankProfile() {
        BankProfileResponse response = bankProfileApplicationService.getBankProfile();
        return ResponseEntity.ok(response);
    }



    // ============================================================
    // FR-003: Company Registration (NEW)
    // ============================================================

    /**
     * POST /api/bank/companies
     * Registers a new company for the authenticated bank admin's bank.
     *
     * Request Body: CompanyRegistrationRequest (validated)
     * Response: 201 Created with CompanyRegistrationResponse
     *
     * Business Rules:
     * - Bank Admin must be authenticated with valid MFA (FR-001)
     * - Bank scope resolved from JWT (issuer + subject → bank_admin table)
     * - Duplicate (bank_id, customer_ref) → 409 Conflict (BR-003)
     * - Company created with digital_status=PENDING, relationship_status=APPROVED
     * - Exactly one BUSINESS address required; MAILING address optional
     *
     * @param request validated registration request
     * @return 201 Created with company details, or 409 Conflict if duplicate
     */
    @PostMapping("/companies")
    public ResponseEntity<CompanyRegistrationResponse> registerCompany(
            @Valid @RequestBody CompanyRegistrationRequest request) {

        try {
            CompanyRegistrationResponse response = companyRegistrationService.registerCompany(request);
            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        } catch (DuplicateCompanyException e) {
            // FR-003: 409 on duplicate bank/customer reference
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        } catch (UnauthorizedBankAdminException e) {
            // BankScopePolicy throws this if admin not found/inactive
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
    }
    /**
     * Updates the editable profile details of a company.
     *
     * <p>Handles PUT /api/bank/companies/{id}. The application service resolves
     * the authenticated bank administrator's bank and loads the company
     * within that bank's scope.</p>
     *
     * <p>Bean Validation checks the request before service execution.
     * The expected version is checked before changes are applied, and
     * Hibernate checks for concurrent updates when the transaction flushes.</p>
     *
     * @param id company identifier
     * @param request validated company maintenance details
     * @return HTTP 200 with the updated company profile
     */
    @PutMapping("/companies/{id}")
    public ResponseEntity<CompanyMaintenanceResponse> updateCompany(
            @PathVariable("id") UUID id,
            @Valid @RequestBody CompanyMaintenanceRequest request
    ) {
        CompanyMaintenanceResponse response =
                companyMaintenanceService.updateCompany(id, request);

        return ResponseEntity.ok(response);
    }

}