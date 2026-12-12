package com.commercialbanking.bankingservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Bank-owned company service provisioning association.
 *
 * Provisioning a service does not automatically grant
 * account eligibility or individual user permissions.
 *
 * Requirements:
 * FR-008 - Bank-controlled provisioning.
 * FR-027 - Service suspension.
 * FR-028 - Explicit restoration review.
 * FR-036 - Tenant isolation.
 * FR-037 - Optimistic concurrency.
 */
@Entity
@Table(name = "company_service", schema = "public")
public class CompanyService {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(name = "bank_id", nullable = false, updatable = false)
    private UUID bankId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Column(name = "service_id", nullable = false, updatable = false)
    private UUID serviceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private CompanyServiceStatus status;

    @Column(
            name = "created_by",
            nullable = false,
            updatable = false,
            length = 160
    )
    private String createdBy;

    @Column(
            name = "created_at",
            nullable = false,
            updatable = false
    )
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /*
     * Hibernate manages the optimistic resource version.
     * Application code must never manually increment it.
     */
    @Version
    @Column(nullable = false)
    private Long version;

    /*
     * Business review generation.
     *
     * Suspension advances this value so historical
     * grant reviews cannot automatically become effective.
     */
    @Column(nullable = false)
    private long epoch;

    @Column(length = 240)
    private String reason;

    protected CompanyService() {
        // Required by JPA.
    }

    /**
     * Creates an initially enabled provisioning association.
     *
     * The application service must establish Bank Admin
     * authority, same-bank ownership, valid parent states,
     * and uniqueness before persisting this entity.
     */
    public static CompanyService create(
            UUID id,
            UUID bankId,
            UUID companyId,
            UUID serviceId,
            String createdBy,
            String reason,
            Instant createdAt
    ) {

        Objects.requireNonNull(id, "Provisioning ID is required");
        Objects.requireNonNull(bankId, "Bank ID is required");
        Objects.requireNonNull(companyId, "Company ID is required");
        Objects.requireNonNull(serviceId, "Service ID is required");

        Objects.requireNonNull(
                createdAt,
                "Creation timestamp is required"
        );

        validateActor(createdBy);
        validateReason(reason);

        CompanyService provisioning = new CompanyService();

        provisioning.id = id;
        provisioning.bankId = bankId;
        provisioning.companyId = companyId;
        provisioning.serviceId = serviceId;

        provisioning.status = CompanyServiceStatus.ENABLED;

        provisioning.createdBy = createdBy;
        provisioning.createdAt = createdAt;
        provisioning.updatedAt = createdAt;

        provisioning.epoch = 1L;
        provisioning.reason = reason;

        return provisioning;
    }

    /**
     * Aligns the initial persisted version with the
     * existing database generation constraint.
     */
    @PrePersist
    private void initializeVersion() {

        if (version == null) {
            version = 1L;
        }
    }

    /**
     * Suspends the provisioned service.
     *
     * FR-027:
     * Advance the review generation exactly once.
     *
     * Effective authorization must check this generation
     * and the current provisioning status.
     */
    public boolean suspend(
            String reason,
            Instant changedAt
    ) {

        validateChange(reason, changedAt);

        // Repeated suspension must not advance the epoch.
        if (status == CompanyServiceStatus.SUSPENDED) {
            return false;
        }

        /*
         * Calculate before modifying the entity.
         * Prevent silent overflow of the generation.
         */
        long nextEpoch = Math.incrementExact(epoch);

        this.status = CompanyServiceStatus.SUSPENDED;
        this.epoch = nextEpoch;
        this.reason = reason;
        this.updatedAt = changedAt;

        return true;
    }

    /**
     * Restores company-level service availability.
     *
     * FR-028:
     * Preserve the advanced review generation.
     *
     * Never reactivate historical grants or account
     * eligibility automatically from this entity.
     */
    public boolean restore(
            String reason,
            Instant changedAt
    ) {

        validateChange(reason, changedAt);

        // Repeated restoration is not a new mutation.
        if (status == CompanyServiceStatus.ENABLED) {
            return false;
        }

        this.status = CompanyServiceStatus.ENABLED;
        this.reason = reason;
        this.updatedAt = changedAt;

        return true;
    }

    private void validateChange(
            String reason,
            Instant changedAt
    ) {

        validateReason(reason);

        Objects.requireNonNull(
                changedAt,
                "Change timestamp is required"
        );

        // Administrative history cannot move backwards.
        if (changedAt.isBefore(updatedAt)) {
            throw new IllegalArgumentException(
                    "Change timestamp precedes current update timestamp"
            );
        }

        if (status == null || epoch < 1L) {
            throw new IllegalStateException(
                    "Invalid company service lifecycle state"
            );
        }
    }

    private static void validateActor(String actor) {

        if (actor == null
                || actor.isBlank()
                || actor.length() > 160
                || actor.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(actor)) {

            throw new IllegalArgumentException(
                    "Valid provisioning actor is required"
            );
        }
    }

    private static void validateReason(String reason) {

        if (reason == null
                || reason.strip().length() < 5
                || reason.length() > 240
                || reason.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(reason)) {

            throw new IllegalArgumentException(
                    "Valid provisioning reason is required"
            );
        }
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

    public UUID getServiceId() {
        return serviceId;
    }

    public CompanyServiceStatus getStatus() {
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

    public String getReason() {
        return reason;
    }
}