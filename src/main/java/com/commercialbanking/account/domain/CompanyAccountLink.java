package com.commercialbanking.account.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import jakarta.persistence.PrePersist;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Represents a bank-controlled digital association between
 * an existing source bank account and a company.
 *
 * Creating this association does not create a new
 * source bank account or change its legal ownership.
 *
 * Requirements:
 * FR-005 - Existing account linking.
 * FR-026 - Digital link revocation.
 * FR-036 - Tenant isolation.
 * FR-037 - Concurrent updates.
 */
@Entity
@Table(
        name = "company_account_link",
        schema = "public"
)
public class CompanyAccountLink {

    @Id
    @Column(
            name = "id",
            nullable = false,
            updatable = false
    )
    private UUID id;

    // The link belongs to the same bank as both its
    // company and source account.
    @Column(
            name = "bank_id",
            nullable = false,
            updatable = false
    )
    private UUID bankId;

    // Company ownership cannot be reassigned after creation.
    @Column(
            name = "company_id",
            nullable = false,
            updatable = false
    )
    private UUID companyId;

    // References an existing source bank account.
    // Changing the referenced account requires a new link.
    @Column(
            name = "account_id",
            nullable = false,
            updatable = false
    )
    private UUID accountId;

    @Enumerated(EnumType.STRING)
    @Column(
            name = "status",
            nullable = false,
            length = 8
    )
    private CompanyAccountLinkStatus status;

    // Populated only when the digital association ends.
    @Column(name = "ended_at")
    private Instant endedAt;

    // Server-resolved creator identity, not client-supplied data.
    @Column(
            name = "created_by",
            nullable = false,
            length = 160,
            updatable = false
    )
    private String createdBy;

    @Column(
            name = "created_at",
            nullable = false,
            updatable = false
    )
    private Instant createdAt;

    @Column(
            name = "updated_at",
            nullable = false
    )
    private Instant updatedAt;

    // New link records start at version 1.
    // Hibernate manages subsequent optimistic-locking increments.
    @Version
    @Column(
            name = "version",
            nullable = false
    )
    private Long version;

    @Column(
            name = "reason",
            length = 240
    )
    private String reason;

    /**
     * Required by JPA.
     */
    protected CompanyAccountLink() {
    }

    /**
     * Initializes the version when a new link is persisted.
     *
     * The existing PostgreSQL schema requires version >= 1.
     * Keep the version null during domain object creation so
     * Hibernate recognizes the entity as new.
     *
     * Initialize version 1 during the persistence lifecycle,
     * before the INSERT statement is executed.
     *
     * Subsequent version increments remain managed by Hibernate
     * through the existing @Version mapping.
     */
    @PrePersist
    private void initializeVersion() {

        if (this.version == null) {
            this.version = 1L;
        }
    }

    /**
     * Creates a new digital account association.
     *
     * The application service must first verify:
     *
     * 1. Active and authorized Bank Admin.
     * 2. Same-bank company and source account.
     * 3. Verified customer ownership.
     * 4. Eligible company and source account states.
     * 5. Supported account product.
     * 6. Absence of an incompatible live link.
     *
     * This factory does not perform repository lookups,
     * authorization or persistence.
     */
    public static CompanyAccountLink link(
            UUID id,
            UUID bankId,
            UUID companyId,
            UUID accountId,
            String createdBy,
            String reason,
            Instant now
    ) {

        Objects.requireNonNull(
                id,
                "Link ID is required"
        );

        // The all-zero UUID is reserved by the database
        // for special scope handling and cannot identify a link.
        if (id.equals(new UUID(0L, 0L))) {

            throw new IllegalArgumentException(
                    "Invalid link identifier"
            );
        }

        Objects.requireNonNull(
                bankId,
                "Bank ID is required"
        );

        Objects.requireNonNull(
                companyId,
                "Company ID is required"
        );

        Objects.requireNonNull(
                accountId,
                "Account ID is required"
        );

        Objects.requireNonNull(
                now,
                "Creation timestamp is required"
        );

        String validatedActor = validateActor(createdBy);

        String validatedReason = validateReason(reason);

        CompanyAccountLink link = new CompanyAccountLink();

        link.id = id;
        link.bankId = bankId;
        link.companyId = companyId;
        link.accountId = accountId;

        // Every new association starts in LINKED state.
        link.status = CompanyAccountLinkStatus.LINKED;

        link.endedAt = null;
        link.createdBy = validatedActor;
        link.createdAt = now;
        link.updatedAt = now;
// A null version identifies a new, unpersisted entity.
// Hibernate must recognize this link as transient even
// though its UUID has already been assigned.
        link.version = null;        link.reason = validatedReason;

        return link;
    }

    /**
     * Indicates whether the digital association is live.
     *
     * A live link does not automatically grant user access.
     * Source account, company, service, assignment and
     * permission checks still apply.
     */
    public boolean isLinked() {

        return this.status == CompanyAccountLinkStatus.LINKED;
    }

    /**
     * Permanently ends this digital account association.
     *
     * This operation must not close or suspend the
     * underlying source bank account.
     *
     * Historical assignments and grants remain associated
     * with this link ID and must not be transferred.
     *
     * Authorization, ownership verification, expected-version
     * validation and audit persistence belong to the
     * application-service transaction.
     */
    public void end(
            String reason,
            Instant now
    ) {

        // ENDED is terminal.
        if (!isLinked()) {

            throw new IllegalStateException(
                    "Account link is already ended"
            );
        }

        // Complete validation before changing entity state.
        String validatedReason = validateReason(reason);

        Objects.requireNonNull(
                now,
                "End timestamp is required"
        );

        if (now.isBefore(this.createdAt)
                || now.isBefore(this.updatedAt)) {

            throw new IllegalArgumentException(
                    "Invalid account link end timestamp"
            );
        }

        this.status = CompanyAccountLinkStatus.ENDED;
        this.endedAt = now;
        this.updatedAt = now;
        this.reason = validatedReason;

        // Do not change bankId, companyId, accountId
        // or any historical creation attributes.

        // Hibernate increments version during persistence.
    }

    /**
     * Validates the server-resolved creator identity.
     */
    private static String validateActor(String actor) {

        if (actor == null
                || actor.isBlank()
                || actor.length() > 160) {

            throw new IllegalArgumentException(
                    "Invalid account link creator"
            );
        }

        return actor;
    }

    /**
     * Validates the mandatory business justification
     * while preserving the supplied audit reason.
     */
    private static String validateReason(String reason) {

        if (reason == null
                || reason.strip().length() < 5
                || reason.length() > 240) {

            throw new IllegalArgumentException(
                    "Reason must contain between 5 and 240 characters"
            );
        }

        return reason;
    }

    public UUID getId() {
        return id;
    }

    public UUID getBankId() {
        return bankId;
    }

    public UUID getCompanyId() {
        return companyId;
    }

    public UUID getAccountId() {
        return accountId;
    }

    public CompanyAccountLinkStatus getStatus() {
        return status;
    }

    public Instant getEndedAt() {
        return endedAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Long getVersion() {
        return version;
    }

    public String getReason() {
        return reason;
    }
}