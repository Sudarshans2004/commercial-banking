package com.commercialbanking.bankingservice.application;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.ProductServiceChangedAudit;
import com.commercialbanking.audit.api.ProductServiceChangedAudit.CompatibilityState;
import com.commercialbanking.audit.api.ProductServiceChangedAudit.EligibilityChange;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;

import com.commercialbanking.bankingservice.domain.ProductService;

import com.commercialbanking.bankingservice.domain.policy.ProductServiceMutationPolicy;
import com.commercialbanking.bankingservice.domain.policy.ProductServiceMutationPolicy.Decision;
import com.commercialbanking.bankingservice.domain.policy.ProductServicePrecondition;

import com.commercialbanking.bankingservice.infrastructure.persistence.ProductServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.ProductServiceWithdrawalRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Application service for bank-owned product-service
 * compatibility management.
 *
 * Requirements:
 * FR-009 - Compatibility prerequisites.
 * FR-028 - Explicit restoration review.
 * FR-036 - Bank isolation.
 * FR-037 - Concurrent update protection.
 * FR-038 - Transactional audit integrity.
 *
 * All successful business mutations, downstream
 * invalidations and audit records participate in
 * one database transaction.
 */
@Service
public class ProductServiceCompatibilityService {

    private final BankScopePolicy bankScopePolicy;

    private final BankActorWriteAuthority writeAuthority;

    private final ProductServiceParentLocker parentLocker;

    private final ProductServiceMutationPolicy mutationPolicy;

    private final ProductServiceRepository repository;

    private final ProductServiceWithdrawalRepository withdrawalRepository;

    private final AuditPort auditPort;

    public ProductServiceCompatibilityService(

            BankScopePolicy bankScopePolicy,

            BankActorWriteAuthority writeAuthority,

            ProductServiceParentLocker parentLocker,

            ProductServiceMutationPolicy mutationPolicy,

            ProductServiceRepository repository,

            ProductServiceWithdrawalRepository withdrawalRepository,

            AuditPort auditPort

    ) {

        this.bankScopePolicy = bankScopePolicy;

        this.writeAuthority = writeAuthority;

        this.parentLocker = parentLocker;

        this.mutationPolicy = mutationPolicy;

        this.repository = repository;

        this.withdrawalRepository = withdrawalRepository;

        this.auditPort = auditPort;
    }

    /**
     * Creates or maintains compatibility for an exact
     * bank-owned account product and service.
     *
     * No client-supplied bank scope is accepted.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ProductServiceCompatibilityResult changeCompatibility(

            UUID accountTypeId,

            UUID serviceId,

            ProductServiceCompatibilityCommand command,

            ProductServicePrecondition precondition,

            UUID correlationId

    ) {

        Objects.requireNonNull(
                accountTypeId,
                "Account product ID is required"
        );

        Objects.requireNonNull(
                serviceId,
                "Bank service ID is required"
        );

        Objects.requireNonNull(
                command,
                "Compatibility command is required"
        );

        Objects.requireNonNull(
                precondition,
                "Compatibility precondition is required"
        );

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        /*
         * 1. Resolve trusted administrator identity.
         *
         * The authenticated local Bank Admin determines
         * the authorized bank scope.
         */
        BankActor actor =
                bankScopePolicy.resolveActor();

        /*
         * 2. Revalidate current local write authority.
         *
         * Prevent a concurrent administrator withdrawal
         * from invalidating the authorized write boundary.
         */
        writeAuthority.requireCurrentAuthority(actor);

        /*
         * 3. Acquire parent and compatibility locks.
         *
         * Proposed conservative rule:
         * Creation requires ACTIVE parents even when
         * creating an unsupported compatibility mapping.
         *
         * Existing restrictive changes may proceed
         * for inactive parents under the current policy.
         *
         * This flag controls parent validation only;
         * the requested supported value remains unchanged.
         */
        boolean requireActiveParents =
                command.supported()
                        || precondition.createOnly();

        var current = parentLocker.lockAndValidate(

                actor.bankId(),

                accountTypeId,

                serviceId,

                requireActiveParents
        );

        /*
         * 4. Evaluate the conditional mutation.
         *
         * A stale version cannot bypass validation,
         * even when the requested state is unchanged.
         */
        Decision decision = mutationPolicy.decide(

                precondition,

                current,

                command.supported()
        );

        /*
         * 5. Handle an unchanged conditional PUT.
         *
         * No version increment, persistence mutation,
         * eligibility update or success-mutation audit.
         */
        if (decision == Decision.UNCHANGED) {

            return ProductServiceCompatibilityResult.from(

                    current.orElseThrow(),

                    decision
            );
        }

        Instant changedAt = Instant.now();

        /*
         * 6. Create a new mapping when the validated
         * create-only precondition permits creation.
         */
        if (decision == Decision.CREATE) {

            return createCompatibility(

                    actor,

                    accountTypeId,

                    serviceId,

                    command,

                    correlationId,

                    changedAt
            );
        }

        /*
         * 7. Maintain an existing compatibility mapping.
         *
         * Parent and mapping locks remain held until
         * the enclosing transaction completes.
         */
        return updateCompatibility(

                actor,

                current.orElseThrow(),

                command,

                correlationId,

                changedAt
        );
    }

    /**
     * Persists a newly authorized compatibility decision
     * and its required success audit.
     */
    private ProductServiceCompatibilityResult createCompatibility(

            BankActor actor,

            UUID accountTypeId,

            UUID serviceId,

            ProductServiceCompatibilityCommand command,

            UUID correlationId,

            Instant changedAt

    ) {

        ProductService compatibility =
                ProductService.create(

                        UUID.randomUUID(),

                        actor.bankId(),

                        accountTypeId,

                        serviceId,

                        command.supported(),

                        actor.actorRef(),

                        changedAt
                );

        /*
         * Flush before auditing so database constraints
         * and the initial persisted version are available.
         */
        ProductService saved =
                repository.saveAndFlush(compatibility);

        appendAudit(

                actor,

                saved,

                command.reason(),

                correlationId,

                changedAt,

                null,

                List.of()
        );

        return ProductServiceCompatibilityResult.from(

                saved,

                Decision.CREATE
        );
    }

    /**
     * Applies an existing compatibility transition.
     *
     * Withdrawal invalidates affected account eligibility.
     * Restoration never automatically restores eligibility
     * or historical user grants.
     */
    private ProductServiceCompatibilityResult updateCompatibility(

            BankActor actor,

            ProductService compatibility,

            ProductServiceCompatibilityCommand command,

            UUID correlationId,

            Instant changedAt

    ) {

        // Capture the original persisted state before
        // modifying the managed entity.
        CompatibilityState before =
                snapshot(compatibility);

        boolean changed = compatibility.updateSupported(

                command.supported(),

                changedAt
        );

        /*
         * Mutation policy already established a change.
         *
         * An unexpected unchanged result represents
         * an internal consistency failure.
         */
        if (!changed) {

            throw new IllegalStateException(
                    "Expected compatibility change was not applied"
            );
        }

        /*
         * Hibernate owns the optimistic version.
         *
         * Never manually increment the @Version field
         * inside production business logic.
         */
        ProductService saved =
                repository.saveAndFlush(compatibility);

        List<EligibilityChange> affected = List.of();

        /*
         * Withdraw downstream eligibility only for
         * a supported -> unsupported transition.
         *
         * All affected changes must remain inside
         * this same database transaction.
         */
        if (before.supported() && !saved.isSupported()) {

            affected = withdrawalRepository.withdrawEligible(

                            actor.bankId(),

                            saved.getAccountTypeId(),

                            saved.getServiceId(),

                            command.reason(),

                            changedAt
                    )
                    .stream()
                    .map(change -> new EligibilityChange(

                            change.eligibilityId(),

                            change.companyId(),

                            change.previousVersion(),

                            change.currentVersion(),

                            change.previousEpoch(),

                            change.currentEpoch()
                    ))
                    .toList();
        }

        /*
         * Audit both compatibility and its resulting
         * eligibility changes.
         *
         * Audit persistence failures deliberately
         * propagate to the transaction boundary.
         */
        appendAudit(

                actor,

                saved,

                command.reason(),

                correlationId,

                changedAt,

                before,

                affected
        );

        return ProductServiceCompatibilityResult.from(

                saved,

                Decision.UPDATE
        );
    }

    /**
     * Constructs immutable audit evidence from actual
     * persisted compatibility state.
     */
    private void appendAudit(

            BankActor actor,

            ProductService saved,

            String reason,

            UUID correlationId,

            Instant changedAt,

            CompatibilityState before,

            List<EligibilityChange> affected

    ) {

        var event = new ProductServiceChangedAudit(

                actor.bankId(),

                actor.actorRef(),

                saved.getId(),

                saved.getAccountTypeId(),

                saved.getServiceId(),

                correlationId,

                changedAt,

                reason,

                before,

                snapshot(saved),

                affected
        );

        auditPort.appendProductServiceChangeSuccess(event);
    }

    /**
     * Captures the persisted compatibility generation.
     */
    private CompatibilityState snapshot(
            ProductService compatibility
    ) {

        Long version = compatibility.getVersion();

        if (version == null || version < 1) {

            throw new IllegalStateException(
                    "Persisted compatibility version is unavailable"
            );
        }

        return new CompatibilityState(

                compatibility.isSupported(),

                version
        );
    }
}