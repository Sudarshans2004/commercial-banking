package com.commercialbanking.audit.application;
import com.commercialbanking.audit.api.AccountTypeCreatedAudit;
import com.commercialbanking.audit.api.AccountTypeMaintainedAudit;
import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.BankAccountMaintainedAudit;
import com.commercialbanking.audit.api.CompanyAccountLinkCreatedAudit;
import com.commercialbanking.audit.api.CompanyAccountLinkEndedAudit;
import com.commercialbanking.audit.api.CompanyUserCreatedAudit;
import com.commercialbanking.audit.api.InvitationAudit;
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
}