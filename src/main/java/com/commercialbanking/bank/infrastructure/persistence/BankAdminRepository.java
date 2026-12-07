package com.commercialbanking.bank.infrastructure.persistence;

import com.commercialbanking.bank.domain.BankAdmin;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for BankAdmin entity.
 * Supports resolving authenticated principal to local bank authority.
 */
@Repository
public interface BankAdminRepository extends JpaRepository<BankAdmin, UUID> {

    /**
     * Finds a bank administrator by their identity provider reference.
     *
     * @param issuer the OIDC issuer (iss claim)
     * @param subjectRef the OIDC subject (sub claim)
     * @return an optional containing the BankAdmin if found
     */
    Optional<BankAdmin> findByIssuerAndSubjectRef(String issuer, String subjectRef);
}