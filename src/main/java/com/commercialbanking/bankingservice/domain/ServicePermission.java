package com.commercialbanking.bankingservice.domain;

import com.commercialbanking.bankingservice.domain.policy.ServiceActionPolicy;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.util.Objects;
import java.util.UUID;

/**
 * Explicit association between a bank service
 * and an approved atomic permission.
 *
 * This association defines supported service actions.
 * It is not a company user's entitlement.
 *
 * References:
 * FR-007, BR-007, FR-019, FR-022 and FR-023.
 */
@Entity
@Table(
        name = "service_permission",
        schema = "public"
)
public class ServicePermission {

    private static final UUID NIL_UUID =
            new UUID(0L, 0L);

    @Id
    @Column(
            name = "id",
            nullable = false,
            updatable = false
    )
    private UUID id;

    // The association belongs to the bank that
    // owns the corresponding service definition.
    @Column(
            name = "bank_id",
            nullable = false,
            updatable = false
    )
    private UUID bankId;

    // V1 enforces the composite foreign key:
    // (service_id, bank_id) -> bank_service(id, bank_id).
    @Column(
            name = "service_id",
            nullable = false,
            updatable = false
    )
    private UUID serviceId;

    // References an existing permission seeded by V2.
    // Never generate a new permission ID here.
    @Column(
            name = "permission_id",
            nullable = false,
            updatable = false
    )
    private UUID permissionId;

    // Hibernate manages optimistic locking.
    @Version
    @Column(
            name = "version",
            nullable = false
    )
    private Long version;

    /**
     * Required by JPA.
     */
    protected ServicePermission() {
    }

    /**
     * Preserve new-entity detection for assigned UUIDs
     * while satisfying the database version constraint.
     */
    @PrePersist
    private void initializeVersion() {

        if (this.version == null) {

            this.version = 1L;
        }
    }

    /**
     * Creates an explicit service/permission association.
     *
     * The application layer must supply:
     *
     * 1. An authorized, same-bank service.
     * 2. A permission ID resolved from the fixed catalog.
     * 3. The code and scope of that same catalog row.
     *
     * Authorization, duplicate checks and persistence
     * remain application-layer responsibilities.
     */
    public static ServicePermission create(
            UUID id,
            BankService service,
            UUID permissionId,
            String permissionCode,
            String permissionScope
    ) {

        validateIdentifier(
                id,
                "Service permission ID"
        );

        validateIdentifier(
                permissionId,
                "Permission ID"
        );

        Objects.requireNonNull(
                service,
                "Bank service is required"
        );

        // Retired catalog entries cannot acquire
        // new service/action associations.
        if (!service.isActive()) {

            throw new IllegalStateException(
                    "Bank service is not active"
            );
        }

        validateIdentifier(
                service.getId(),
                "Service ID"
        );

        validateIdentifier(
                service.getBankId(),
                "Bank ID"
        );

        // Validate the exact permission against
        // the approved service/action matrix.
        ServiceActionPolicy.validatePermission(
                service.getServiceCode(),
                service.getScope(),
                permissionCode,
                permissionScope
        );

        ServicePermission mapping =
                new ServicePermission();

        mapping.id = id;

        // Derive bank ownership from the service.
        // Never accept an independent client bank ID.
        mapping.bankId = service.getBankId();

        mapping.serviceId = service.getId();
        mapping.permissionId = permissionId;

        // Version remains null until persistence.

        return mapping;
    }

    private static void validateIdentifier(
            UUID value,
            String fieldName
    ) {

        Objects.requireNonNull(
                value,
                fieldName + " is required"
        );

        if (NIL_UUID.equals(value)) {

            throw new IllegalArgumentException(
                    fieldName + " is invalid"
            );
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getBankId() {
        return bankId;
    }

    public UUID getServiceId() {
        return serviceId;
    }

    public UUID getPermissionId() {
        return permissionId;
    }

    public Long getVersion() {
        return version;
    }
}