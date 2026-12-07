package com.commercialbanking.bank.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Bank aggregate root entity.
 * Maps to the 'bank' table in the database.
 */
@Entity
@Table(name = "bank", schema = "public")
public class Bank {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "bank_code", nullable = false, length = 20, unique = true, updatable = false)
    private String bankCode;

    @Column(name = "legal_name", nullable = false, length = 140)
    private String legalName;

    @Column(name = "support_email", nullable = false, length = 254)
    private String supportEmail;

    @Column(name = "created_by", nullable = false, length = 160, updatable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Bank() {
        // Required by JPA
    }

    /**
     * Internal constructor for entity creation.
     */
    public Bank(UUID id, String bankCode, String legalName, String supportEmail,
                String createdBy, Instant createdAt, Instant updatedAt, Long version) {
        this.id = id;
        this.bankCode = bankCode;
        this.legalName = legalName;
        this.supportEmail = supportEmail;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.version = version;
    }

    // --- Getters ---

    public UUID getId() { return id; }
    public String getBankCode() { return bankCode; }
    public String getLegalName() { return legalName; }
    public String getSupportEmail() { return supportEmail; }
    public String getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }

    // --- Domain Mutations (Only for editable fields) ---

    public void updateProfile(String legalName, String supportEmail, Instant updatedAt) {
        this.legalName = legalName;
        this.supportEmail = supportEmail;
        this.updatedAt = updatedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Bank bank)) return false;
        return Objects.equals(id, bank.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}