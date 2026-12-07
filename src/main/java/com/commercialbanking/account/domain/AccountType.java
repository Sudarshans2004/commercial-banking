package com.commercialbanking.account.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Account type aggregate root entity.
 *
 * Maps to the 'account_type' table in PostgreSQL.
 *
 * Represents a bank-owned deposit product definition
 * used to classify existing commercial bank accounts.
 *
 * Maintains product identity, owning bank, product family,
 * display name, interest-bearing attribute and lifecycle status.
 *
 * Product identity, bank ownership and product code
 * must remain unchanged throughout the product lifecycle.
 *
 * Related requirements: FR-002, BR-002 and AT-002.
 */
@Entity
@Table(name = "account_type", schema = "public")
public class AccountType {

    /**
     * Unique identity of the account product.
     *
     * Supplied by the application during creation
     * and preserved throughout the product lifecycle.
     */
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    /**
     * Identifies the bank that owns this account product.
     *
     * Bank ownership must be derived from the authenticated
     * Bank Admin by the application service.
     */
    @Column(
            name = "bank_id",
            nullable = false,
            updatable = false
    )
    private UUID bankId;

    /**
     * Stable product identifier that is unique within
     * the owning bank.
     *
     * Example: COMM_DDA.
     *
     * Product codes cannot be changed after creation.
     */
    @Column(
            name = "product_code",
            nullable = false,
            length = 32,
            updatable = false
    )
    private String productCode;

    /**
     * Deposit product classification.
     *
     * Stored as a readable enum name rather than
     * a numeric ordinal value.
     */
    @Enumerated(EnumType.STRING)
    @Column(
            name = "family",
            nullable = false,
            length = 12,
            updatable = false
    )
    private AccountTypeFamily family;

    /**
     * Human-readable product name displayed to users.
     *
     * Can be corrected without changing product identity
     * or replacing existing bank account references.
     */
    @Column(
            name = "display_name",
            nullable = false,
            length = 90
    )
    private String displayName;

    /**
     * Indicates whether the product earns interest.
     *
     * This attribute is independent of the account purpose
     * and deposit product family.
     */
    @Column(
            name = "interest_bearing",
            nullable = false
    )
    private boolean interestBearing;

    /**
     * Current lifecycle status of the product.
     *
     * ACTIVE products may be considered for new account links.
     * RETIRED products remain available for historical references.
     */
    @Enumerated(EnumType.STRING)
    @Column(
            name = "status",
            nullable = false,
            length = 12
    )
    private AccountTypeStatus status;

    /**
     * Authenticated actor reference responsible for
     * creating this account product.
     */
    @Column(
            name = "created_by",
            nullable = false,
            length = 160,
            updatable = false
    )
    private String createdBy;

    /**
     * UTC timestamp at which the product was created.
     *
     * The original creation timestamp is immutable.
     */
    @Column(
            name = "created_at",
            nullable = false,
            updatable = false
    )
    private Instant createdAt;

    /**
     * UTC timestamp of the most recent product modification.
     */
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * Optimistic locking version.
     *
     * Hibernate uses this value to detect concurrent
     * modifications and prevent lost updates.
     */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    /**
     * Default constructor required by JPA.
     *
     * Protected access prevents ordinary application code
     * from creating an incomplete account product.
     */
    protected AccountType() {
    }

    /**
     * Internal constructor used by the product creation factory.
     *
     * Initializes a new product in ACTIVE status while preserving
     * the supplied product identity and bank ownership.
     */
    private AccountType(
            UUID id,
            UUID bankId,
            String productCode,
            AccountTypeFamily family,
            String displayName,
            boolean interestBearing,
            String createdBy,
            Instant createdAt
    ) {
        this.id = id;
        this.bankId = bankId;
        this.productCode = productCode;
        this.family = family;
        this.displayName = displayName;
        this.interestBearing = interestBearing;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
        this.status = AccountTypeStatus.ACTIVE;
    }

    /**
     * Creates a new bank-owned account product.
     *
     * Validates mandatory product information before
     * constructing the entity.
     *
     * Bank authorization and product uniqueness must be
     * verified separately by the application service.
     *
     * @param id server-generated product identity
     * @param bankId authenticated bank scope
     * @param productCode stable product identifier
     * @param family supported deposit product family
     * @param displayName human-readable product name
     * @param interestBearing whether the product earns interest
     * @param createdBy authenticated creator reference
     * @param now product creation timestamp
     * @return a new ACTIVE account product
     */
    public static AccountType create(
            UUID id,
            UUID bankId,
            String productCode,
            AccountTypeFamily family,
            String displayName,
            boolean interestBearing,
            String createdBy,
            Instant now
    ) {
        // Validate mandatory identities and classification.
        Objects.requireNonNull(id, "Product ID is required");
        Objects.requireNonNull(bankId, "Bank ID is required");
        Objects.requireNonNull(family, "Product family is required");
        Objects.requireNonNull(now, "Creation timestamp is required");

        // Validate text fields against database column limits.
        String validProductCode = validateText(
                productCode, "Product code", 32);

        String validDisplayName = validateText(
                displayName, "Display name", 90);

        String validCreatedBy = validateText(
                createdBy, "Creator reference", 160);

        // Create the product with its initial ACTIVE status.
        return new AccountType(
                id,
                bankId,
                validProductCode,
                family,
                validDisplayName,
                interestBearing,
                validCreatedBy,
                now
        );
    }

    /**
     * Initializes the entity version before its first INSERT.
     *
     * The approved PostgreSQL schema requires version >= 1.
     *
     * The version remains null until persistence so that
     * Spring Data JPA recognizes the entity as new.
     */
    @PrePersist
    private void initializeVersion() {
        if (this.version == null) {
            this.version = 1L;
        }
    }

    /**
     * Corrects the display name of an existing product.
     *
     * Preserves product identity, product code, bank ownership
     * and existing account references.
     *
     * Rejects modifications based on an outdated version.
     *
     * @param displayName corrected product display name
     * @param expectedVersion version supplied for maintenance
     * @param now modification timestamp
     */
    public void rename(
            String displayName,
            Long expectedVersion,
            Instant now
    ) {
        // Reject stale requests before changing entity state.
        validateExpectedVersion(expectedVersion);

        String validDisplayName = validateText(
                displayName, "Display name", 90);

        validateUpdateTimestamp(now);

        // Avoid unnecessary updates when the label is unchanged.
        if (Objects.equals(this.displayName, validDisplayName)) {
            return;
        }

        // Modify only the approved display metadata.
        this.displayName = validDisplayName;
        this.updatedAt = now;
    }

    /**
     * Retires the account product.
     *
     * Prevents the product from being considered for
     * new account linking operations.
     *
     * Does not delete the product, existing bank accounts
     * or existing company account links.
     *
     * @param expectedVersion version supplied for retirement
     * @param now retirement timestamp
     */
    public void retire(Long expectedVersion, Instant now) {

        // Prevent retirement using an outdated entity version.
        validateExpectedVersion(expectedVersion);

        validateUpdateTimestamp(now);

        // Avoid modifying an already retired product.
        if (this.status == AccountTypeStatus.RETIRED) {
            return;
        }

        this.status = AccountTypeStatus.RETIRED;
        this.updatedAt = now;
    }

    /**
     * Indicates whether the product may be considered
     * for a new account linking operation.
     *
     * This checks only product status. Source account status,
     * bank ownership, customer ownership and existing links
     * must also be checked by the account linking policy.
     *
     * @return true when the product is ACTIVE
     */
    public boolean isAvailableForNewLinks() {
        return this.status == AccountTypeStatus.ACTIVE;
    }

    /**
     * Validates the caller's expected optimistic lock version.
     *
     * Hibernate performs an additional database-level version
     * check when the entity update is flushed.
     *
     * @param expectedVersion version expected by the caller
     */
    private void validateExpectedVersion(Long expectedVersion) {

        if (expectedVersion == null
                || !Objects.equals(this.version, expectedVersion)) {

            throw new OptimisticLockException(
                    "Account product version does not match"
            );
        }
    }

    /**
     * Ensures product maintenance timestamps do not move
     * backward relative to the stored modification timestamp.
     *
     * @param now timestamp of the requested modification
     */
    private void validateUpdateTimestamp(Instant now) {

        Objects.requireNonNull(
                now, "Modification timestamp is required");

        if (now.isBefore(this.updatedAt)) {
            throw new IllegalArgumentException(
                    "Modification timestamp cannot precede "
                            + "the previous update timestamp"
            );
        }
    }

    /**
     * Validates mandatory text fields against their
     * corresponding database column lengths.
     *
     * Removes surrounding whitespace and rejects blank values.
     *
     * @param value text supplied for the field
     * @param fieldName field name used in validation messages
     * @param maxLength maximum supported column length
     * @return validated text
     */
    private static String validateText(
            String value,
            String fieldName,
            int maxLength
    ) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    fieldName + " is required"
            );
        }

        String normalizedValue = value.strip();

        // PostgreSQL VARCHAR length counts characters rather
        // than Java UTF-16 code units.
        int characterCount = normalizedValue.codePointCount(
                0, normalizedValue.length());

        if (characterCount > maxLength) {
            throw new IllegalArgumentException(
                    fieldName + " must not exceed "
                            + maxLength + " characters"
            );
        }

        return normalizedValue;
    }

    // ---------------------------------------------------------
    // Read-only accessors
    // ---------------------------------------------------------

    public UUID getId() {
        return id;
    }

    public UUID getBankId() {
        return bankId;
    }

    public String getProductCode() {
        return productCode;
    }

    public AccountTypeFamily getFamily() {
        return family;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean isInterestBearing() {
        return interestBearing;
    }

    public AccountTypeStatus getStatus() {
        return status;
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

    /**
     * Compares account products using their persistent identity.
     *
     * Two products with the same non-null UUID represent
     * the same persistent product.
     */
    @Override
    public boolean equals(Object object) {

        if (this == object) {
            return true;
        }

        if (!(object instanceof AccountType accountType)) {
            return false;
        }

        return getId() != null
                && getId().equals(accountType.getId());
    }

    /**
     * Returns a hash code based on the immutable
     * account product identity.
     */
    @Override
    public int hashCode() {
        return Objects.hash(getId());
    }
}