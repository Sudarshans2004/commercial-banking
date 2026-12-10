package com.commercialbanking.audit.api;

/**
 * Public application contract for independently
 * recording denied business operations.
 *
 * Kept separate from the existing success AuditPort
 * because success and denial events have different
 * transaction requirements.
 *
 * Related requirements: FR-038 and FR-039.
 */
public interface DenialAuditPort {

    /**
     * Records a denied source bank account
     * maintenance attempt independently of the
     * rejected business transaction.
     *
     * @param event sanitized and scoped denial event
     */
    void appendDenial(BankAccountDeniedAudit event);
}