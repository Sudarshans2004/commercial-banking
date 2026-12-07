package com.commercialbanking.bank.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Company address entity - supports both BUSINESS and MAILING types.
 * Maps to 'company_address' table.
 *
 * Database Constraints (from V1 Migration):
 * - Unique: (company_id, kind) - exactly one BUSINESS and one MAILING per company
 * - kind IN ('BUSINESS', 'MAILING')
 * - country_code = 'US' (US-only commercial banking)
 * - state_code IN (50 US states + DC)
 * - postal_code ~ '^[0-9]{5}(-[0-9]{4})?$' (US ZIP or ZIP+4)
 * - version for optimistic locking
 */
@Entity
@Table(name = "company_address", schema = "public")
public class CompanyAddress {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "company_id",
            nullable = false,
            updatable = false
    )
    private Company company;

    @Column(
            name = "company_id",
            nullable = false,
            insertable = false,
            updatable = false
    )
    private UUID companyId;

    @Column(
            name = "kind",
            nullable = false,
            length = 12,
            updatable = false
    )
    @Enumerated(EnumType.STRING)
    private AddressKind kind;

    @Column(name = "street_1", nullable = false, length = 120)
    private String street1;

    @Column(name = "street_2", length = 100)
    private String street2;

    @Column(name = "city", nullable = false, length = 80)
    private String city;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "state_code", nullable = false, length = 2)
    private String stateCode;

    @Column(name = "postal_code", nullable = false, length = 10)
    private String postalCode;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "country_code", nullable = false, length = 2)
    private String countryCode;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected CompanyAddress() {
        // Required by JPA.
    }

    @PrePersist
    private void initializeVersion() {
        if (this.version == null) {
            this.version = 1L;
        }
    }

    /**
     * Full constructor for JPA/reconstitution.
     */
    public CompanyAddress(UUID id, UUID companyId, AddressKind kind,
                          String street1, String street2, String city,
                          String stateCode, String postalCode, String countryCode,
                          Instant createdAt, Instant updatedAt, Long version) {
        this.id = id;
        this.companyId = companyId;
        this.kind = kind;
        this.street1 = street1;
        this.street2 = street2;
        this.city = city;
        this.stateCode = stateCode;
        this.postalCode = postalCode;
        this.countryCode = countryCode;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.version = version;
    }

    // ============================================================
    // FACTORY METHODS (Enforce Business Rules)
    // ============================================================

    /**
     * Creates a BUSINESS address (required at registration per FR-003).
     * Country code fixed to "US" per database constraint.
     */
    public static CompanyAddress createBusiness(
            UUID id, UUID companyId,
            String street1, String street2, String city,
            String stateCode, String postalCode,
            Instant now) {
        return new CompanyAddress(
                id, companyId, AddressKind.BUSINESS,
                street1, street2, city, stateCode, postalCode, "US",
                now, now, null
        );
    }

    /**
     * Creates a MAILING address (optional, separate from business).
     */
    public static CompanyAddress createMailing(
            UUID id, UUID companyId,
            String street1, String street2, String city,
            String stateCode, String postalCode,
            Instant now) {
        return new CompanyAddress(
                id, companyId, AddressKind.MAILING,
                street1, street2, city, stateCode, postalCode, "US",
                now, now, null
        );
    }
    /**
     * Updates the editable fields of an existing company address.
     * The caller must validate the address fields before calling this method.
     */
    public void updateDetails(
            String street1,
            String street2,
            String city,
            String stateCode,
            String postalCode,
            Instant updatedAt
    ) {
        this.street1 = street1;
        this.street2 = street2;
        this.city = city;
        this.stateCode = stateCode;
        this.postalCode = postalCode;
        this.updatedAt = updatedAt;

        // Hibernate updates the @Version field when this change is flushed.
    }

    // ============================================================
    // GETTERS (No Setters - Immutable after creation)
    // ============================================================
    public UUID getId() { return id; }
    public UUID getCompanyId() { return companyId; }
    public AddressKind getKind() { return kind; }
    public String getStreet1() { return street1; }
    public String getStreet2() { return street2; }
    public String getCity() { return city; }
    public String getStateCode() { return stateCode; }
    public String getPostalCode() { return postalCode; }
    public String getCountryCode() { return countryCode; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }

    // Package-private setter for JPA cascade updates (used when company updates address)
    void attachTo(Company company) {

        Objects.requireNonNull(
                company, "Company is required");

        UUID ownerId = Objects.requireNonNull(
                company.getId(), "Company ID is required");

        if (companyId != null
                && !companyId.equals(ownerId)) {

            throw new IllegalArgumentException(
                    "Address belongs to another company");
        }

        this.company = company;
        this.companyId = ownerId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CompanyAddress that)) return false;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    // ============================================================
    // ENUM (Matches Database CHECK Constraint)
    // ============================================================
    public enum AddressKind {
        BUSINESS, MAILING
    }
}