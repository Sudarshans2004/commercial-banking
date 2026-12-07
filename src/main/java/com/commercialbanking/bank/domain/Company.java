package com.commercialbanking.bank.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "company", schema = "public")
public class Company {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "bank_id", nullable = false)
    private UUID bankId;

    @Column(name = "customer_ref", nullable = false, length = 80)
    private String customerRef;

    @Column(name = "legal_name", nullable = false, length = 160)
    private String legalName;

    @Column(name = "dba_name", length = 160)
    private String dbaName;

    @Column(name = "tax_id_ref", length = 80)
    private String taxIdRef;

    @Column(name = "entity_type", nullable = false, length = 24)
    @Enumerated(EnumType.STRING)
    private EntityType entityType;

    @Column(name = "contact_name", nullable = false, length = 100)
    private String contactName;

    @Column(name = "contact_email", nullable = false, length = 254)
    private String contactEmail;

    @Column(name = "contact_phone", length = 20)
    private String contactPhone;

    @Column(name = "representative_ref", nullable = false, length = 80)
    private String representativeRef;

    @Column(name = "relationship_status", nullable = false, length = 16)
    @Enumerated(EnumType.STRING)
    private RelationshipStatus relationshipStatus;

    @Column(name = "digital_status", nullable = false, length = 16)
    @Enumerated(EnumType.STRING)
    private DigitalStatus digitalStatus;

    @Column(name = "activated_at")
    private Instant activatedAt;

    @Column(name = "created_by", nullable = false, length = 160, updatable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "epoch", nullable = false)
    private Long epoch;

    @Column(name = "reason", length = 240)
    private String reason;

    @OneToMany(
            mappedBy = "company",
            cascade = {
                    CascadeType.PERSIST,
                    CascadeType.MERGE
            },
            fetch = FetchType.LAZY
    )
    private List<CompanyAddress> addresses =
            new ArrayList<>();

    protected Company() {
        // Required by JPA.
    }
    @PrePersist
    private void initializeVersion() {
        if (this.version == null) {
            this.version = 1L;
        }
    }

    public static Company register(
            UUID id,
            UUID bankId,
            String customerRef,
            String legalName,
            String dbaName,
            String taxIdRef,
            EntityType entityType,
            String representativeRef,
            String contactName,
            String contactEmail,
            String contactPhone,
            CompanyAddress businessAddress,
            CompanyAddress mailingAddress,
            String createdBy,
            Instant now
    ) {
        Objects.requireNonNull(id, "Company ID is required");
        Objects.requireNonNull(businessAddress, "Business address is required");

        Company company = new Company();
        company.id = id;
        company.bankId = bankId;
        company.customerRef = customerRef;
        company.legalName = legalName;
        company.dbaName = dbaName;
        company.taxIdRef = taxIdRef;
        company.entityType = entityType;
        company.representativeRef = representativeRef;
        company.contactName = contactName;
        company.contactEmail = contactEmail;
        company.contactPhone = contactPhone;
        company.relationshipStatus = RelationshipStatus.APPROVED;
        company.digitalStatus = DigitalStatus.PENDING;
        company.createdBy = createdBy;
        company.createdAt = now;
        company.updatedAt = now;
        company.epoch = 1L;

        company.attachAddress(businessAddress, CompanyAddress.AddressKind.BUSINESS);

        if (mailingAddress != null) {
            company.attachAddress(mailingAddress, CompanyAddress.AddressKind.MAILING);
        }

        return company;
    }

    public void updateProfile(
            String dbaName,
            String contactName,
            String contactEmail,
            String contactPhone,
            CompanyAddress businessAddress,
            CompanyAddress mailingAddress,
            String updatedBy,
            Instant updatedAt,
            Long expectedVersion
    ) {
        if (!Objects.equals(this.version, expectedVersion)) {
            throw new OptimisticLockException(
                    "Company was modified by another transaction. Expected version: "
                            + expectedVersion);
        }

        Objects.requireNonNull(businessAddress, "Business address is required");

        attachAddress(businessAddress, CompanyAddress.AddressKind.BUSINESS);

        if (mailingAddress != null) {
            attachAddress(mailingAddress, CompanyAddress.AddressKind.MAILING);
        }

        this.dbaName = dbaName;
        this.contactName = contactName;
        this.contactEmail = contactEmail;
        this.contactPhone = contactPhone;
        this.updatedAt = updatedAt;
    }

    public void activate(Instant activatedAt) {
        this.digitalStatus = DigitalStatus.ACTIVE;
        this.activatedAt = activatedAt;
        this.updatedAt = activatedAt;
        this.epoch++;
    }

    public void suspend(String reason, Instant updatedAt) {
        validateActive("suspend");
        this.digitalStatus = DigitalStatus.SUSPENDED;
        this.reason = reason;
        this.updatedAt = updatedAt;
        this.epoch++;
    }

    public void restore(String reason, Instant updatedAt) {
        if (this.digitalStatus != DigitalStatus.SUSPENDED) {
            throw new IllegalStateException("Only SUSPENDED companies can be restored");
        }

        this.digitalStatus = DigitalStatus.ACTIVE;
        this.reason = reason;
        this.updatedAt = updatedAt;
        this.epoch++;
    }

    public void deactivate(String reason, Instant updatedAt) {
        validateActive("deactivate");
        this.digitalStatus = DigitalStatus.DEACTIVATED;
        this.reason = reason;
        this.updatedAt = updatedAt;
        this.epoch++;
    }

    public void close(String reason, Instant updatedAt) {
        if (this.digitalStatus == DigitalStatus.CLOSED) {
            throw new IllegalStateException("Company already closed");
        }

        this.digitalStatus = DigitalStatus.CLOSED;
        this.reason = reason;
        this.updatedAt = updatedAt;
        this.epoch++;
    }

    public void endRelationship(String reason, Instant updatedAt) {
        if (this.relationshipStatus == RelationshipStatus.ENDED) {
            throw new IllegalStateException("Relationship already ended");
        }

        this.relationshipStatus = RelationshipStatus.ENDED;
        this.reason = reason;
        this.updatedAt = updatedAt;
        this.epoch++;
    }

    private void validateActive(String operation) {
        if (this.digitalStatus != DigitalStatus.ACTIVE) {
            throw new IllegalStateException(
                    "Cannot " + operation + " company with digital status: "
                            + this.digitalStatus);
        }
    }

    public UUID getId() { return id; }
    public UUID getBankId() { return bankId; }
    public String getCustomerRef() { return customerRef; }
    public String getLegalName() { return legalName; }
    public String getDbaName() { return dbaName; }
    public String getTaxIdRef() { return taxIdRef; }
    public EntityType getEntityType() { return entityType; }
    public String getContactName() { return contactName; }
    public String getContactEmail() { return contactEmail; }
    public String getContactPhone() { return contactPhone; }
    public String getRepresentativeRef() { return representativeRef; }
    public RelationshipStatus getRelationshipStatus() { return relationshipStatus; }
    public DigitalStatus getDigitalStatus() { return digitalStatus; }
    public Instant getActivatedAt() { return activatedAt; }
    public String getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }
    public Long getEpoch() { return epoch; }
    public String getReason() { return reason; }
    public CompanyAddress getBusinessAddress() {
        return findAddress(
                CompanyAddress.AddressKind.BUSINESS);
    }

    public CompanyAddress getMailingAddress() {
        return findAddress(
                CompanyAddress.AddressKind.MAILING);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof Company company)) {
            return false;
        }
        return Objects.equals(id, company.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    public enum EntityType {
        LLC, CORPORATION, PARTNERSHIP, SOLE_PROPRIETOR
    }

    public enum RelationshipStatus {
        APPROVED, ENDED
    }

    public enum DigitalStatus {
        PENDING, ACTIVE, SUSPENDED, DEACTIVATED, CLOSED
    }
    private CompanyAddress findAddress(
            CompanyAddress.AddressKind kind) {

        return addresses.stream()
                .filter(address ->
                        address.getKind() == kind)
                .findFirst()
                .orElse(null);
    }
    private void attachAddress(
            CompanyAddress address,
            CompanyAddress.AddressKind kind) {

        Objects.requireNonNull(
                address, "Address is required");

        if (address.getKind() != kind) {
            throw new IllegalArgumentException(
                    "Address kind does not match");
        }

        CompanyAddress existing = findAddress(kind);

        if (existing != null && existing != address) {
            throw new IllegalArgumentException(
                    "Update the existing address in place");
        }

        address.attachTo(this);

        if (existing == null) {
            addresses.add(address);
        }
    }
}
