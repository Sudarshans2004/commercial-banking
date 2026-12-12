package com.commercialbanking.bankingservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Represents a bank-owned non-payment service definition.
 *
 * A service definition establishes catalog availability.
 * It does not automatically enable services for companies
 * or grant access to individual company users.
 *
 * Requirements:
 * FR-007 - Non-payment service catalog.
 * FR-008 - Company service provisioning dependency.
 * FR-028 - Restoration review.
 * FR-037 - Concurrent update protection.
 */
@Entity
@Table(name = "bank_service", schema = "public")
public class BankService {

    private static final UUID NIL_UUID =
            new UUID(0L, 0L);

    @Id
    @Column(
            name = "id",
            nullable = false,
            updatable = false
    )
    private UUID id;

    // A service definition belongs to exactly one bank.
    @Column(
            name = "bank_id",
            nullable = false,
            updatable = false
    )
    private UUID bankId;

    // Stable service identity must not change after creation.
    @Enumerated(EnumType.STRING)
    @Column(
            name = "service_code",
            nullable = false,
            length = 32,
            updatable = false
    )
    private BankServiceCode serviceCode;

    // Descriptive metadata may be maintained by a Bank Admin.
    @Column(
            name = "display_name",
            nullable = false,
            length = 90
    )
    private String displayName;

    // Changing scope could invalidate existing access paths.
    // Scope remains immutable after catalog creation.
    @Enumerated(EnumType.STRING)
    @Column(
            name = "scope",
            nullable = false,
            length = 10,
            updatable = false
    )
    private BankServiceScope scope;

    @Enumerated(EnumType.STRING)
    @Column(
            name = "status",
            nullable = false,
            length = 8
    )
    private BankServiceStatus status;

    // Preserve the original authenticated creation actor.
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

    // Hibernate manages optimistic-locking increments.
    @Version
    @Column(
            name = "version",
            nullable = false
    )
    private Long version;

    // Security generation used to invalidate stale grants.
    @Column(
            name = "epoch",
            nullable = false
    )
    private long epoch;

    /**
     * Required by JPA.
     *
     * New service definitions must be created using
     * the validated domain factory.
     */
    protected BankService() {
    }

    /**
     * Initializes the database version for new records.
     *
     * Leave version null during domain construction so
     * Hibernate recognizes an assigned-ID entity as new.
     *
     * The existing PostgreSQL schema requires version >= 1.
     * Hibernate manages subsequent version increments.
     */
    @PrePersist
    private void initializeVersion() {

        if (this.version == null) {

            this.version = 1L;
        }
    }

    /**
     * Creates a new bank-owned service definition.
     *
     * The application service must first verify:
     *
     * 1. Active and authorized Bank Admin.
     * 2. Correct bank ownership.
     * 3. Unique service code within that bank.
     * 4. Approved service/action combination.
     *
     * This factory validates local domain invariants only.
     * It does not perform authorization or persistence.
     */
    public static BankService create(
            UUID id,
            UUID bankId,
            BankServiceCode serviceCode,
            String displayName,
            BankServiceScope scope,
            String createdBy,
            Instant now
    ) {

        validateIdentifier(id, "Service ID");

        validateIdentifier(bankId, "Bank ID");

        Objects.requireNonNull(
                serviceCode,
                "Service code is required"
        );

        Objects.requireNonNull(
                scope,
                "Service scope is required"
        );

        // All approved Release 1.0 services are
        // account-scoped according to SRS Section 3.3.
        if (scope != BankServiceScope.ACCOUNT) {

            throw new IllegalArgumentException(
                    "Release 1.0 services require ACCOUNT scope"
            );
        }

        String validatedDisplayName =
                validateDisplayName(displayName);

        validateCreatedBy(createdBy);

        Objects.requireNonNull(
                now,
                "Creation timestamp is required"
        );

        BankService service = new BankService();

        service.id = id;
        service.bankId = bankId;
        service.serviceCode = serviceCode;
        service.displayName = validatedDisplayName;
        service.scope = scope;
        service.status = BankServiceStatus.ACTIVE;
        service.createdBy = createdBy;
        service.createdAt = now;
        service.updatedAt = now;

        // Initial security generation.
        service.epoch = 1L;

        // Version deliberately remains null until persistence.

        return service;
    }

    /**
     * Updates descriptive service metadata.
     *
     * Display-name changes do not alter service identity,
     * scope, availability or existing review generations.
     *
     * @return true if modified; false if unchanged
     */
    public boolean updateDisplayName(
            String displayName,
            Instant now
    ) {

        requireActive();

        String validatedDisplayName =
                validateDisplayName(displayName);

        validateChangeTime(now);

        // Avoid unnecessary database updates and version
        // increments when the normalized name is unchanged.
        if (Objects.equals(
                this.displayName,
                validatedDisplayName
        )) {

            return false;
        }

        this.displayName = validatedDisplayName;
        this.updatedAt = now;

        // Do not advance the security epoch.
        // Hibernate handles optimistic-locking version changes.

        return true;
    }

    /**
     * Retires the bank-owned service definition.
     *
     * Retirement makes the service unavailable for
     * new provisioning and effective service access.
     *
     * The application layer must validate bank authority,
     * expected version and audit reason, then persist the
     * state change and audit event atomically.
     */
    public void retire(Instant now) {

        if (!this.status.canTransitionTo(
                BankServiceStatus.RETIRED
        )) {

            throw new IllegalStateException(
                    "Invalid bank service lifecycle transition"
            );
        }

        validateChangeTime(now);

        // Calculate before mutation so an overflow cannot
        // leave the entity in a partially modified state.
        long nextEpoch = Math.incrementExact(this.epoch);

        this.status = BankServiceStatus.RETIRED;
        this.updatedAt = now;
        this.epoch = nextEpoch;

        // Do not delete dependent company services,
        // account eligibility or historical user grants.
    }

    /**
     * Indicates catalog availability only.
     *
     * An active bank service is not sufficient
     * to authorize a company user.
     */
    public boolean isActive() {

        return this.status == BankServiceStatus.ACTIVE;
    }

    private void requireActive() {

        if (!isActive()) {

            throw new IllegalStateException(
                    "Bank service is not active"
            );
        }
    }

    private static void validateIdentifier(
            UUID value,
            String fieldName
    ) {

        Objects.requireNonNull(
                value,
                fieldName + " is required"
        );

        // Reject the reserved all-zero identifier.
        if (NIL_UUID.equals(value)) {

            throw new IllegalArgumentException(
                    fieldName + " is invalid"
            );
        }
    }

    /**
     * Matches the existing varchar(90) schema constraint.
     */
    private static String validateDisplayName(
            String displayName
    ) {

        if (displayName == null
                || displayName.isBlank()
                || displayName.length() > 90) {

            throw new IllegalArgumentException(
                    "Service display name must contain "
                            + "between 1 and 90 characters"
            );
        }

        return displayName.strip();
    }

    private static void validateCreatedBy(
            String createdBy
    ) {

        if (createdBy == null
                || createdBy.isBlank()
                || createdBy.length() > 160) {

            throw new IllegalArgumentException(
                    "Creation actor must contain "
                            + "between 1 and 160 characters"
            );
        }
    }

    /**
     * Prevents accepted service changes from moving
     * the recorded modification time backwards.
     */
    private void validateChangeTime(Instant now) {

        Objects.requireNonNull(
                now,
                "Modification timestamp is required"
        );

        if (now.isBefore(this.createdAt)
                || now.isBefore(this.updatedAt)) {

            throw new IllegalArgumentException(
                    "Invalid service modification timestamp"
            );
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getBankId() {
        return bankId;
    }

    public BankServiceCode getServiceCode() {
        return serviceCode;
    }

    public String getDisplayName() {
        return displayName;
    }

    public BankServiceScope getScope() {
        return scope;
    }

    public BankServiceStatus getStatus() {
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

    public long getEpoch() {
        return epoch;
    }
}