package com.commercialbanking.account.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Represents an existing account in the simulated
 * core banking inventory.
 *
 * This entity does not represent an account-opening
 * operation or a company's digital account link.
 *
 * Requirements:
 * FR-005 - Existing account linking.
 * FR-006 - Account classification.
 * FR-025 - Account lifecycle and history.
 * FR-028 - Restoration review.
 * FR-037 - Concurrent updates.
 */
@Entity
@Table(name = "bank_account", schema = "public")
public class BankAccount {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    // An existing source account belongs to one bank.
    @Column(
            name = "bank_id",
            nullable = false,
            updatable = false
    )
    private UUID bankId;

    // Restricted source-system identifier.
    // Must never appear in API responses or application logs.
    @Column(
            name = "source_account_ref",
            nullable = false,
            length = 90,
            updatable = false
    )
    private String sourceAccountRef;

    // Legal customer ownership is supplied by source inventory.
    // Digital account linking must never change this ownership.
    @Column(
            name = "owner_customer_ref",
            nullable = false,
            length = 80,
            updatable = false
    )
    private String ownerCustomerRef;

    // The product classification comes from the source inventory.
    // The database enforces the same-bank product relationship.
    @Column(
            name = "account_type_id",
            nullable = false,
            updatable = false
    )
    private UUID accountTypeId;

    @Column(
            name = "title",
            nullable = false,
            length = 100
    )
    private String title;

    // Only the final four digits are stored for display.
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(
            name = "last_four",
            nullable = false,
            length = 4,
            updatable = false
    )
    private String lastFour;

    // Business purpose is independent of the account product.
    @Enumerated(EnumType.STRING)
    @Column(
            name = "purpose",
            nullable = false,
            length = 12
    )
    private BankAccountPurpose purpose;

    // Release 1.0 supports USD accounts.
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(
            name = "currency",
            nullable = false,
            length = 3,
            updatable = false
    )
    private String currency;

    // Source lifecycle is independent of digital link status.
    @Enumerated(EnumType.STRING)
    @Column(
            name = "status",
            nullable = false,
            length = 12
    )
    private BankAccountStatus status;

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

    // Hibernate manages the optimistic locking version.
    // Never increment this field manually.
    @Version
    @Column(
            name = "version",
            nullable = false
    )
    private Long version;

    // Security generation used to invalidate stale access reviews.
    @Column(
            name = "epoch",
            nullable = false
    )
    private long epoch;

    @Column(
            name = "reason",
            length = 240
    )
    private String reason;

    /**
     * Required by JPA.
     *
     * No public account-creation factory is provided because
     * account opening is outside this application's scope.
     */
    protected BankAccount() {
    }

    /**
     * Checks the account's legal customer ownership.
     *
     * This is only one part of the linking policy.
     * The application service must additionally validate
     * bank scope, company state and account eligibility.
     */
    public boolean isOwnedBy(String customerRef) {

        return customerRef != null
                && customerRef.equals(this.ownerCustomerRef);
    }

    /**
     * Indicates whether the source account is active.
     *
     * An active account alone does not establish user access.
     */
    public boolean isActive() {

        return this.status == BankAccountStatus.ACTIVE;
    }

    /**
     * Suspends the existing source account.
     *
     * Suspension advances the security epoch so that
     * previous assignment and grant reviews become stale.
     */
    /**
     * Updates the descriptive metadata of an existing source account.
     *
     * Account title and business purpose are independent of
     * the source account's product classification.
     *
     * Business rule: BR-006.
     *
     * Descriptive changes must not modify legal ownership,
     * product identity, lifecycle status or security epoch.
     *
     * The application service remains responsible for bank
     * authorization, expected-version validation and auditing.
     *
     * @return true when metadata changes; false when unchanged
     */
    public boolean updateMetadata(
            String title,
            BankAccountPurpose purpose,
            String reason,
            Instant now
    ) {

        // Validate every input before modifying the entity.
        String validatedTitle = validateTitle(title);

        if (purpose == null) {

            throw new IllegalArgumentException(
                    "Account purpose is required"
            );
        }

        String validatedReason = validateReason(reason);

        validateChangeTime(now);

        // An identical metadata request must not create an
        // unnecessary resource update.
        if (Objects.equals(this.title, validatedTitle)
                && this.purpose == purpose) {

            return false;
        }

        this.title = validatedTitle;
        this.purpose = purpose;
        this.reason = validatedReason;
        this.updatedAt = now;

        // Do not modify the epoch.
        // Descriptive metadata changes do not withdraw access.

        // Hibernate manages the optimistic locking version
        // when the modified entity is persisted.

        return true;
    }
    public void suspend(
            String reason,
            Instant now
    ) {

        changeStatus(
                BankAccountStatus.SUSPENDED,
                reason,
                now
        );
    }

    /**
     * Restores a suspended source account.
     *
     * Restoration does not reset the security epoch.
     * Previous user access requires explicit review.
     */
    public void restore(
            String reason,
            Instant now
    ) {

        changeStatus(
                BankAccountStatus.ACTIVE,
                reason,
                now
        );
    }

    /**
     * Permanently closes the source account.
     *
     * CLOSED is a terminal state. Existing digital links,
     * assignments and audit history must not be deleted.
     */
    public void close(
            String reason,
            Instant now
    ) {

        changeStatus(
                BankAccountStatus.CLOSED,
                reason,
                now
        );
    }

    /**
     * Centralizes source lifecycle validation.
     *
     * The application service must perform authorization,
     * expected-version validation and transactional auditing.
     */
    private void changeStatus(
            BankAccountStatus targetStatus,
            String reason,
            Instant now
    ) {

        Objects.requireNonNull(
                targetStatus,
                "Target account status is required"
        );

        // Reuse the previously tested transition matrix.
        if (!this.status.canTransitionTo(targetStatus)) {

            throw new IllegalStateException(
                    "Invalid source account lifecycle transition"
            );
        }

        // Validate all inputs before changing entity state.
        String validatedReason = validateReason(reason);

        validateChangeTime(now);

        long nextEpoch = this.epoch;

        // Only withdrawal events advance the review boundary.
        // Restoration retains the advanced epoch.
        if (targetStatus == BankAccountStatus.SUSPENDED
                || targetStatus == BankAccountStatus.CLOSED) {

            nextEpoch = Math.incrementExact(this.epoch);
        }

        this.status = targetStatus;
        this.reason = validatedReason;
        this.updatedAt = now;
        this.epoch = nextEpoch;
    }

    /**
     * Validates the descriptive title of a source account.
     *
     * The existing PostgreSQL schema requires a nonblank
     * title with a maximum length of 100 characters.
     */
    private static String validateTitle(String title) {

        if (title == null
                || title.isBlank()
                || title.length() > 100) {

            throw new IllegalArgumentException(
                    "Account title must contain between "
                            + "1 and 100 characters"
            );
        }

        // Remove unnecessary surrounding whitespace.
        return title.strip();
    }
    /**
     * Matches the existing database reason constraint.
     *
     * Preserve the validated justification for audit purposes.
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

    /**
     * Prevents lifecycle changes from moving the account's
     * recorded modification time backwards.
     */
    private void validateChangeTime(Instant now) {

        Objects.requireNonNull(
                now,
                "Modification timestamp is required"
        );

        if (now.isBefore(this.createdAt)
                || now.isBefore(this.updatedAt)) {

            throw new IllegalArgumentException(
                    "Invalid account modification timestamp"
            );
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getBankId() {
        return bankId;
    }

    public UUID getAccountTypeId() {
        return accountTypeId;
    }

    public String getTitle() {
        return title;
    }

    public String getLastFour() {
        return lastFour;
    }

    public BankAccountPurpose getPurpose() {
        return purpose;
    }

    public String getCurrency() {
        return currency;
    }

    public BankAccountStatus getStatus() {
        return status;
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

    public long getEpoch() {
        return epoch;
    }

    public String getReason() {
        return reason;
    }
}