package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.BankAccount;
import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;

import java.util.UUID;

/**
 * Immutable result of successful source account
 * maintenance.
 *
 * Separates the application result from the managed
 * Hibernate entity.
 *
 * Restricted source references, customer ownership
 * references and internal authorization epochs
 * are deliberately excluded.
 */
public record BankAccountMaintenanceResult(

        UUID id,

        UUID accountTypeId,

        String title,

        String lastFour,

        BankAccountPurpose purpose,

        String currency,

        BankAccountStatus status,

        long version

) {

    /**
     * Creates a safe result from the persisted account.
     *
     * Must be called after flushing the mutation so
     * the returned version reflects Hibernate's
     * optimistic-lock increment.
     */
    public static BankAccountMaintenanceResult from(
            BankAccount account
    ) {

        return new BankAccountMaintenanceResult(

                account.getId(),

                account.getAccountTypeId(),

                account.getTitle(),

                account.getLastFour(),

                account.getPurpose(),

                account.getCurrency(),

                account.getStatus(),

                account.getVersion()
        );
    }
}