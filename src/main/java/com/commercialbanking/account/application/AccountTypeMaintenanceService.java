package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.AccountType;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.domain.policy.AccountProductPolicy;
import com.commercialbanking.account.infrastructure.persistence.AccountTypeRepository;
import com.commercialbanking.account.web.dto.AccountTypeUpdateRequest;
import com.commercialbanking.account.web.dto.AccountTypeResponse;

import com.commercialbanking.audit.api.AccountTypeMaintainedAudit;
import com.commercialbanking.audit.api.AccountTypeMaintainedAudit.ProductState;
import com.commercialbanking.audit.api.AuditPort;

import com.commercialbanking.bank.application.BankActor;
import com.commercialbanking.bank.application.BankActorWriteAuthority;
import com.commercialbanking.bank.application.BankScopePolicy;

import org.hibernate.exception.ConstraintViolationException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Application service responsible for bank-owned account
 * product metadata maintenance and retirement.
 *
 * Preserves product identity, existing account relationships,
 * optimistic concurrency and mandatory audit evidence.
 *
 * Related requirements:
 * FR-002, FR-006, FR-036, FR-037 and FR-038.
 */
@Service
public class AccountTypeMaintenanceService {

    private static final Logger log =
            LoggerFactory.getLogger(
                    AccountTypeMaintenanceService.class
            );

    private final AccountTypeRepository repository;
    private final BankScopePolicy bankScopePolicy;
    private final BankActorWriteAuthority writeAuthority;
    private final AccountProductPolicy productPolicy;
    private final AuditPort auditPort;

    /**
     * Creates the account product maintenance use case.
     */
    public AccountTypeMaintenanceService(
            AccountTypeRepository repository,
            BankScopePolicy bankScopePolicy,
            BankActorWriteAuthority writeAuthority,
            AccountProductPolicy productPolicy,
            AuditPort auditPort
    ) {

        this.repository = repository;
        this.bankScopePolicy = bankScopePolicy;
        this.writeAuthority = writeAuthority;
        this.productPolicy = productPolicy;
        this.auditPort = auditPort;
    }

    /**
     * Updates account product metadata or retires an
     * existing product within the authenticated bank.
     *
     * Product mutation and success audit must commit
     * together in the same business transaction.
     *
     * @param productId target product identity
     * @param request requested maintenance attributes
     * @param expectedVersion current client resource version
     * @param correlationId server-validated correlation ID
     * @return updated persisted product representation
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AccountTypeResponse maintainAccountType(
            UUID productId,
            AccountTypeUpdateRequest request,
            Long expectedVersion,
            UUID correlationId
    ) {

        // Bank ownership must originate from the authenticated
        // administrator, never from client-supplied tenant data.
        BankActor actor = bankScopePolicy.resolveActor();

        Objects.requireNonNull(
                productId,
                "Product ID is required"
        );

        Objects.requireNonNull(
                correlationId,
                "Correlation ID is required"
        );

        Objects.requireNonNull(
                request,
                "Product maintenance request is required"
        );

        String requestedName = normalizeDisplayName(
                request.displayName()
        );

        String reason = validateText(
                request.reason(),
                240,
                "Maintenance reason"
        );

        AccountTypeStatus requestedStatus =
                request.status();

        // PATCH must contain at least one maintainable field.
        if (requestedName == null
                && requestedStatus == null) {

            throw new IllegalArgumentException(
                    "At least one maintenance field is required"
            );
        }

        // Protect current local administrator authority
        // until the enclosing write transaction completes.
        writeAuthority.requireCurrentAuthority(actor);

        // Never retrieve a product using its ID alone.
        AccountType product = repository
                .findByIdAndBankId(
                        productId,
                        actor.bankId()
                )
                .orElseThrow(() ->
                        new AccountTypeNotFoundException(
                                "Account product not found"
                        )
                );

        // Validate the current persisted version and
        // permitted lifecycle transition before mutation.
        productPolicy.validateMaintenance(
                product,
                requestedStatus,
                expectedVersion
        );

        boolean nameChanged =
                requestedName != null
                        && !requestedName.equals(
                        product.getDisplayName()
                );

        boolean statusChanged =
                requestedStatus != null
                        && requestedStatus != product.getStatus();

        // Do not generate a new version or successful
        // mutation audit when business state is unchanged.
        if (!nameChanged && !statusChanged) {

            throw new IllegalArgumentException(
                    "No product changes requested"
            );
        }

        if (nameChanged) {

            validateDisplayNameAvailability(
                    actor.bankId(),
                    productId,
                    requestedName
            );
        }

        // Capture an immutable snapshot before changing
        // the managed Hibernate entity.
        ProductState before = snapshot(product);

        Instant now = Instant.now();

        if (nameChanged) {

            product.rename(
                    requestedName,
                    expectedVersion,
                    now
            );
        }

        if (statusChanged) {

            // AccountProductPolicy permits only the
            // ACTIVE-to-RETIRED status transition.
            product.retire(
                    expectedVersion,
                    now
            );
        }

        // Apply all requested changes before flushing.
        // A combined rename and retirement should advance
        // the optimistic-lock version only once.
        AccountType savedProduct =
                persistChanges(product);

        ProductState after = snapshot(savedProduct);

        AccountTypeMaintainedAudit event =
                new AccountTypeMaintainedAudit(
                        actor.bankId(),
                        actor.actorRef(),
                        savedProduct.getId(),
                        correlationId,
                        Instant.now(),
                        reason,
                        before,
                        after
                );

        // A mandatory audit failure must roll back both
        // the product changes and the incremented version.
        auditPort.appendProductMaintenanceSuccess(event);

        log.debug(
                "Product maintenance and success audit "
                        + "written into current transaction"
        );

        return AccountTypeResponse.from(savedProduct);
    }

    /**
     * Verifies that the requested display name is not
     * assigned to another product in the same bank.
     */
    private void validateDisplayNameAvailability(
            UUID bankId,
            UUID productId,
            String displayName
    ) {

        if (repository
                .existsByNormalizedDisplayNameExcludingId(
                        bankId,
                        displayName,
                        productId
                )) {

            throw new DuplicateAccountTypeException(
                    "Product display name already exists"
            );
        }
    }

    /**
     * Flushes the product mutation so Hibernate performs
     * optimistic version checking and database constraints
     * are evaluated before the success audit is constructed.
     */
    private AccountType persistChanges(
            AccountType product
    ) {

        try {

            return repository.saveAndFlush(product);

        } catch (DataIntegrityViolationException exception) {

            // The preliminary duplicate query is not sufficient
            // when competing transactions rename products.
            // Translate the known database uniqueness failure.
            Throwable current = exception;

            while (current != null) {

                if (current instanceof
                        ConstraintViolationException violation
                        && "23505".equals(violation.getSQLState())
                        && "uq_account_type_display_name".equals(
                        violation.getConstraintName()
                )) {

                    throw new DuplicateAccountTypeException(
                            "Product display name already exists",
                            exception
                    );
                }

                current = current.getCause();
            }

            // Preserve unrelated database failures.
            throw exception;
        }
    }

    /**
     * Captures the permitted product audit fields
     * independently of the mutable persistence entity.
     */
    private ProductState snapshot(
            AccountType product
    ) {

        Long version = product.getVersion();

        if (version == null || version < 1) {

            throw new IllegalStateException(
                    "Persisted product version is required"
            );
        }

        return new ProductState(
                product.getDisplayName(),
                product.getStatus().name(),
                version
        );
    }

    /**
     * Normalizes an optional product display name using
     * the existing domain normalization convention.
     *
     * Null means the PATCH field was not supplied.
     */
    private String normalizeDisplayName(
            String value
    ) {

        if (value == null) {
            return null;
        }

        return validateText(
                value,
                90,
                "Product display name"
        ).strip();
    }

    /**
     * Validates text at the application boundary as well
     * as the eventual HTTP DTO validation boundary.
     *
     * Rejects malformed Unicode and PostgreSQL-incompatible
     * null characters before database persistence.
     */
    private String validateText(
            String value,
            int maxLength,
            String field
    ) {

        if (value == null
                || value.isBlank()
                || value.length() > maxLength
                || value.indexOf('\0') >= 0
                || !StandardCharsets.UTF_8
                .newEncoder().canEncode(value)) {

            throw new InvalidAccountTypeCommandException(
                    "Display name is required"
            );
        }

        return value;
    }
}