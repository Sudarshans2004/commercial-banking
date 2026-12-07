package com.commercialbanking.common.idempotency;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable successful command receipt entity.
 *
 * Maps to the existing public.command_receipt table.
 *
 * Retains scoped request digests and the original successful
 * result reference for retry-safe command processing.
 *
 * Receipts are append-only through ordinary application
 * operations. Raw keys and request bodies are not retained.
 *
 * Related requirements: FR-041 and BR-041.
 */
@Entity
@Table(name = "command_receipt", schema = "public")
public class CommandReceipt {

    private static final int DIGEST_LENGTH = 32;

    private static final Duration RECEIPT_WINDOW =
            Duration.ofHours(24);

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "bank_id", nullable = false, updatable = false)
    private UUID bankId;

    @Column(name = "company_id", updatable = false)
    private UUID companyId;

    @Column(
            name = "actor_ref",
            nullable = false,
            updatable = false,
            length = 160
    )
    private String actorRef;

    @Column(
            name = "route",
            nullable = false,
            updatable = false,
            length = 80
    )
    private String route;

    @Column(
            name = "key_digest",
            nullable = false,
            updatable = false,
            columnDefinition = "bytea"
    )
    private byte[] keyDigest;

    @Column(
            name = "body_digest",
            nullable = false,
            updatable = false,
            columnDefinition = "bytea"
    )
    private byte[] bodyDigest;

    @Column(
            name = "result_ref",
            nullable = false,
            updatable = false,
            length = 160
    )
    private String resultRef;

    @Column(
            name = "response_status",
            nullable = false,
            updatable = false
    )
    private int responseStatus;

    @Column(
            name = "created_at",
            nullable = false,
            updatable = false
    )
    private Instant createdAt;

    /**
     * Required by JPA for entity materialization.
     */
    protected CommandReceipt() {
    }

    /**
     * Constructs a validated successful command receipt.
     *
     * Defensive copies prevent callers from modifying
     * the stored digest arrays after construction.
     */
    private CommandReceipt(
            UUID id,
            CommandScope scope,
            byte[] keyDigest,
            byte[] bodyDigest,
            String resultRef,
            int responseStatus,
            Instant createdAt
    ) {

        this.id = Objects.requireNonNull(
                id, "Receipt ID is required"
        );

        Objects.requireNonNull(
                scope, "Command scope is required"
        );

        this.bankId = scope.bankId();
        this.companyId = scope.companyId();
        this.actorRef = scope.actorRef();
        this.route = scope.route();

        this.keyDigest = copyDigest(keyDigest);
        this.bodyDigest = copyDigest(bodyDigest);

        this.resultRef = validateResultRef(resultRef);

        // Only successful HTTP outcomes may create receipts.
        if (responseStatus < 200 || responseStatus > 299) {

            throw new IllegalArgumentException(
                    "Receipt requires a successful response status"
            );
        }

        this.responseStatus = responseStatus;

        this.createdAt = Objects.requireNonNull(
                createdAt, "Receipt timestamp is required"
        );
    }

    /**
     * Creates a receipt for a successfully executed command.
     *
     * The application service must persist this receipt in
     * the same transaction as the business mutation and
     * its mandatory success audit record.
     *
     * @param id generated receipt identifier
     * @param scope authorized command scope
     * @param keyDigest SHA-256 idempotency key digest
     * @param bodyDigest SHA-256 canonical request digest
     * @param resultRef original successful resource reference
     * @param responseStatus original successful HTTP status
     * @param createdAt trusted server timestamp
     * @return validated command receipt
     */
    public static CommandReceipt success(
            UUID id,
            CommandScope scope,
            byte[] keyDigest,
            byte[] bodyDigest,
            String resultRef,
            int responseStatus,
            Instant createdAt
    ) {

        return new CommandReceipt(
                id,
                scope,
                keyDigest,
                bodyDigest,
                resultRef,
                responseStatus,
                createdAt
        );
    }

    /**
     * Determines whether the supplied canonical command
     * digest matches the original successful command.
     *
     * @param candidateDigest canonical request digest
     * @return true when both digests match
     */
    public boolean matchesBody(byte[] candidateDigest) {

        return candidateDigest != null
                && candidateDigest.length == DIGEST_LENGTH
                && MessageDigest.isEqual(
                bodyDigest,
                candidateDigest
        );
    }

    /**
     * Calculates the end of the receipt replay window.
     *
     * @return creation timestamp plus 24 hours
     */
    public Instant getExpiresAt() {

        return createdAt.plus(RECEIPT_WINDOW);
    }

    /**
     * Determines whether the replay window has expired.
     *
     * A receipt is expired at the exact 24-hour boundary.
     *
     * @param now trusted server timestamp
     * @return true if the receipt is outside its replay window
     */
    public boolean isExpiredAt(Instant now) {

        Objects.requireNonNull(
                now, "Current timestamp is required"
        );

        return !now.isBefore(getExpiresAt());
    }

    /**
     * Validates and defensively copies a SHA-256 digest.
     *
     * @param digest binary digest
     * @return independent 32-byte digest
     */
    private static byte[] copyDigest(byte[] digest) {

        if (digest == null
                || digest.length != DIGEST_LENGTH) {

            throw new IllegalArgumentException(
                    "A 32-byte command digest is required"
            );
        }

        return digest.clone();
    }

    /**
     * Validates the retained successful result reference.
     *
     * @param resultRef resource reference
     * @return validated reference
     */
    private static String validateResultRef(
            String resultRef
    ) {

        if (resultRef == null
                || resultRef.isBlank()
                || resultRef.indexOf('\0') >= 0
                || resultRef.codePointCount(
                0, resultRef.length()
        ) > 160) {

            throw new IllegalArgumentException(
                    "Command result reference is invalid"
            );
        }

        return resultRef;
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

    public String getActorRef() {
        return actorRef;
    }

    public String getRoute() {
        return route;
    }

    public byte[] getKeyDigest() {
        return keyDigest.clone();
    }

    public byte[] getBodyDigest() {
        return bodyDigest.clone();
    }

    public String getResultRef() {
        return resultRef;
    }

    public int getResponseStatus() {
        return responseStatus;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}