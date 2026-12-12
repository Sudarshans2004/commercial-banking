package com.commercialbanking.bankingservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Bank-owned compatibility mapping between a deposit
 * account product and a non-payment banking service.
 *
 * Requirements:
 * FR-009 - Account eligibility prerequisites.
 * FR-036 - Bank ownership.
 * FR-037 - Concurrent update protection.
 *
 * Architecture reference: Section 3.3, product_service.
 *
 * A compatibility mapping does not independently grant
 * company, account or user-level authorization.
 */
@Entity
@Table(name = "product_service", schema = "public")
public class ProductService {

    @Id
    @Column(
            name = "id",
            nullable = false,
            updatable = false
    )
    private UUID id;

    @Column(
            name = "bank_id",
            nullable = false,
            updatable = false
    )
    private UUID bankId;

    @Column(
            name = "account_type_id",
            nullable = false,
            updatable = false
    )
    private UUID accountTypeId;

    @Column(
            name = "service_id",
            nullable = false,
            updatable = false
    )
    private UUID serviceId;

    @Column(
            name = "supported",
            nullable = false
    )
    private boolean supported;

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

    @Column(
            name = "updated_at",
            nullable = false
    )
    private Instant updatedAt;

    /*
     * Keep the version null until initial persistence.
     *
     * This allows Spring Data JPA to recognize a new
     * entity even though its UUID is assigned beforehand.
     *
     * Hibernate manages subsequent version advancement.
     */
    @Version
    @Column(
            name = "version",
            nullable = false
    )
    private Long version;

    /**
     * Required by JPA.
     *
     * Business code must use the create() factory.
     */
    protected ProductService() {
    }

    /**
     * Creates an explicit compatibility decision.
     *
     * Parent existence, bank ownership, lifecycle and
     * service scope must be checked by the application
     * service before persistence.
     */
    public static ProductService create(

            UUID id,

            UUID bankId,

            UUID accountTypeId,

            UUID serviceId,

            boolean supported,

            String createdBy,

            Instant createdAt

    ) {

        ProductService compatibility = new ProductService();

        compatibility.id = Objects.requireNonNull(
                id,
                "Compatibility ID is required"
        );

        compatibility.bankId = Objects.requireNonNull(
                bankId,
                "Bank ID is required"
        );

        compatibility.accountTypeId = Objects.requireNonNull(
                accountTypeId,
                "Account type ID is required"
        );

        compatibility.serviceId = Objects.requireNonNull(
                serviceId,
                "Service ID is required"
        );

        compatibility.supported = supported;

        compatibility.createdBy =
                validateActor(createdBy);

        compatibility.createdAt = Objects.requireNonNull(
                createdAt,
                "Creation timestamp is required"
        );

        compatibility.updatedAt = createdAt;

        return compatibility;
    }

    /**
     * Initializes the persisted version according to
     * the existing database generation convention.
     */
    @PrePersist
    private void initializeVersion() {

        if (version == null) {

            version = 1L;
        }
    }

    /**
     * Changes the explicit product compatibility decision.
     *
     * Important:
     * This method only changes local compatibility state.
     *
     * Withdrawal must be coordinated with downstream
     * eligibility/review invalidation by the application
     * service within the required transaction boundary.
     *
     * Restoration must not silently restore prior grants.
     *
     * @return true when the supported state changes
     */
    public boolean updateSupported(
            boolean requestedSupported,
            Instant changedAt
    ) {

        Objects.requireNonNull(
                changedAt,
                "Maintenance timestamp is required"
        );

        // Preserve chronological consistency.
        if (changedAt.isBefore(updatedAt)) {

            throw new IllegalArgumentException(
                    "Maintenance timestamp cannot precede the last update"
            );
        }

        // Unchanged state must not produce another
        // timestamp or resource version advancement.
        if (supported == requestedSupported) {

            return false;
        }

        this.supported = requestedSupported;

        this.updatedAt = changedAt;

        // Hibernate advances the version at persistence.
        // Do not manually increment it here.
        return true;
    }

    /**
     * Validate the server-resolved actor reference
     * against the existing persistence constraints.
     */
    private static String validateActor(String actor) {

        if (actor == null
                || actor.isBlank()
                || actor.length() > 160
                || actor.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder()
                .canEncode(actor)) {

            throw new IllegalArgumentException(
                    "Valid creator reference is required"
            );
        }

        return actor;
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

    public UUID getServiceId() {

        return serviceId;
    }

    public boolean isSupported() {

        return supported;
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
}