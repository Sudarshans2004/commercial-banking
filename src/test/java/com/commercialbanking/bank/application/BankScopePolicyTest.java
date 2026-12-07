package com.commercialbanking.bank.application;

import com.commercialbanking.bank.domain.BankAdmin;
import com.commercialbanking.bank.infrastructure.persistence.BankAdminRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for authenticated Bank Admin actor resolution.
 *
 * Verifies trusted issuer enforcement, local identity binding,
 * active administrator checks and backward compatibility.
 *
 * Related requirements: FR-001, FR-036, FR-038 and FR-041.
 */
class BankScopePolicyTest {

    private static final Logger log =
            LoggerFactory.getLogger(BankScopePolicyTest.class);

    private static final String BANK_ISSUER =
            "http://localhost:8180/realms/bank-staff";

    private static final String COMPANY_ISSUER =
            "http://localhost:8180/realms/company";

    private static final String SUBJECT =
            "synthetic-bank-admin";

    private final UUID bankId = UUID.randomUUID();

    private final UUID adminId = UUID.randomUUID();

    private final BankAdminRepository repository =
            mock(BankAdminRepository.class);

    private final BankScopePolicy policy =
            new BankScopePolicy(repository, BANK_ISSUER);

    /**
     * Clears thread-local authentication after each test
     * to prevent security context leakage between tests.
     */
    @AfterEach
    void clearSecurityContext() {

        SecurityContextHolder.clearContext();
    }

    /**
     * Verifies resolution of both bank scope and the
     * local administrator identity.
     */
    @Test
    void resolvesAuthenticatedBankActor() {

        authenticate(BANK_ISSUER, SUBJECT);

        BankAdmin admin = createAdmin("ACTIVE");

        when(repository.findByIssuerAndSubjectRef(
                BANK_ISSUER, SUBJECT
        )).thenReturn(Optional.of(admin));

        BankActor actor = policy.resolveActor();

        assertEquals(bankId, actor.bankId());
        assertEquals(adminId, actor.adminId());

        assertEquals(
                "bank-admin:" + adminId,
                actor.actorRef()
        );

        log.info("Authenticated Bank Admin actor verified");
    }

    /**
     * Verifies that existing callers can continue resolving
     * bank scope through the original method.
     */
    @Test
    void preservesExistingBankScopeResolution() {

        authenticate(BANK_ISSUER, SUBJECT);

        BankAdmin admin = createAdmin("ACTIVE");

        when(repository.findByIssuerAndSubjectRef(
                BANK_ISSUER, SUBJECT
        )).thenReturn(Optional.of(admin));

        assertEquals(bankId, policy.resolveBankId());

        log.info("Existing bank scope interface verified");
    }

    /**
     * Verifies that an absent authentication context
     * cannot resolve Bank Admin authority.
     */
    @Test
    void rejectsMissingAuthentication() {

        SecurityContextHolder.clearContext();

        assertThrows(
                UnauthorizedBankAdminException.class,
                policy::resolveActor
        );

        verifyNoInteractions(repository);

        log.info("Missing authentication correctly rejected");
    }

    /**
     * Verifies that an unauthenticated JWT principal
     * cannot acquire local Bank Admin authority.
     */
    @Test
    void rejectsUnauthenticatedPrincipal() {

        authenticate(BANK_ISSUER, SUBJECT);

        SecurityContextHolder.getContext()
                .getAuthentication()
                .setAuthenticated(false);

        assertThrows(
                UnauthorizedBankAdminException.class,
                policy::resolveActor
        );

        verifyNoInteractions(repository);

        log.info("Unauthenticated principal correctly rejected");
    }

    /**
     * Verifies that a company-realm principal cannot
     * acquire Bank Admin authority.
     */
    @Test
    void rejectsCompanyRealmIdentity() {

        authenticate(COMPANY_ISSUER, SUBJECT);

        assertThrows(
                UnauthorizedBankAdminException.class,
                policy::resolveActor
        );

        verifyNoInteractions(repository);

        log.info("Company-realm identity correctly rejected");
    }

    /**
     * Verifies that a trusted identity without a registered
     * local administrator cannot access bank operations.
     */
    @Test
    void rejectsUnregisteredBankAdmin() {

        authenticate(BANK_ISSUER, SUBJECT);

        when(repository.findByIssuerAndSubjectRef(
                BANK_ISSUER, SUBJECT
        )).thenReturn(Optional.empty());

        assertThrows(
                UnauthorizedBankAdminException.class,
                policy::resolveActor
        );

        log.info("Unregistered Bank Admin correctly rejected");
    }

    /**
     * Verifies that a disabled local administrator cannot
     * perform bank operations.
     */
    @Test
    void rejectsDisabledBankAdmin() {

        authenticate(BANK_ISSUER, SUBJECT);

        BankAdmin admin = createAdmin("DISABLED");

        when(repository.findByIssuerAndSubjectRef(
                BANK_ISSUER, SUBJECT
        )).thenReturn(Optional.of(admin));

        assertThrows(
                UnauthorizedBankAdminException.class,
                policy::resolveActor
        );

        log.info("Disabled Bank Admin correctly rejected");
    }

    /**
     * Verifies that identity resolution requires a
     * nonblank subject claim.
     */
    @Test
    void rejectsMissingSubject() {

        authenticate(BANK_ISSUER, null);

        assertThrows(
                UnauthorizedBankAdminException.class,
                policy::resolveActor
        );

        verifyNoInteractions(repository);

        log.info("Missing JWT subject correctly rejected");
    }

    /**
     * Establishes a synthetic authenticated JWT principal.
     *
     * Bypasses actual token decoding intentionally because
     * these tests focus on application-level identity mapping.
     *
     * @param issuer synthetic identity-provider issuer
     * @param subject synthetic identity-provider subject
     */
    private void authenticate(
            String issuer,
            String subject
    ) {

        Jwt.Builder builder = Jwt.withTokenValue(
                        "synthetic-test-token"
                )
                .header("alg", "RS256")
                .issuer(issuer);

        if (subject != null) {
            builder.subject(subject);
        }

        Jwt jwt = builder.build();

        JwtAuthenticationToken authentication =
                new JwtAuthenticationToken(
                        jwt,
                        List.of()
                );

        SecurityContext context =
                SecurityContextHolder.createEmptyContext();

        context.setAuthentication(authentication);

        SecurityContextHolder.setContext(context);
    }

    /**
     * Creates a synthetic local Bank Admin record.
     *
     * @param status simulated administrator status
     * @return local administrator test fixture
     */
    private BankAdmin createAdmin(String status) {

        Instant now = Instant.parse(
                "2026-12-03T10:00:00Z"
        );

        return new BankAdmin(
                adminId,
                bankId,
                BANK_ISSUER,
                SUBJECT,
                "Test Bank Admin",
                status,
                now,
                now
        );
    }
}