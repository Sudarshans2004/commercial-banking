package com.commercialbanking.audit.infrastructure.persistence;

import com.commercialbanking.audit.api.AccountTypeCreatedAudit;
import com.commercialbanking.audit.api.AccountTypeMaintainedAudit;
import com.commercialbanking.audit.api.BankAccountDeniedAudit;
import com.commercialbanking.audit.api.BankAccountMaintainedAudit;
import com.commercialbanking.audit.api.CompanyAccountLinkCreatedAudit;
import com.commercialbanking.audit.api.CompanyAccountLinkDeniedAudit;
import com.commercialbanking.audit.api.CompanyAccountLinkEndedAudit;
import com.commercialbanking.audit.api.CompanyUserCreatedAudit;
import com.commercialbanking.audit.api.InvitationAudit;
import com.commercialbanking.audit.api.ProfileAudit;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import com.commercialbanking.audit.api.BankServiceCreatedAudit;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import com.commercialbanking.audit.api.CompanyServiceMaintainedAudit;
import com.commercialbanking.audit.api.BankServiceMaintainedAudit;
import com.commercialbanking.audit.api.ProductServiceChangedAudit;
import com.commercialbanking.audit.api.ProductServiceChangedAudit.EligibilityChange;
import com.commercialbanking.audit.api.CompanyServiceCreatedAudit;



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
    /**
     * Append-only audit statement for bank service creation.
     *
     * All dynamic values use parameter binding.
     * The resulting state contains only permitted metadata.
     */
    /**
     * Append-only audit statement for initial company
     * service provisioning.
     *
     * All dynamic values are bound parameters.
     *
     * The audit record contains both the authorized bank
     * and the company receiving the service.
     */
    private static final String INSERT_COMPANY_SERVICE_CREATED = """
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
            'COMPANY_SERVICE.CREATE',
            'COMPANY_SERVICE',
            ?,
            'SUCCESS',
            ?,
            ?,
            NULL,
            NULL,
            jsonb_build_object(
                'serviceId', CAST(? AS text),
                'status', CAST(? AS text),
                'version', CAST(? AS bigint),
                'epoch', CAST(? AS bigint)
            )
        )
        """;
    /**
     * Append-only company service lifecycle evidence.
     *
     * Both tenant identifiers and both persisted states
     * are captured using bound SQL parameters.
     */
    private static final String INSERT_COMPANY_SERVICE_MAINTAINED = """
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
            'COMPANY_SERVICE',
            ?,
            'SUCCESS',
            ?,
            ?,
            NULL,
            jsonb_build_object(
                'serviceId', CAST(? AS text),
                'status', CAST(? AS text),
                'version', CAST(? AS bigint),
                'epoch', CAST(? AS bigint)
            ),
            jsonb_build_object(
                'serviceId', CAST(? AS text),
                'status', CAST(? AS text),
                'version', CAST(? AS bigint),
                'epoch', CAST(? AS bigint)
            )
        )
        """;
    private static final String INSERT_BANK_SERVICE_CREATED = """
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
            'BANK_SERVICE.CREATE',
            'BANK_SERVICE',
            ?,
            'SUCCESS',
            ?,
            ?,
            NULL,
            NULL,
            jsonb_build_object(
                'serviceCode', CAST(? AS text),
                'displayName', CAST(? AS text),
                'scope', CAST(? AS text),
                'permissions', to_jsonb(
                    string_to_array(CAST(? AS text), ',')
                ),
                'status', CAST('ACTIVE' AS text),
                'version', CAST(? AS bigint),
                'epoch', CAST(? AS bigint)
            )
        )
        """;

    /**
     * Append-only audit statement for successful
     * bank service maintenance or retirement.
     *
     * Explicitly records previous and resulting state.
     * All dynamic values use SQL parameter binding.
     */
    private static final String INSERT_BANK_SERVICE_MAINTAINED = """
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
            'BANK_SERVICE',
            ?,
            'SUCCESS',
            ?,
            ?,
            NULL,
            jsonb_build_object(
                'displayName', CAST(? AS text),
                'status', CAST(? AS text),
                'version', CAST(? AS bigint),
                'epoch', CAST(? AS bigint)
            ),
            jsonb_build_object(
                'displayName', CAST(? AS text),
                'status', CAST(? AS text),
                'version', CAST(? AS bigint),
                'epoch', CAST(? AS bigint)
            )
        )
        """;
    /**
     * Inserts immutable bank-scoped compatibility evidence.
     *
     * Creation has no before-state.
     *
     * Existing compatibility changes contain the previous
     * and resulting supported values and resource versions.
     *
     * All dynamic values are bound as SQL parameters.
     */
    private static final String INSERT_PRODUCT_SERVICE_CHANGED = """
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
            'PRODUCT_SERVICE',
            ?,
            'SUCCESS',
            ?,
            ?,
            NULL,

            CASE
                WHEN CAST(? AS boolean)
                THEN NULL::jsonb
                ELSE jsonb_build_object(
                    'accountTypeId', CAST(? AS text),
                    'serviceId', CAST(? AS text),
                    'supported', CAST(? AS boolean),
                    'version', CAST(? AS bigint)
                )
            END,

            jsonb_build_object(
                'accountTypeId', CAST(? AS text),
                'serviceId', CAST(? AS text),
                'supported', CAST(? AS boolean),
                'version', CAST(? AS bigint),
                'affectedEligibilityCount', CAST(? AS integer)
            )
        )
        """;
    /**
     * Appends an individual company-scoped eligibility
     * withdrawal event.
     *
     * Historical user service permissions remain unchanged.
     *
     * The audit snapshot records the exact eligibility
     * generation that was invalidated.
     */
    private static final String INSERT_ELIGIBILITY_WITHDRAWN = """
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
            'ACCOUNT_ELIGIBILITY.WITHDRAW',
            'ACCOUNT_ELIGIBILITY',
            ?,
            'SUCCESS',
            ?,
            ?,
            NULL,

            jsonb_build_object(
                'status', 'ELIGIBLE',
                'version', CAST(? AS bigint),
                'epoch', CAST(? AS bigint)
            ),

            jsonb_build_object(
                'status', 'INELIGIBLE',
                'version', CAST(? AS bigint),
                'epoch', CAST(? AS bigint),
                'compatibilityId', CAST(? AS text)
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
     * <p>
     * The before-state and company scope are absent because
     * this operation creates a new bank-owned catalog record.
     * <p>
     * Database exceptions are deliberately allowed to
     * propagate to the enclosing business transaction.
     *
     * @param auditId generated audit event identifier
     * @param event   validated account product creation event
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
     * <p>
     * Both JSONB snapshots are constructed from allowlisted
     * fields using parameterized SQL.
     *
     * @param auditId generated audit event identity
     * @param event   validated immutable maintenance event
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
     * Inserts immutable audit evidence for maintenance of
     * an existing source bank account.
     * <p>
     * Supports:
     * - Account metadata correction.
     * - Account suspension.
     * - Account restoration.
     * - Account closure.
     * <p>
     * Only explicitly permitted account attributes are
     * included in the before-state and after-state JSON.
     * <p>
     * Restricted source references, customer ownership
     * references and authentication information are excluded.
     * <p>
     * Database exceptions must propagate to the enclosing
     * business transaction to prevent unaudited mutations.
     * <p>
     * Related requirements:
     * FR-025, FR-028, FR-038 and BR-038.
     *
     * @param auditId generated audit record identifier
     * @param event   validated account maintenance event
     */
    public void insertBankAccountMaintained(
            UUID auditId,
            BankAccountMaintainedAudit event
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
                            'BANK_ACCOUNT',
                            ?,
                            'SUCCESS',
                            ?,
                            ?,
                            NULL,
                            jsonb_build_object(
                                'title', CAST(? AS text),
                                'purpose', CAST(? AS text),
                                'status', CAST(? AS text),
                                'version', CAST(? AS bigint),
                                'epoch', CAST(? AS bigint)
                            ),
                            jsonb_build_object(
                                'title', CAST(? AS text),
                                'purpose', CAST(? AS text),
                                'status', CAST(? AS text),
                                'version', CAST(? AS bigint),
                                'epoch', CAST(? AS bigint)
                            )
                        )
                        """,

                // Audit event identity and authenticated bank scope.
                auditId,
                event.bankId(),
                event.actorRef(),

                // Persist the event timestamp using UTC.
                OffsetDateTime.ofInstant(
                        event.eventAt(),
                        ZoneOffset.UTC
                ),

                // Derive the audit action from the actual
                // validated before/after state transition.
                event.action(),

                // Use the internal account UUID rather than
                // exposing a raw source-system account reference.
                event.accountId().toString(),

                event.reason(),
                event.correlationId(),

                // Previous persisted account state.
                event.before().title(),
                event.before().purpose(),
                event.before().status(),
                event.before().version(),
                event.before().epoch(),

                // Resulting persisted account state.
                event.after().title(),
                event.after().purpose(),
                event.after().status(),
                event.after().version(),
                event.after().epoch()
        );

        /*
         * Every successful account maintenance operation must
         * produce exactly one audit record.
         *
         * If persistence does not insert exactly one row,
         * propagate the failure and prevent transaction commit.
         */
        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Bank account maintenance audit insertion failed"
            );
        }
    }

    /**
     * Appends sanitized source account denial evidence.
     * <p>
     * The bank scope and actor must already have been
     * established through trusted server-side identity
     * resolution.
     * <p>
     * No target reference or before/after snapshots
     * are recorded because access to the target
     * resource was not established.
     * <p>
     * Related requirements:
     * FR-036, FR-038, BR-038 and NFR-009.
     *
     * @param auditId internally generated audit identity
     * @param event   validated denial event
     */
    public void insertBankAccountDenied(

            UUID auditId,

            BankAccountDeniedAudit event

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
                            'BANK_ACCOUNT.MAINTAIN',
                            'BANK_ACCOUNT',
                            NULL,
                            'DENIED',
                            ?,
                            ?,
                            NULL,
                            NULL,
                            NULL
                        )
                        """,

                auditId,

                event.bankId(),

                event.actorRef(),

                OffsetDateTime.ofInstant(
                        event.eventAt(),
                        ZoneOffset.UTC
                ),

                // Persist only a controlled reason code,
                // never a raw exception or request message.
                event.reason().name(),

                event.correlationId()
        );

        // An audit insertion must affect exactly one row.
        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Bank account denial audit insertion failed"
            );
        }
    }

    /**
     * Inserts immutable audit evidence for successful creation
     * of a company's digital account association.
     * <p>
     * Unlike bank-owned product and inventory operations,
     * account linking has both bank and company scope.
     * <p>
     * The target reference identifies the digital link,
     * not the underlying source account.
     * <p>
     * Only explicitly permitted fields are included in
     * the after-state JSONB snapshot.
     * <p>
     * The caller must provide an existing business transaction.
     * <p>
     * Related requirements:
     * FR-005, FR-036, FR-038, FR-041 and BR-038.
     *
     * @param auditId internally generated audit identity
     * @param event   validated immutable creation evidence
     */
    public void insertCompanyAccountLinkCreated(

            UUID auditId,

            CompanyAccountLinkCreatedAudit event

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
                            ?,
                            ?,
                            ?,
                            'SUCCESS',
                            ?,
                            ?,
                            NULL,
                            NULL,
                            jsonb_build_object(
                                'accountId', CAST(? AS text),
                                'status', CAST(? AS text),
                                'version', CAST(? AS bigint)
                            )
                        )
                        """,

                // Internally generated audit identity.
                auditId,

                // Trusted tenant scope.
                event.bankId(),
                event.companyId(),

                // Authenticated administrator reference.
                event.actorRef(),

                // Persist a consistent UTC timestamp.
                OffsetDateTime.ofInstant(
                        event.eventAt(),
                        ZoneOffset.UTC
                ),

                // Controlled action and resource classification.
                event.action(),
                event.targetType(),

                // The new digital association is the audit target.
                event.linkId().toString(),

                // Business justification and request traceability.
                event.reason(),
                event.correlationId(),

                // Allowlisted creation snapshot.
                event.accountId().toString(),
                event.status(),
                event.version()
        );

        /*
         * Exactly one audit record must be inserted.
         *
         * Any unexpected result must prevent the business
         * transaction from committing.
         */
        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Company account link creation audit insertion failed"
            );
        }
    }

    /**
     * Persists successful digital account link withdrawal evidence.
     * <p>
     * Both snapshots identify the same source account and link.
     * Withdrawal changes only the digital association, not the
     * source account's lifecycle or legal ownership.
     * <p>
     * FR-026, FR-036, FR-038 and AT-038.
     */
    public void insertCompanyAccountLinkEnded(
            UUID auditId,
            CompanyAccountLinkEndedAudit event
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
                            ?, ?, ?, ?, ?, ?, ?, ?,
                            'SUCCESS',
                            ?, ?,
                            NULL,
                            jsonb_build_object(
                                'accountId', CAST(? AS text),
                                'status', CAST(? AS text),
                                'version', CAST(? AS bigint),
                                'endedAt', CAST(NULL AS text)
                            ),
                            jsonb_build_object(
                                'accountId', CAST(? AS text),
                                'status', CAST(? AS text),
                                'version', CAST(? AS bigint),
                                'endedAt', CAST(? AS text)
                            )
                        )
                        """,

                // Trusted audit identity and tenant scope.
                auditId,
                event.bankId(),
                event.companyId(),
                event.actorRef(),

                // Persist the withdrawal timestamp in UTC.
                OffsetDateTime.ofInstant(
                        event.eventAt(),
                        ZoneOffset.UTC
                ),

                event.action(),
                event.targetType(),
                event.linkId().toString(),
                event.reason(),
                event.correlationId(),

                // Previous digital association state.
                event.accountId().toString(),
                event.beforeStatus(),
                event.beforeVersion(),

                // Resulting digital association state.
                event.accountId().toString(),
                event.afterStatus(),
                event.afterVersion(),
                event.eventAt().toString()
        );

        // An unexpected audit insertion result must prevent commit.
        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Company account link withdrawal audit insertion failed"
            );
        }
    }

    /**
     * Persists redacted denial evidence.
     * <p>
     * Company and target references remain null because
     * the requested resource may belong to another tenant.
     */
    public void insertCompanyAccountLinkDenied(
            UUID auditId,
            CompanyAccountLinkDeniedAudit event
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
                            ?, ?, NULL, ?, ?, ?, ?, NULL,
                            'DENIED', ?, ?, NULL, NULL, NULL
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
                event.targetType(),
                event.reason().name(),
                event.correlationId()
        );

        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Company account link denial audit insertion failed"
            );
        }
    }

    /**
     * Inserts append-only audit evidence for successful
     * company member creation.
     * <p>
     * Bank and company scope must originate from the
     * authorized server-side creation scope.
     * <p>
     * Personal information and authentication credentials
     * are deliberately excluded from the audit record.
     * <p>
     * Database exceptions must propagate to the enclosing
     * member creation transaction.
     *
     * @param auditId generated audit record identifier
     * @param event   validated member creation audit event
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
     * <p>
     * Tenant, actor and target information must originate
     * from the authorized application service.
     * <p>
     * Actual contact values are intentionally excluded
     * from before_state and after_state.
     * <p>
     * Database failures must propagate to the enclosing
     * profile maintenance transaction.
     *
     * @param auditId server-generated audit identifier
     * @param event   immutable profile maintenance audit evidence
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
     * Inserts one immutable success audit record.
     *
     * Uses the same Spring-managed DataSource as the
     * enclosing service creation transaction.
     *
     * No independent transaction or manual commit.
     */
    public void insertBankServiceCreated(
            UUID auditId,
            BankServiceCreatedAudit event
    ) {

        int insertedRows = jdbcTemplate.update(

                INSERT_BANK_SERVICE_CREATED,

                auditId,
                event.bankId(),
                event.actorRef(),
                event.eventAt().atOffset(ZoneOffset.UTC),
                event.serviceId().toString(),
                event.reason(),
                event.correlationId(),

                // Explicitly permitted resulting state.
                event.serviceCode(),
                event.displayName(),
                event.scope(),

                // Audit event validation guarantees that
                // permission codes cannot contain commas.
                String.join(",", event.permissions()),

                event.version(),
                event.epoch()
        );

        // Any unexpected insertion result must prevent
        // the enclosing business transaction from committing.
        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Unable to append bank service creation audit"
            );
        }
    }
    /**
     * Persists before/after bank service audit evidence.
     *
     * Participates in the enclosing Spring-managed
     * business transaction through the existing DataSource.
     */
    public void insertBankServiceMaintained(
            UUID auditId,
            BankServiceMaintainedAudit event
    ) {

        int insertedRows = jdbcTemplate.update(

                INSERT_BANK_SERVICE_MAINTAINED,

                auditId,
                event.bankId(),
                event.actorRef(),
                event.eventAt().atOffset(ZoneOffset.UTC),
                event.action(),
                event.serviceId().toString(),
                event.reason(),
                event.correlationId(),

                // Previous persisted service state.
                event.before().displayName(),
                event.before().status(),
                event.before().version(),
                event.before().epoch(),

                // Resulting persisted service state.
                event.after().displayName(),
                event.after().status(),
                event.after().version(),
                event.after().epoch()
        );

        // Exactly one success audit must be appended.
        // Never silently ignore an unsuccessful insertion.
        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Bank service maintenance audit insertion failed"
            );
        }
    }
    /**
     * Persists a successful bank-owned compatibility
     * creation, withdrawal or restoration audit.
     *
     * Only allowlisted state attributes are included.
     *
     * The caller must provide an existing business
     * transaction through AuditWriter.
     */
    public void insertProductServiceChanged(

            UUID auditId,

            ProductServiceChangedAudit event

    ) {

        var before = event.before();

        var after = event.after();

        /*
         * Before-state is absent for initial creation.
         *
         * PostgreSQL receives SQL NULL for the missing
         * before-state attributes.
         */
        Boolean previousSupported =
                before == null
                        ? null
                        : before.supported();

        Long previousVersion =
                before == null
                        ? null
                        : before.version();

        int insertedRows = jdbcTemplate.update(

                INSERT_PRODUCT_SERVICE_CHANGED,

                // Audit identity and authorized bank scope.
                auditId,

                event.bankId(),

                event.actorRef(),

                event.eventAt()
                        .atOffset(ZoneOffset.UTC),

                // Controlled action derived from state.
                event.action(),

                event.compatibilityId().toString(),

                event.reason(),

                event.correlationId(),

                // Determine whether before-state exists.
                before == null,

                // Previous persisted compatibility state.
                event.accountTypeId().toString(),

                event.serviceId().toString(),

                previousSupported,

                previousVersion,

                // Resulting persisted compatibility state.
                event.accountTypeId().toString(),

                event.serviceId().toString(),

                after.supported(),

                after.version(),

                // Number of downstream affected records.
                event.affectedEligibility().size()
        );

        /*
         * Exactly one parent compatibility audit must
         * be appended successfully.
         *
         * Never ignore unexpected persistence results.
         */
        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Product-service compatibility audit insertion failed"
            );
        }
    }
    /**
     * Appends evidence for one account eligibility
     * withdrawal caused by a compatibility mutation.
     *
     * The audit retains the affected company's scope
     * rather than recording all child evidence at bank level.
     *
     * The originating compatibility audit and all child
     * records share the same correlation ID.
     */
    public void insertEligibilityWithdrawn(

            UUID auditId,

            ProductServiceChangedAudit event,

            EligibilityChange eligibility

    ) {

        /*
         * Defence in depth:
         *
         * Only a validated compatibility withdrawal
         * may produce downstream eligibility audit rows.
         */
        if (!"PRODUCT_SERVICE.WITHDRAW".equals(
                event.action()
        )) {

            throw new IllegalArgumentException(
                    "Eligibility audit requires compatibility withdrawal"
            );
        }

        int insertedRows = jdbcTemplate.update(

                INSERT_ELIGIBILITY_WITHDRAWN,

                // Audit identity and tenant scope.
                auditId,

                event.bankId(),

                eligibility.companyId(),

                // Authenticated initiating administrator.
                event.actorRef(),

                event.eventAt()
                        .atOffset(ZoneOffset.UTC),

                eligibility.eligibilityId().toString(),

                // Shared operation justification and tracing.
                event.reason(),

                event.correlationId(),

                // Previous eligibility generations.
                eligibility.previousVersion(),

                eligibility.previousEpoch(),

                // Resulting eligibility generations.
                eligibility.currentVersion(),

                eligibility.currentEpoch(),

                // Link to the originating compatibility record.
                event.compatibilityId().toString()
        );

        /*
         * Failure to persist even one child audit must
         * prevent the entire withdrawal from committing.
         */
        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Account eligibility withdrawal audit insertion failed"
            );
        }
    }
    /**
     * Inserts one successful provisioning lifecycle audit.
     *
     * Uses the existing Spring-managed JdbcTemplate and
     * participates in the application transaction.
     */
    public void insertCompanyServiceMaintained(
            UUID auditId,
            CompanyServiceMaintainedAudit event
    ) {

        int insertedRows = jdbcTemplate.update(

                INSERT_COMPANY_SERVICE_MAINTAINED,

                auditId,
                event.bankId(),
                event.companyId(),
                event.actorRef(),
                event.eventAt().atOffset(ZoneOffset.UTC),
                event.action(),
                event.companyServiceId().toString(),
                event.reason(),
                event.correlationId(),

                // Previous persisted state.
                event.serviceId().toString(),
                event.before().status(),
                event.before().version(),
                event.before().epoch(),

                // Resulting persisted state.
                event.serviceId().toString(),
                event.after().status(),
                event.after().version(),
                event.after().epoch()
        );

        /*
         * An unsuccessful mandatory audit insertion
         * must prevent the lifecycle transaction from committing.
         */
        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Company service maintenance audit insertion failed"
            );
        }
    }
    /**
     * Inserts one successful company provisioning audit.
     *
     * Uses the existing Spring-managed JdbcTemplate.
     * No independent transaction or manual commit.
     */
    public void insertCompanyServiceCreated(
            UUID auditId,
            CompanyServiceCreatedAudit event
    ) {

        int insertedRows = jdbcTemplate.update(

                INSERT_COMPANY_SERVICE_CREATED,

                auditId,
                event.bankId(),
                event.companyId(),
                event.actorRef(),
                event.eventAt().atOffset(ZoneOffset.UTC),
                event.companyServiceId().toString(),
                event.reason(),
                event.correlationId(),

                // Explicitly permitted resulting state.
                event.serviceId().toString(),
                event.status(),
                event.version(),
                event.epoch()
        );


        /*
         * An unexpected insertion result is an audit failure.
         * Propagate the failure to the enclosing transaction.
         */
        if (insertedRows != 1) {

            throw new IllegalStateException(
                    "Unable to append company service creation audit"
            );
        }
    }
}

    /**
     * Inserts append-only audit evidence for successful
     * invitation issuance or intentional replacement.
     * <p>
     * Tenant and actor information must originate from
     * trusted authorization and application logic.
     * <p>
     * Credentials, token digests and personal contact values
     * are intentionally excluded from the audit JSON.
     * <p>
     * Any persistence failure must propagate to the enclosing
     * invitation transaction.
     *
     * @param auditId server-generated audit identifier
     * @param event   validated invitation audit evidence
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
