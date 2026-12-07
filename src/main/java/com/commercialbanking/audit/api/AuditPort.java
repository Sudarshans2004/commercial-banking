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
}