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
 * Entity representing a bank staff administrator.
 * Maps identity provider (issuer/subject) to a specific bank scope.
 */
@Entity
@Table(name = "bank_admin", schema = "public")
public class BankAdmin {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "bank_id", nullable = false)
    private UUID bankId;

    @Column(name = "issuer", nullable = false, length = 200)
    private String issuer;

    @Column(name = "subject_ref", nullable = false, length = 160)
    private String subjectRef;

    @Column(name = "display_name", nullable = false, length = 100)
    private String displayName;

    @Column(name = "status", nullable = false, length = 16)
    private String status;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected BankAdmin() {
        // Required by JPA
    }

    public BankAdmin(UUID id, UUID bankId, String issuer, String subjectRef,
                     String displayName, String status, Instant createdAt, Instant updatedAt) {
        this.id = id;
        this.bankId = bankId;
        this.issuer = issuer;
        this.subjectRef = subjectRef;
        this.displayName = displayName;
        this.status = status;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    // --- Getters ---

    public UUID getId() { return id; }
    public UUID getBankId() { return bankId; }
    public String getIssuer() { return issuer; }
    public String getSubjectRef() { return subjectRef; }
    public String getDisplayName() { return displayName; }
    public String getStatus() { return status; }
    public Instant getLastLoginAt() { return lastLoginAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }

    /**
     * Checks if the admin is active and authorized to perform operations.
     */
    public boolean isActive() {
        return "ACTIVE".equals(status);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof BankAdmin that)) return false;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}