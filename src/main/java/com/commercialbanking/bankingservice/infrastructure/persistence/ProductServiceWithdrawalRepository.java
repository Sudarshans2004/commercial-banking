package com.commercialbanking.bankingservice.infrastructure.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Invalidates account eligibility following withdrawal
 * of bank-owned product-service compatibility.
 *
 * Requirements:
 * FR-009 - Account eligibility prerequisites.
 * FR-024 - Effective authorization.
 * FR-028 - Explicit restoration review.
 * FR-036 - Tenant isolation.
 * FR-037 - Concurrent update protection.
 * FR-038 - Transactional audit integrity.
 *
 * This repository does not modify historical user grants
 * or automatically restore eligibility.
 */
@Repository
public class ProductServiceWithdrawalRepository {

    private final JdbcTemplate jdbcTemplate;

    public ProductServiceWithdrawalRepository(
            JdbcTemplate jdbcTemplate
    ) {

        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Captures the affected resource identity and
     * before/after generations for subsequent auditing.
     */
    public record EligibilityWithdrawal(

            UUID eligibilityId,

            UUID companyId,

            long previousVersion,

            long currentVersion,

            long previousEpoch,

            long currentEpoch,

            String previousReason,

            String currentReason

    ) {
    }

    /*
     * Verify that compatibility has already been withdrawn.
     *
     * The application service must acquire the required
     * parent locks before invoking this operation.
     */
    private static final String LOCK_COMPATIBILITY = """
            SELECT supported
            FROM public.product_service
            WHERE bank_id = ?
              AND account_type_id = ?
              AND service_id = ?
            FOR UPDATE
            """;

    /*
     * Resolve affected eligibility records through the
     * exact company service and company account link.
     *
     * Both paths must belong to the authorized bank.
     *
     * Lock eligible rows before capturing their previous
     * state and applying the withdrawal.
     */
    private static final String WITHDRAW_ELIGIBILITY = """
            WITH affected AS MATERIALIZED (

                SELECT
                    e.id,
                    e.company_id,
                    e.version AS previous_version,
                    e.epoch AS previous_epoch,
                    e.reason AS previous_reason

                FROM public.account_eligibility e

                JOIN public.company_service cs
                  ON cs.id = e.company_service_id
                 AND cs.company_id = e.company_id

                JOIN public.company_account_link cal
                  ON cal.id = e.link_id
                 AND cal.company_id = e.company_id
                 AND cal.bank_id = cs.bank_id

                JOIN public.bank_account ba
                  ON ba.id = cal.account_id
                 AND ba.bank_id = cal.bank_id

                WHERE cs.bank_id = ?
                  AND cs.service_id = ?
                  AND ba.account_type_id = ?
                  AND e.status = 'ELIGIBLE'

                ORDER BY e.id

                FOR UPDATE OF e
            ),

            changed AS (

                UPDATE public.account_eligibility e

                SET status = 'INELIGIBLE',

                    version = e.version + 1,

                    epoch = e.epoch + 1,

                    reason = ?,

                    updated_at = GREATEST(
                        e.updated_at,
                        CAST(? AS timestamptz)
                    )

                FROM affected a

                WHERE e.id = a.id
                  AND e.company_id = a.company_id

                RETURNING

                    e.id AS eligibility_id,

                    e.company_id,

                    a.previous_version,

                    e.version AS current_version,

                    a.previous_epoch,

                    e.epoch AS current_epoch,

                    a.previous_reason,

                    e.reason AS current_reason
            )

            SELECT *
            FROM changed
            ORDER BY eligibility_id
            """;

    /**
     * Withdraws eligibility associated with the exact
     * bank, account product and banking service.
     *
     * Caller requirements:
     *
     * 1. Current Bank Admin authority has been verified.
     * 2. Account product and bank service are locked.
     * 3. Compatibility changed from true to false.
     * 4. The compatibility change has been flushed.
     * 5. Success audits will be written before commit.
     *
     * MANDATORY ensures this operation participates in
     * the same transaction as compatibility withdrawal.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<EligibilityWithdrawal> withdrawEligible(

            UUID bankId,

            UUID accountTypeId,

            UUID serviceId,

            String reason,

            Instant changedAt

    ) {

        Objects.requireNonNull(
                bankId,
                "Bank ID is required"
        );

        Objects.requireNonNull(
                accountTypeId,
                "Account product ID is required"
        );

        Objects.requireNonNull(
                serviceId,
                "Bank service ID is required"
        );

        Objects.requireNonNull(
                changedAt,
                "Withdrawal timestamp is required"
        );

        validateReason(reason);

        /*
         * Fail closed if the compatibility record is
         * missing or still supports the service.
         */
        List<Boolean> compatibility = jdbcTemplate.queryForList(

                LOCK_COMPATIBILITY,

                Boolean.class,

                bankId,

                accountTypeId,

                serviceId
        );

        if (compatibility.size() != 1
                || !Boolean.FALSE.equals(
                compatibility.getFirst()
        )) {

            throw new IllegalStateException(
                    "Withdrawn compatibility is required"
            );
        }

        /*
         * Advance downstream generations and return
         * the changed rows for transactional auditing.
         *
         * Already-ineligible records are not modified.
         */
        List<EligibilityWithdrawal> withdrawals =
                jdbcTemplate.query(

                        WITHDRAW_ELIGIBILITY,

                        (rs, rowNum) -> new EligibilityWithdrawal(

                                rs.getObject(
                                        "eligibility_id",
                                        UUID.class
                                ),

                                rs.getObject(
                                        "company_id",
                                        UUID.class
                                ),

                                rs.getLong("previous_version"),

                                rs.getLong("current_version"),

                                rs.getLong("previous_epoch"),

                                rs.getLong("current_epoch"),

                                rs.getString("previous_reason"),

                                rs.getString("current_reason")
                        ),

                        bankId,

                        serviceId,

                        accountTypeId,

                        reason,

                        changedAt.atOffset(ZoneOffset.UTC)
                );

        return List.copyOf(withdrawals);
    }

    /**
     * Preserve the approved audit reason exactly.
     * Reject invalid text before database access.
     */
    private static void validateReason(String reason) {

        if (reason == null
                || reason.strip().length() < 5
                || reason.length() > 240
                || reason.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(reason)) {

            throw new IllegalArgumentException(
                    "Valid withdrawal reason is required"
            );
        }
    }
}