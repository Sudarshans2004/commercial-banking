package com.commercialbanking.user.application;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.ProfileAudit;
import com.commercialbanking.user.application.port.CompanyUserCreationAuthority;
import com.commercialbanking.user.application.port.CompanyUserSessionActivity;
import com.commercialbanking.user.persistence.CompanyUserRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Application service responsible for authorized
 * company user contact profile maintenance.
 *
 * Profile maintenance must not modify identity,
 * lifecycle status, permissions or session epoch.
 */
@Service
public class ProfileService {

    // Only these lifecycle states currently permit profile editing.
    private static final Set<String> EDITABLE_STATUSES =
            Set.of("ACTIVE", "INVITED");

    private final CompanyUserCreationAuthority authority;
    private final CompanyUserRepository users;
    private final CompanyUserSessionActivity activity;
    private final AuditPort audit;
    private final EntityManager em;

    // Constructor injection makes dependencies explicit
    // and supports isolated unit testing with Mockito.
    public ProfileService(
            CompanyUserCreationAuthority authority,
            CompanyUserRepository users,
            CompanyUserSessionActivity activity,
            AuditPort audit,
            EntityManager em
    ) {
        this.authority = authority;
        this.users = users;
        this.activity = activity;
        this.audit = audit;
        this.em = em;
    }

    /**
     * Updates the permitted contact fields of a company user.
     *
     * Profile changes and successful audit evidence must
     * commit or roll back together.
     *
     * @param id target company user identifier
     * @param tags supplied If-Match header values
     * @param body raw JSON profile update request
     * @param correlation trusted request correlation identifier
     * @return updated company user summary
     */
    @Transactional
    public CompanyUserSummary update(
            UUID id,
            List<String> tags,
            String body,
            UUID correlation
    ) {

        // STEP 1: Verify administrator authority.
        //
        // Reuse the existing D2.2 authorization mechanism.
        // It validates the active company, current administrator
        // membership and protected primary role binding.
        var scope = authority.requireCreationScope();


        // STEP 2: Retrieve the target user within the
        // authenticated administrator's company.
        //
        // Never perform an unrestricted user lookup.
        // Missing and foreign-tenant users both return 404.
        var user = users.findByIdAndCompanyId(
                id,
                scope.companyId()
        ).orElseThrow(MemberCommandException::notFound);


        // STEP 3: Capture the current entity version
        // and validate the concurrency precondition.
        //
        // The administrator must supply the ETag obtained
        // from the latest member detail response.
        long previousVersion = user.getVersion();

        ProfilePatch.check(
                tags,
                id,
                previousVersion
        );


        // STEP 4: Parse and validate the requested fields.
        //
        // Only firstName, lastName and phone are permitted.
        // Protected identity and authorization fields
        // cannot be modified through this operation.
        var patch = ProfilePatch.parse(body);


        // STEP 5: Verify lifecycle eligibility.
        //
        // ACTIVE and INVITED members can currently be edited.
        // Other lifecycle states are rejected.
        if (!EDITABLE_STATUSES.contains(user.getStatus())) {

            throw new MemberCommandException(
                    409,
                    "STATE_CONFLICT",
                    "Member state does not allow profile editing."
            );
        }


        // STEP 6: Resolve omitted fields.
        //
        // A null value in ProfilePatch represents an omitted
        // JSON property, not a request to clear the field.
        String firstName = patch.firstName() == null
                ? user.getFirstName()
                : patch.firstName();

        String lastName = patch.lastName() == null
                ? user.getLastName()
                : patch.lastName();

        String phone = patch.phone() == null
                ? user.getPhone()
                : patch.phone();


        // STEP 7: Detect actual profile modifications.
        //
        // Objects.equals safely compares nullable values,
        // particularly the optional phone number.
        boolean firstNameChanged = !Objects.equals(
                firstName,
                user.getFirstName()
        );

        boolean lastNameChanged = !Objects.equals(
                lastName,
                user.getLastName()
        );

        boolean phoneChanged = !Objects.equals(
                phone,
                user.getPhone()
        );


        // Reject no-op requests to avoid unnecessary version
        // increments, database updates and audit records.
        if (!firstNameChanged
                && !lastNameChanged
                && !phoneChanged) {

            throw MemberCommandException.invalid();
        }


        // STEP 8: Modify the managed JPA entity.
        //
        // Use a server-generated timestamp.
        // Identity, lifecycle and epoch remain unchanged.
        Instant now = Instant.now();

        user.editContact(
                firstName,
                lastName,
                phone,
                now
        );


        // STEP 9: Flush the pending entity update.
        //
        // Hibernate performs optimistic version checking
        // and increments the version when the update succeeds.
        //
        // Flush before auditing so that a concurrent update
        // cannot produce incorrect success audit evidence.
        try {

            em.flush();

        } catch (OptimisticLockException
                 | OptimisticLockingFailureException exception) {

            // Another transaction modified the member after
            // the original version was read.
            // The client must reload before retrying.
            throw ProfilePatch.stale();
        }


        // STEP 10: Record successful audit evidence.
        //
        // Capture both versions and actual changed-field flags.
        // Do not include actual contact information.
        //
        // AuditWriter uses Propagation.MANDATORY, ensuring
        // participation in this database transaction.
        audit.appendProfileSuccess(
                new ProfileAudit(
                        scope.bankId(),
                        scope.companyId(),
                        scope.actorRef(),
                        id,
                        correlation,
                        now,
                        previousVersion,
                        user.getVersion(),
                        firstNameChanged,
                        lastNameChanged,
                        phoneChanged
                )
        );


        // STEP 11: Verify and record authenticated session activity.
        //
        // Reuse the existing Redis session activity adapter.
        // If it rejects the session by throwing an exception,
        // the profile update and audit insertion must roll back.
        activity.recordCreationActivity();


        // STEP 12: Return the updated member summary.
        //
        // The controller will generate a fresh ETag
        // using the updated entity version.
        return CompanyUserSummary.from(user);
    }
}
