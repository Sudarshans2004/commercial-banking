package com.commercialbanking.audit.infrastructure.persistence;

import com.commercialbanking.audit.api.AccountTypeCreatedAudit;
import com.commercialbanking.audit.api.AccountTypeMaintainedAudit;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import com.commercialbanking.audit.api.CompanyUserCreatedAudit;
import com.commercialbanking.audit.api.ProfileAudit;
import com.commercialbanking.audit.api.InvitationAudit;

/**
 * Append-only persistence repository for audit evidence.
 *
 * Uses parameterized PostgreSQL statements and explicitly
 * selected JSONB attributes.
 *
 * Does not expose update or delete operations.
 *
 * Related requirements: FR-038, BR-038 and NFR-009.
 */
@Repository
public class AuditLogRepository {

    private static final String INSERT_PRODUCT_CREATED = """
            INSERT INTO public.audit_log (
                id,
                bank_id,
                company_id,
                actor_ref,
                event_at,
                action,
                target_type,
                target_ref,
                outcome,
                reason,
                correlation_id,
                hold_ref,
                before_state,
                after_state
            )
            VALUES (
                ?,
                ?,
                NULL,
                ?,
                ?,
                'ACCOUNT_TYPE.CREATE',
                'ACCOUNT_TYPE',
                ?,
                'SUCCESS',
                ?,
                ?,
                NULL,
                NULL,
                jsonb_build_object(
                    'productCode', CAST(? AS text),
                    'family', CAST(? AS text),
                    'displayName', CAST(? AS text),
                    'interestBearing', CAST(? AS boolean),
                    'status', CAST('ACTIVE' AS text),
                    'version', CAST(? AS bigint)
                )
            )
            """;

    private final JdbcTemplate jdbcTemplate;

    /**
     * Creates the audit persistence repository using
     * the application's configured DataSource.
     *
     * @param jdbcTemplate Spring-managed JDBC operations
     */
    public AuditLogRepository(JdbcTemplate jdbcTemplate) {

        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Inserts an immutable success audit record for
     * account product creation.
     *
     * The before-state and company scope are absent because
     * this operation creates a new bank-owned catalog record.
     *
     * Database exceptions are deliberately allowed to
     * propagate to the enclosing business transaction.
     *
     * @param auditId generated audit event identifier
     * @param event validated account product creation event
     */
    public void insertProductCreated(
            UUID auditId,
            AccountTypeCreatedAudit event
    ) {

        int insertedRows = jdbcTemplate.update(
                INSERT_PRODUCT_CREATED,

                auditId,
                event.bankId(),
                event.actorRef(),
                event.eventAt().atOffset(ZoneOffset.UTC),
                event.productId().toString(),
                event.reason(),
                event.correlationId(),
                event.productCode(),
                event.family(),
                event.displayName(),
                event.interestBearing(),
                event.version()
        );

        // An audit operation must insert exactly one record.
        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Unable to append product creation audit"
            );
        }
    }
    /**
     * Inserts append-only audit evidence for product
     * metadata maintenance or retirement.
     *
     * Both JSONB snapshots are constructed from allowlisted
     * fields using parameterized SQL.
     *
     * @param auditId generated audit event identity
     * @param event validated immutable maintenance event
     */
    public void insertProductMaintained(
            UUID auditId,
            AccountTypeMaintainedAudit event
    ) {

        int insertedRows = jdbcTemplate.update(
                """
                INSERT INTO public.audit_log (
                    id,
                    bank_id,
                    company_id,
                    actor_ref,
                    event_at,
                    action,
                    target_type,
                    target_ref,
                    outcome,
                    reason,
                    correlation_id,
                    hold_ref,
                    before_state,
                    after_state
                )
                VALUES (
                    ?,
                    ?,
                    NULL,
                    ?,
                    ?,
                    ?,
                    'ACCOUNT_TYPE',
                    ?,
                    'SUCCESS',
                    ?,
                    ?,
                    NULL,
                    jsonb_build_object(
                        'displayName', CAST(? AS text),
                        'status', CAST(? AS text),
                        'version', CAST(? AS bigint)
                    ),
                    jsonb_build_object(
                        'displayName', CAST(? AS text),
                        'status', CAST(? AS text),
                        'version', CAST(? AS bigint)
                    )
                )
                """,
                auditId,
                event.bankId(),
                event.actorRef(),

                OffsetDateTime.ofInstant(
                        event.eventAt(),
                        ZoneOffset.UTC
                ),

                event.action(),
                event.productId().toString(),
                event.reason(),
                event.correlationId(),

                // Previous persisted product state.
                event.before().displayName(),
                event.before().status(),
                event.before().version(),

                // Resulting persisted product state.
                event.after().displayName(),
                event.after().status(),
                event.after().version()
        );

        // Failure to append exactly one audit record must
        // prevent the associated mutation from committing.
        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Product maintenance audit insertion failed"
            );
        }
    }
    /**
     * Inserts append-only audit evidence for successful
     * company member creation.
     *
     * Bank and company scope must originate from the
     * authorized server-side creation scope.
     *
     * Personal information and authentication credentials
     * are deliberately excluded from the audit record.
     *
     * Database exceptions must propagate to the enclosing
     * member creation transaction.
     *
     * @param auditId generated audit record identifier
     * @param event validated member creation audit event
     */
    public void insertCompanyUserCreated(
            UUID auditId,
            CompanyUserCreatedAudit event) {

        int insertedRows = jdbcTemplate.update(
                """
                INSERT INTO public.audit_log (
                    id,
                    bank_id,
                    company_id,
                    actor_ref,
                    event_at,
                    action,
                    target_type,
                    target_ref,
                    outcome,
                    reason,
                    correlation_id,
                    hold_ref,
                    before_state,
                    after_state
                )
                VALUES (
                    ?,
                    ?,
                    ?,
                    ?,
                    ?,
                    'MEMBER_CREATED',
                    'COMPANY_USER',
                    ?,
                    'SUCCESS',
                    'Member created',
                    ?,
                    NULL,
                    NULL,
                    NULL
                )
                """,

                auditId,
                event.bankId(),
                event.companyId(),
                event.actorRef(),

                // Store the trusted event timestamp in UTC.
                event.eventAt().atOffset(ZoneOffset.UTC),

                // The shared audit target_ref column stores
                // resource identifiers as text.
                event.memberId().toString(),

                event.correlationId()
        );

        // Exactly one immutable audit record must be inserted.
        // Any unexpected result must fail the business transaction.
        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Company user creation audit insertion failed"
            );
        }
    }
    /**
     * Inserts append-only audit evidence for a successful
     * company user profile modification.
     *
     * Tenant, actor and target information must originate
     * from the authorized application service.
     *
     * Actual contact values are intentionally excluded
     * from before_state and after_state.
     *
     * Database failures must propagate to the enclosing
     * profile maintenance transaction.
     *
     * @param auditId server-generated audit identifier
     * @param event immutable profile maintenance audit evidence
     */
    public void insertProfile(
            UUID auditId,
            ProfileAudit event
    ) {

        int insertedRows = jdbcTemplate.update(
                """
                INSERT INTO public.audit_log (
                    id,
                    bank_id,
                    company_id,
                    actor_ref,
                    event_at,
                    action,
                    target_type,
                    target_ref,
                    outcome,
                    reason,
                    correlation_id,
                    hold_ref,
                    before_state,
                    after_state
                )
                VALUES (
                    ?,
                    ?,
                    ?,
                    ?,
                    ?,
                    'COMPANY_USER_PROFILE_UPDATED',
                    'COMPANY_USER',
                    ?,
                    'SUCCESS',
                    'Company member contact profile updated',
                    ?,
                    NULL,
                    jsonb_build_object(
                        'version', CAST(? AS bigint)
                    ),
                    jsonb_build_object(
                        'version', CAST(? AS bigint),
                        'firstNameChanged', CAST(? AS boolean),
                        'lastNameChanged', CAST(? AS boolean),
                        'phoneChanged', CAST(? AS boolean)
                    )
                )
                """,

                // Audit identity and authorized tenant scope.
                auditId,
                event.bank(),
                event.company(),

                // Administrator responsible for the modification.
                event.actor(),

                // Store the trusted event timestamp in UTC.
                event.at().atOffset(ZoneOffset.UTC),

                // The existing target_ref column stores IDs as text.
                event.member().toString(),

                // Request traceability.
                event.correlation(),

                // Entity version before profile modification.
                event.previous(),

                // Persisted version after Hibernate flush.
                event.current(),

                // Record changed fields without exposing contact values.
                event.first(),
                event.last(),
                event.phone()
        );

        // Exactly one audit record must be inserted.
        // Any unexpected result must fail the business transaction.
        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Company user profile maintenance audit insertion failed"
            );
        }
    }
    /**
     * Inserts append-only audit evidence for successful
     * invitation issuance or intentional replacement.
     *
     * Tenant and actor information must originate from
     * trusted authorization and application logic.
     *
     * Credentials, token digests and personal contact values
     * are intentionally excluded from the audit JSON.
     *
     * Any persistence failure must propagate to the enclosing
     * invitation transaction.
     *
     * @param auditId server-generated audit identifier
     * @param event validated invitation audit evidence
     */
    public void insertInvitation(
            UUID auditId,
            InvitationAudit event) {

        // Distinguish initial issuance from intentional replacement.
        String action = event.replacement()
                ? "INVITATION_REPLACED"
                : "INVITATION_ISSUED";

        // Use a server-controlled reason because this operation
        // currently does not accept a client-supplied reason.
        String reason = event.replacement()
                ? "Company member invitation replaced"
                : "Company member invitation issued";

        int insertedRows = jdbcTemplate.update(
                """
                INSERT INTO public.audit_log (
                    id,
                    bank_id,
                    company_id,
                    actor_ref,
                    event_at,
                    action,
                    target_type,
                    target_ref,
                    outcome,
                    reason,
                    correlation_id,
                    hold_ref,
                    before_state,
                    after_state
                )
                VALUES (
                    ?,
                    ?,
                    ?,
                    ?,
                    ?,
                    ?,
                    'INVITATION',
                    ?,
                    'SUCCESS',
                    ?,
                    ?,
                    NULL,
                    CASE
                        WHEN CAST(? AS uuid) IS NULL THEN NULL
                        ELSE jsonb_build_object(
                            'previousIssue', CAST(? AS uuid),
                            'status', 'ISSUED'
                        )
                    END,
                    jsonb_build_object(
                        'member', CAST(? AS uuid),
                        'status', 'ISSUED',
                        'delivery', 'PENDING'
                    )
                )
                """,

                // Audit identity and tenant scope.
                auditId,
                event.bankId(),
                event.companyId(),

                // Authenticated administrator.
                event.actorRef(),

                // Follow the existing UTC audit convention.
                event.eventAt().atOffset(ZoneOffset.UTC),

                action,

                // The audit target is the newly issued invitation.
                event.invitationId().toString(),

                reason,

                // Trace the event back to the originating request.
                event.correlationId(),

                // Previous invitation evidence, if replacing.
                event.previousInvitationId(),
                event.previousInvitationId(),

                // Intended company member.
                event.memberId()
        );

        // Exactly one immutable audit record must be inserted.
        // Unexpected results must fail the business transaction.
        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Invitation audit insertion failed"
            );
        }
    }


}