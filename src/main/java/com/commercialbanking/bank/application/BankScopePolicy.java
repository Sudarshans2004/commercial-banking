package com.commercialbanking.bank.application;

import com.commercialbanking.bank.domain.BankAdmin;
import com.commercialbanking.bank.infrastructure.persistence.BankAdminRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Resolves authenticated bank-staff identities into
 * application-managed Bank Admin authority.
 *
 * Ensures the caller belongs to the trusted bank-staff
 * issuer and has an active local administrator record.
 *
 * Bank scope and actor identity are derived from trusted
 * server-side data rather than client-supplied identifiers.
 *
 * Related requirements: FR-001, FR-036, FR-038 and FR-041.
 */
@Component
public class BankScopePolicy {

    private final BankAdminRepository bankAdminRepository;

    private final String bankStaffIssuer;

    /**
     * Creates the bank authorization scope resolver.
     *
     * @param bankAdminRepository administrator persistence
     * @param bankStaffIssuer trusted bank-staff issuer URI
     */
    public BankScopePolicy(
            BankAdminRepository bankAdminRepository,
            @Value("${app.identity.bank-staff.issuer-uri}")
            String bankStaffIssuer
    ) {

        this.bankAdminRepository = bankAdminRepository;
        this.bankStaffIssuer = bankStaffIssuer;
    }

    /**
     * Resolves the bank associated with the authenticated
     * and active Bank Admin.
     *
     * Preserves the existing interface used by bank
     * profile, company and product listing services.
     *
     * @return authorized bank identifier
     */
    public UUID resolveBankId() {

        return resolveActor().bankId();
    }

    /**
     * Resolves the complete authenticated Bank Admin context.
     *
     * The JWT issuer and subject are matched against the
     * local administrator record. Only active administrators
     * belonging to the trusted bank-staff realm are accepted.
     *
     * @return resolved bank and administrator identity
     * @throws UnauthorizedBankAdminException when local
     *         Bank Admin authority cannot be established
     */
    public BankActor resolveActor() {

        Authentication authentication =
                SecurityContextHolder.getContext()
                        .getAuthentication();

        // Require an authenticated JWT-based principal.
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

        String subjectRef =
                jwtAuthentication.getToken().getSubject();

        // Both identity claims are required for local binding.
        if (issuer == null
                || issuer.isBlank()
                || subjectRef == null
                || subjectRef.isBlank()) {

            throw new UnauthorizedBankAdminException(
                    "Bank Admin identity is incomplete"
            );
        }

        // Company-realm identities must never acquire
        // Bank Admin authority.
        if (!bankStaffIssuer.equals(issuer)) {

            throw new UnauthorizedBankAdminException(
                    "Bank-staff identity required"
            );
        }

        // Resolve the trusted external principal to its
        // local administrator record.
        BankAdmin admin = bankAdminRepository
                .findByIssuerAndSubjectRef(
                        issuer,
                        subjectRef
                )
                .orElseThrow(() ->
                        new UnauthorizedBankAdminException(
                                "Bank Admin access required"
                        )
                );

        // Disabled administrators cannot perform operations.
        if (!admin.isActive()) {

            throw new UnauthorizedBankAdminException(
                    "Bank Admin access required"
            );
        }

        // Fail closed if the local identity is incomplete.
        if (admin.getBankId() == null
                || admin.getId() == null) {

            throw new UnauthorizedBankAdminException(
                    "Bank Admin authority is incomplete"
            );
        }

        // Return identifiers derived exclusively from
        // the authenticated local administrator record.
        return new BankActor(
                admin.getBankId(),
                admin.getId()
        );
    }
}