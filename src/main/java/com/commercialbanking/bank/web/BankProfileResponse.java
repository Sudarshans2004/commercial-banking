package com.commercialbanking.bank.web;

import com.commercialbanking.bank.domain.Bank;
import java.time.Instant;
import java.util.UUID;

/**
 * Response DTO for bank profile retrieval.
 * Exposes only read-only profile fields — never the JPA entity directly.
 */
public record BankProfileResponse(
        UUID id,
        String bankCode,
        String legalName,
        String supportEmail,
        String createdBy,
        Instant createdAt,
        Instant updatedAt,
        Long version
) {

    /**
     * Maps a Bank entity to a response DTO.
     *
     * @param bank the bank entity
     * @return the response DTO
     */
    public static BankProfileResponse fromEntity(Bank bank) {
        return new BankProfileResponse(
                bank.getId(),
                bank.getBankCode(),
                bank.getLegalName(),
                bank.getSupportEmail(),
                bank.getCreatedBy(),
                bank.getCreatedAt(),
                bank.getUpdatedAt(),
                bank.getVersion()
        );
    }
}