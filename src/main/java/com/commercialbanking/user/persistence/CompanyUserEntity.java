package com.commercialbanking.user.persistence;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "company_user", schema = "public")
public class CompanyUserEntity {
    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    @Column(name = "first_name", nullable = false, length = 70)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 70)
    private String lastName;

    @Column(name = "username", nullable = false, length = 64)
    private String username;

    @Column(name = "email", nullable = false, length = 254)
    private String email;

    @Column(name = "phone", nullable = true, length = 20)
    private String phone;

    @Column(name = "identity_issuer", nullable = true, length = 200)
    private String identityIssuer;

    @Column(name = "subject_ref", nullable = true, length = 160)
    private String subjectRef;

    @Column(name = "mfa_status", nullable = false, length = 16)
    private String mfaStatus;

    @Column(name = "status", nullable = false, length = 12)
    private String status;

    @Column(name = "last_login_at", nullable = true)
    private Instant lastLoginAt;

    @Column(name = "activated_at", nullable = true)
    private Instant activatedAt;

    @Column(name = "deactivated_at", nullable = true)
    private Instant deactivatedAt;

    @Column(name = "created_by", nullable = false, updatable = false, length = 160)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "epoch", nullable = false)
    private long epoch;

    @Column(name = "reason", nullable = true, length = 240)
    private String reason;

    protected CompanyUserEntity() {
    }

    public UUID getId() {
        return id;
    }

    public UUID getCompanyId() {
        return companyId;
    }

    public String getFirstName() {
        return firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public String getUsername() {
        return username;
    }

    public String getEmail() {
        return email;
    }

    public String getPhone() {
        return phone;
    }

    public String getIdentityIssuer() {
        return identityIssuer;
    }

    public String getSubjectRef() {
        return subjectRef;
    }

    public String getMfaStatus() {
        return mfaStatus;
    }

    public String getStatus() {
        return status;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }

    public Instant getActivatedAt() {
        return activatedAt;
    }

    public Instant getDeactivatedAt() {
        return deactivatedAt;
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
        return reason;}
    /**
     * Updates the permitted contact information of a company user.
     *
     * The application service must validate the request,
     * verify authorization and resolve omitted fields
     * before invoking this method.
     *
     * Identity, lifecycle, permissions and epoch must remain unchanged.
     * Hibernate manages the version increment through @Version.
     */
    public void editContact(
            String first,
            String last,
            String number,
            Instant now
    ) {

        // Update only the permitted profile fields.
        this.firstName = first;
        this.lastName = last;
        this.phone = number;

        // Record the timestamp of the profile modification.
        this.updatedAt = now;
    }


}