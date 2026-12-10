package com.commercialbanking.audit.api;

/**
 * Public application contract for appending audit evidence.
 *
 * Feature modules depend on this interface instead of
 * importing audit persistence implementations.
 *
 * Successful business mutations and their audit events
 * must participate in the same transaction.
 *
 * Related requirements: FR-038 and BR-038.
 */
public interface AuditPort {

    /**
     * Appends evidence of successful account product creation.
     *
     * Requires an existing business transaction.
     *
     * @param event validated account product creation event
     */
    void appendSuccess(AccountTypeCreatedAudit event);
    /**
     * Appends successful product maintenance evidence
     * within the enclosing business transaction.
     *
     * @param event immutable before/after audit event
     */
    void appendProductMaintenanceSuccess(
            AccountTypeMaintainedAudit event
    );
    /**
     * Appends successful company member creation evidence.
     *
     * Must participate in the existing member creation
     * transaction so that the member and audit record
     * commit or roll back together.
     *
     * @param event validated immutable member creation event
     */
    void appendCompanyUserCreationSuccess(
            CompanyUserCreatedAudit event
    );
    /**
     * Appends successful company user profile maintenance evidence.
     *
     * Must participate in the existing profile update transaction
     * so that the profile modification and its audit record
     * commit or roll back together.
     *
     * @param event immutable profile maintenance audit evidence
     */
    void appendProfileSuccess(ProfileAudit event);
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
    void appendInvitationSuccess(InvitationAudit event);

}