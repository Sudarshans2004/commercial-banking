package com.commercialbanking.audit.application;

import com.commercialbanking.audit.api.AccountTypeCreatedAudit;
import com.commercialbanking.audit.api.AccountTypeMaintainedAudit;
import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.BankAccountMaintainedAudit;
import com.commercialbanking.audit.api.BankServiceCreatedAudit;
import com.commercialbanking.audit.api.BankServiceMaintainedAudit;
import com.commercialbanking.audit.api.CompanyAccountLinkCreatedAudit;
import com.commercialbanking.audit.api.CompanyAccountLinkEndedAudit;
import com.commercialbanking.audit.api.CompanyServiceCreatedAudit;
import com.commercialbanking.audit.api.CompanyServiceMaintainedAudit;
import com.commercialbanking.audit.api.CompanyUserCreatedAudit;
import com.commercialbanking.audit.api.InvitationAudit;
import com.commercialbanking.audit.api.ProductServiceChangedAudit;
import com.commercialbanking.audit.api.ProfileAudit;
import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;
/**
 * Shared application service for appending successful
 * business mutation audit events.
 *
 * Requires an existing business transaction so that
 * the mutation and audit record commit or roll back together.
 *
 * Related requirements: FR-038, BR-038 and AT-038.
 */
@Service
public class AuditWriter implements AuditPort {

    private static final Logger log =
            LoggerFactory.getLogger(AuditWriter.class);

    private final AuditLogRepository auditLogRepository;

    public AuditWriter(
            AuditLogRepository auditLogRepository
    ) {
        this.auditLogRepository = auditLogRepository;
    }

    /**
     * Appends successful account product creation evidence.
     *
     * Must participate in an already active transaction.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendSuccess(
            AccountTypeCreatedAudit event
    ) {

        Objects.requireNonNull(
                event,
                "Audit event is required"
        );

        UUID auditId = UUID.randomUUID();

        auditLogRepository.insertProductCreated(
                auditId,
                event
        );

        // Insertion is not proof of transaction commit.
        log.debug(
                "Product creation audit inserted into "
                        + "current transaction"
        );
    }

    /**
     * Records successful account product maintenance
     * within the existing business transaction.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendProductMaintenanceSuccess(
            AccountTypeMaintainedAudit event
    ) {

        Objects.requireNonNull(
                event,
                "Maintenance audit event is required"
        );

        auditLogRepository.insertProductMaintained(
                UUID.randomUUID(),
                event
        );

        log.debug(
                "Product maintenance audit inserted "
                        + "into current transaction"
        );
    }

    /**
     * Appends successful company member creation evidence
     * within the caller's existing business transaction.
     *
     * Audit persistence failure must prevent the associated
     * company member creation from committing.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendCompanyUserCreationSuccess(
            CompanyUserCreatedAudit event
    ) {

        Objects.requireNonNull(
                event,
                "Company user audit event is required"
        );

        // Generate an independent audit record identifier.
        // Never accept the audit ID from an external client.
        UUID auditId = UUID.randomUUID();

        // Participate in the enclosing member creation
        // transaction. Do not suppress database exceptions.
        auditLogRepository.insertCompanyUserCreated(
                auditId,
                event
        );

        log.debug(
                "Company user creation audit inserted "
                        + "into current transaction"
        );
    }

    /**
     * Appends successful company user profile maintenance evidence.
     *
     * Audit persistence failure must prevent the associated
     * profile modification from committing.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendProfileSuccess(
            ProfileAudit event
    ) {

        Objects.requireNonNull(
                event,
                "Profile maintenance audit event is required"
        );

        // Generate the audit identifier on the server.
        UUID auditId = UUID.randomUUID();

        // Insert evidence in the caller's existing transaction.
        auditLogRepository.insertProfile(
                auditId,
                event
        );

        // Successful insertion does not guarantee commit.
        log.debug(
                "Company user profile maintenance audit inserted "
                        + "into current transaction"
        );
    }
    /**
     * Appends successful invitation issuance or replacement
     * evidence within the existing business transaction.
     *
     * Audit persistence failure must prevent the invitation
     * mutation and command receipt from committing.
     *
     * @param event validated invitation audit evidence
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendInvitationSuccess(InvitationAudit event) {

        // Reject missing audit evidence before persistence.
        Objects.requireNonNull(
                event,
                "Invitation audit event is required"
        );

        // Audit record identifiers are generated by the server.
        UUID auditId = UUID.randomUUID();

        // Participate in the enclosing invitation transaction.
        // Never suppress database exceptions.
        auditLogRepository.insertInvitation(
                auditId,
                event
        );

        // Successful insertion does not guarantee that
        // the enclosing transaction has committed.
        log.debug(
                "Invitation audit inserted "
                        + "into current transaction"
        );
    }

    /**
     * Records successful source bank account maintenance.
     *
     * Persistence failures must propagate so the
     * associated account mutation is rolled back.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendBankAccountMaintenanceSuccess(
            BankAccountMaintainedAudit event
    ) {

        Objects.requireNonNull(
                event,
                "Bank account maintenance audit event is required"
        );

        UUID auditId = UUID.randomUUID();

        auditLogRepository.insertBankAccountMaintained(
                auditId,
                event
        );

        // Never log sensitive audit evidence.
        log.debug(
                "Bank account maintenance audit inserted "
                        + "into current transaction"
        );
    }

    /**
     * Records successful company account link creation.
     *
     * The link insertion, audit record and successful
     * command receipt must participate in the same
     * enclosing business transaction.
     *
     * MANDATORY prevents the audit operation from
     * creating an independent transaction.
     *
     * Related requirements:
     * FR-005, FR-038, FR-041 and AT-038.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendCompanyAccountLinkCreationSuccess(
            CompanyAccountLinkCreatedAudit event
    ) {

        Objects.requireNonNull(
                event,
                "Company account link creation audit event is required"
        );

        // Audit identity is generated internally.
        UUID auditId = UUID.randomUUID();

        /*
         * Do not catch or suppress database exceptions.
         *
         * If audit insertion fails, the new link must
         * not commit and no successful command receipt
         * should be retained.
         */
        auditLogRepository.insertCompanyAccountLinkCreated(
                auditId,
                event
        );

        // Log operational progress without sensitive information.
        log.debug(
                "Company account link creation audit inserted "
                        + "into current transaction"
        );
    }

    /**
     * Records successful digital account link withdrawal.
     *
     * MANDATORY ensures the audit participates in the existing
     * withdrawal transaction rather than committing independently.
     *
     * Audit persistence failure must roll back the link mutation.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendCompanyAccountLinkEndSuccess(
            CompanyAccountLinkEndedAudit event
    ) {

        Objects.requireNonNull(
                event,
                "Company account link withdrawal audit event is required"
        );

        auditLogRepository.insertCompanyAccountLinkEnded(
                UUID.randomUUID(),
                event
        );

        // Do not log sensitive audit evidence or business reasons.
        log.debug(
                "Company account link withdrawal audit inserted "
                        + "into current transaction"
        );
    }

    /**
     * Records successful creation of a bank-owned service.
     *
     * Requires the caller's existing business transaction.
     *
     * Database exceptions must propagate so that the
     * service, permission mappings and command receipt
     * cannot commit without their required success audit.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendBankServiceCreationSuccess(
            BankServiceCreatedAudit event
    ) {

        Objects.requireNonNull(
                event,
                "Bank service creation audit event is required"
        );

        // Generate the audit identifier on the server.
        auditLogRepository.insertBankServiceCreated(
                UUID.randomUUID(),
                event
        );

        // Insertion is not proof of transaction commit.
        // Do not log audit reasons or sensitive request data.
        log.debug(
                "Bank service creation audit inserted "
                        + "into current transaction"
        );
    }

    /**
     * Appends successful service maintenance evidence.
     *
     * Requires an existing business transaction.
     *
     * An audit persistence failure must propagate and
     * roll back the associated service mutation.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendBankServiceMaintenanceSuccess(
            BankServiceMaintainedAudit event
    ) {

        Objects.requireNonNull(
                event,
                "Bank service maintenance audit is required"
        );

        // Generate the audit identifier on the server.
        auditLogRepository.insertBankServiceMaintained(
                UUID.randomUUID(),
                event
        );

        // Do not log audit reasons or sensitive request data.
        // Successful insertion does not yet mean commit.
        log.debug(
                "Bank service maintenance audit inserted "
                        + "into current transaction"
        );
    }

    /**
     * Appends successful compatibility mutation evidence
     * and individually scoped eligibility withdrawal audits.
     *
     * Requirements:
     * FR-028 - Restoration review.
     * FR-038 - Transactional audit integrity.
     *
     * The compatibility change, downstream eligibility
     * withdrawals and all audit records must commit together.
     *
     * An audit failure must propagate to the enclosing
     * business transaction.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendProductServiceChangeSuccess(
            ProductServiceChangedAudit event
    ) {

        Objects.requireNonNull(
                event,
                "Product-service compatibility audit is required"
        );

        /*
         * 1. Append the bank-scoped compatibility audit.
         *
         * Each audit record receives its own internally
         * generated immutable identity.
         */
        auditLogRepository.insertProductServiceChanged(

                UUID.randomUUID(),

                event
        );

        /*
         * 2. Append individually scoped eligibility audits.
         *
         * All affected companies retain their own tenant
         * scope while sharing the original actor, reason,
         * timestamp and correlation ID.
         */
        for (var eligibility : event.affectedEligibility()) {

            auditLogRepository.insertEligibilityWithdrawn(

                    UUID.randomUUID(),

                    event,

                    eligibility
            );
        }

        /*
         * Successful insertion is not yet a successful commit.
         *
         * Do not log business reasons, sensitive identifiers
         * or full before/after audit snapshots.
         */
        log.debug(
                "Product-service compatibility audit evidence "
                        + "inserted into current transaction"
        );
    }

    /**
     * Records successful company service provisioning.
     *
     * Requires the caller's existing business transaction.
     *
     * Audit failures must propagate so the provisioning
     * association and command receipt cannot commit
     * without their required success audit.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendCompanyServiceCreationSuccess(
            CompanyServiceCreatedAudit event
    ) {

        Objects.requireNonNull(
                event,
                "Company service creation audit event is required"
        );

        // Generate the immutable audit identifier server-side.
        auditLogRepository.insertCompanyServiceCreated(
                UUID.randomUUID(),
                event
        );

        /*
         * Successful insertion does not yet mean the enclosing
         * transaction has committed.
         *
         * Do not log sensitive request data or audit reasons.
         */
        log.debug(
                "Company service creation audit inserted "
                        + "into current transaction"
        );
    }

    /**
     * Records a successful company service suspension
     * or restoration within the existing transaction.
     *
     * Never commit the success audit independently
     * of the associated lifecycle change.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendCompanyServiceMaintenanceSuccess(
            CompanyServiceMaintainedAudit event
    ) {

        Objects.requireNonNull(
                event,
                "Company service maintenance audit is required"
        );

        auditLogRepository.insertCompanyServiceMaintained(
                UUID.randomUUID(),
                event
        );

        // Insertion is not proof of transaction commit.
        log.debug(
                "Company service maintenance audit inserted "
                        + "into current transaction"
        );
    }
}