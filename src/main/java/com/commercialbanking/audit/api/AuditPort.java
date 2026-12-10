package com.commercialbanking.audit.api;

/**
 * Public contract for appending immutable audit evidence.
 *
 * Successful business mutations and their audit records
 * must participate in the same transaction, ensuring
 * that both commit or roll back together.
 */
public interface AuditPort {

    // Account product creation.
    void appendSuccess(AccountTypeCreatedAudit event);

    // Account product maintenance.
    void appendProductMaintenanceSuccess(
            AccountTypeMaintainedAudit event
    );

    /**
     * Appends successful company member creation evidence.
     *
     * The member creation and audit record must commit
     * or roll back together.
     */
    void appendCompanyUserCreationSuccess(
            CompanyUserCreatedAudit event
    );

    /**
     * Appends successful company user profile maintenance evidence.
     *
     * Must participate in the existing profile update transaction.
     */
    void appendProfileSuccess(
            ProfileAudit event
    );

    /**
     * Appends successful invitation issuance or
     * replacement audit evidence.
     *
     * Must participate in the existing invitation transaction
     * so that invitation mutations, command receipts and
     * audit evidence commit or roll back together.
     *
     * @param event validated immutable invitation audit event
     */
    void appendInvitationSuccess(
            InvitationAudit event
    );

    /**
     * Appends successful source bank account maintenance evidence.
     *
     * Account modifications and their audit records must
     * participate in the same business transaction.
     */
    void appendBankAccountMaintenanceSuccess(
            BankAccountMaintainedAudit event
    );

    /**
     * Records successful digital account link creation
     * within the enclosing business transaction.
     *
     * An audit failure must prevent the link
     * and command receipt from committing.
     */
    void appendCompanyAccountLinkCreationSuccess(
            CompanyAccountLinkCreatedAudit event
    );

    /**
     * Appends successful digital account link withdrawal evidence.
     *
     * The link status change and audit record must commit
     * within the same business transaction.
     *
     * FR-026, FR-038 and BR-038.
     */
    void appendCompanyAccountLinkEndSuccess(
            CompanyAccountLinkEndedAudit event
    );
}