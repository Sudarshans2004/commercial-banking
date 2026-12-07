package com.commercialbanking.bank.application;

import com.commercialbanking.bank.domain.Bank;
import com.commercialbanking.bank.infrastructure.persistence.BankRepository;
import com.commercialbanking.bank.web.BankProfileResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

/**
 * Application service for bank profile operations.
 * Handles business logic for retrieving the authorized bank profile.
 */
@Service
public class BankProfileApplicationService {

    private final BankRepository bankRepository;
    private final BankScopePolicy bankScopePolicy;

    public BankProfileApplicationService(BankRepository bankRepository, BankScopePolicy bankScopePolicy) {
        this.bankRepository = bankRepository;
        this.bankScopePolicy = bankScopePolicy;
    }

    /**
     * Retrieves the bank profile for the currently authenticated bank admin.
     *
     * @return BankProfileResponse containing the bank profile information
     * @throws UnauthorizedBankAdminException if the caller is not authorized
     */
    @Transactional(readOnly = true)
    public BankProfileResponse getBankProfile() {
        // 1. Resolve the bank ID from the security context
        UUID bankId = bankScopePolicy.resolveBankId();

        // 2. Retrieve the bank entity using the resolved scope
        Bank bank = bankRepository.findById(bankId)
                .orElseThrow(() -> new IllegalStateException("Bank profile not found for authorized bank ID: " + bankId));

        // 3. Map to DTO and return
        return BankProfileResponse.fromEntity(bank);
    }
}