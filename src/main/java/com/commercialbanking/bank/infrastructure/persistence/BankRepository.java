
package com.commercialbanking.bank.infrastructure.persistence;

import com.commercialbanking.bank.domain.Bank;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.UUID;

/**
 * Repository for Bank aggregate root.
 * Provides access to bank profile data.
 */
@Repository
public interface BankRepository extends JpaRepository<Bank, UUID> {
    // Basic lookup and save operations are inherited from JpaRepository
}