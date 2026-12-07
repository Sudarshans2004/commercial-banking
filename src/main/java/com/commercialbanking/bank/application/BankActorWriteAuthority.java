package com.commercialbanking.bank.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Revalidates local Bank Admin authority within a business
 * write transaction.
 *
 * Prevents stale administrator state from authorizing
 * a bank-owned mutation.
 *
 * Related requirements: FR-002 and FR-036.
 */
@Component
public class BankActorWriteAuthority {

    private final JdbcTemplate jdbcTemplate;
    private final String bankStaffIssuer;

    public BankActorWriteAuthority(
            JdbcTemplate jdbcTemplate,
            @Value("${app.identity.bank-staff.issuer-uri}")
            String bankStaffIssuer
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.bankStaffIssuer = bankStaffIssuer;
    }

    /**
     * Verifies the current authenticated administrator
     * and protects the local authority record until
     * the enclosing transaction completes.
     *
     * @param actor previously resolved authenticated actor
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireCurrentAuthority(BankActor actor) {

        Objects.requireNonNull(actor, "Bank actor is required");

        Authentication authentication =
                SecurityContextHolder.getContext()
                        .getAuthentication();

        if (!(authentication instanceof
                JwtAuthenticationToken jwtAuthentication)
                || !authentication.isAuthenticated()) {

            throw new UnauthorizedBankAdminException(
                    "Bank Admin access required"
            );
        }

        String issuer =
                jwtAuthentication.getToken().getIssuer() == null
                        ? null
                        : jwtAuthentication.getToken()
                        .getIssuer().toString();

        String subject =
                jwtAuthentication.getToken().getSubject();

        // Recheck the trusted provider and principal binding.
        if (!bankStaffIssuer.equals(issuer)
                || subject == null
                || subject.isBlank()) {

            throw new UnauthorizedBankAdminException(
                    "Bank Admin access required"
            );
        }

        // Read current authority directly from PostgreSQL.
        // FOR SHARE prevents a concurrent update to this
        // administrator record until our transaction completes.
        List<UUID> administrators = jdbcTemplate.queryForList(
                """
                SELECT id
                FROM public.bank_admin
                WHERE id = ?
                  AND bank_id = ?
                  AND issuer = ?
                  AND subject_ref = ?
                  AND status = 'ACTIVE'
                FOR SHARE
                """,
                UUID.class,
                actor.adminId(),
                actor.bankId(),
                issuer,
                subject
        );

        if (administrators.size() != 1) {

            throw new UnauthorizedBankAdminException(
                    "Current Bank Admin authority required"
            );
        }
    }
}