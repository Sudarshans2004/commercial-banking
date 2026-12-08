package com.commercialbanking.user.application;

import com.commercialbanking.audit.api.AuditPort;
import com.commercialbanking.audit.api.ProfileAudit;

import com.commercialbanking.user.application.port.CompanyUserCreationAuthority;
import com.commercialbanking.user.application.port.CompanyUserCreationAuthority.CreationScope;
import com.commercialbanking.user.application.port.CompanyUserSessionActivity;

import com.commercialbanking.user.persistence.CompanyUserEntity;
import com.commercialbanking.user.persistence.CompanyUserRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProfileServiceTest {

    private static final UUID BANK_ID = UUID.randomUUID();

    private static final UUID COMPANY_ID = UUID.randomUUID();

    private static final UUID MEMBER_ID = UUID.randomUUID();

    private static final UUID CORRELATION_ID = UUID.randomUUID();

    private static final String ACTOR_REF = "test-primary";

    private static final long VERSION = 1L;

    private static final long EPOCH = 1L;

    private static final String FIRST_NAME = "John";

    private static final String LAST_NAME = "Smith";

    private static final String PHONE = "+12025550123";

    private static final String EMAIL = "john@example.test";

    private static final String USERNAME = "john.smith";


    private CompanyUserCreationAuthority authority;

    private CompanyUserRepository users;

    private CompanyUserSessionActivity activity;

    private AuditPort audit;

    private EntityManager em;

    private ProfileService service;

    private CompanyUserEntity member;


    @BeforeEach
    void setup() {

        // Mock external dependencies so that the service
        // can be tested without PostgreSQL or Redis.
        authority = mock(CompanyUserCreationAuthority.class);
        users = mock(CompanyUserRepository.class);
        activity = mock(CompanyUserSessionActivity.class);
        audit = mock(AuditPort.class);
        em = mock(EntityManager.class);

        service = new ProfileService(
                authority,
                users,
                activity,
                audit,
                em
        );

        // Use a real entity to verify that only permitted
        // fields are modified by the application service.
        member = createMember();

        // Simulate an authorized company administrator.
        when(authority.requireCreationScope())
                .thenReturn(new CreationScope(
                        BANK_ID,
                        COMPANY_ID,
                        ACTOR_REF
                ));

        // Only a tenant-scoped lookup can retrieve this member.
        when(users.findByIdAndCompanyId(
                MEMBER_ID,
                COMPANY_ID
        )).thenReturn(Optional.of(member));
    }


    /**
     * Creates an isolated entity fixture.
     *
     * Reflection is used only in test code because the
     * production entity intentionally avoids public setters.
     */
    private CompanyUserEntity createMember() {

        CompanyUserEntity entity = new TestMember();

        ReflectionTestUtils.setField(
                entity, "id", MEMBER_ID);

        ReflectionTestUtils.setField(
                entity, "companyId", COMPANY_ID);

        ReflectionTestUtils.setField(
                entity, "firstName", FIRST_NAME);

        ReflectionTestUtils.setField(
                entity, "lastName", LAST_NAME);

        ReflectionTestUtils.setField(
                entity, "phone", PHONE);

        ReflectionTestUtils.setField(
                entity, "username", USERNAME);

        ReflectionTestUtils.setField(
                entity, "email", EMAIL);

        ReflectionTestUtils.setField(
                entity, "status", "ACTIVE");

        ReflectionTestUtils.setField(
                entity, "version", VERSION);

        ReflectionTestUtils.setField(
                entity, "epoch", EPOCH);

        ReflectionTestUtils.setField(
                entity, "mfaStatus", "ENROLLED");

        ReflectionTestUtils.setField(
                entity, "updatedAt", Instant.EPOCH);

        return entity;
    }


    // The entity has a protected constructor for JPA.
    // This test-only subclass allows isolated construction.
    private static final class TestMember
            extends CompanyUserEntity {
    }


    /**
     * Simulates Hibernate successfully flushing a
     * versioned entity update.
     *
     * Actual Hibernate version increments will be
     * verified in PostgreSQL integration tests.
     */
    private void simulateSuccessfulFlush() {

        doAnswer(invocation -> {

            ReflectionTestUtils.setField(
                    member,
                    "version",
                    VERSION + 1
            );

            return null;

        }).when(em).flush();
    }


    private List<String> validTags() {

        return List.of(
                ProfilePatch.tag(MEMBER_ID, VERSION)
        );
    }


    private CompanyUserSummary update(String body) {

        return service.update(
                MEMBER_ID,
                validTags(),
                body,
                CORRELATION_ID
        );
    }


    @Test
    void shouldUpdateFirstNameAndAppendAudit() {

        simulateSuccessfulFlush();

        CompanyUserSummary result = update(
                "{\"firstName\":\"James\"}"
        );

        // Verify the updated response.
        assertEquals("James", result.firstName());
        assertEquals(VERSION + 1, result.version());

        // Omitted profile fields must be preserved.
        assertEquals(LAST_NAME, member.getLastName());
        assertEquals(PHONE, member.getPhone());

        // Identity and lifecycle information must not change.
        assertEquals(USERNAME, member.getUsername());
        assertEquals(EMAIL, member.getEmail());
        assertEquals("ACTIVE", member.getStatus());
        assertEquals(EPOCH, member.getEpoch());

        assertTrue(
                member.getUpdatedAt().isAfter(Instant.EPOCH)
        );

        // Capture the actual audit event generated by the service.
        ArgumentCaptor<ProfileAudit> captor =
                ArgumentCaptor.forClass(ProfileAudit.class);

        // The update must be flushed before successful
        // audit evidence and session activity are recorded.
        var order = inOrder(em, audit, activity);

        order.verify(em).flush();

        order.verify(audit)
                .appendProfileSuccess(captor.capture());

        order.verify(activity)
                .recordCreationActivity();

        ProfileAudit event = captor.getValue();

        // Verify audit tenant, actor and target information.
        assertEquals(BANK_ID, event.bank());
        assertEquals(COMPANY_ID, event.company());
        assertEquals(ACTOR_REF, event.actor());
        assertEquals(MEMBER_ID, event.member());
        assertEquals(CORRELATION_ID, event.correlation());

        // Audit evidence must describe the version transition.
        assertEquals(VERSION, event.previous());
        assertEquals(VERSION + 1, event.current());
        assertEquals(member.getUpdatedAt(), event.at());

        // Only the actually modified field is marked.
        assertTrue(event.first());
        assertFalse(event.last());
        assertFalse(event.phone());

        // Verify that the lookup was restricted to the company.
        verify(users).findByIdAndCompanyId(
                MEMBER_ID,
                COMPANY_ID
        );
    }


    @Test
    void shouldUpdatePhoneWithoutChangingOtherFields() {

        simulateSuccessfulFlush();

        update("""
                {
                    "phone": "+442079460123"
                }
                """);

        assertEquals("+442079460123", member.getPhone());

        assertEquals(FIRST_NAME, member.getFirstName());
        assertEquals(LAST_NAME, member.getLastName());
        assertEquals(EPOCH, member.getEpoch());

        ArgumentCaptor<ProfileAudit> captor =
                ArgumentCaptor.forClass(ProfileAudit.class);

        verify(audit)
                .appendProfileSuccess(captor.capture());

        ProfileAudit event = captor.getValue();

        assertFalse(event.first());
        assertFalse(event.last());
        assertTrue(event.phone());

        verify(activity).recordCreationActivity();
    }


    @Test
    void shouldAllowInvitedMemberProfileUpdate() {

        ReflectionTestUtils.setField(
                member, "status", "INVITED");

        simulateSuccessfulFlush();

        update("{\"lastName\":\"Williams\"}");

        // Editing an invited member must not activate them.
        assertEquals("Williams", member.getLastName());
        assertEquals("INVITED", member.getStatus());
        assertEquals(EPOCH, member.getEpoch());

        verify(audit).appendProfileSuccess(any());
        verify(activity).recordCreationActivity();
    }


    @Test
    void shouldRejectUnauthorizedAdministrator() {

        when(authority.requireCreationScope())
                .thenThrow(new AccessDeniedException(
                        "Administrator authority required"
                ));

        assertThrows(
                AccessDeniedException.class,
                () -> update("{\"firstName\":\"James\"}")
        );

        // Authorization failure must prevent all
        // target user lookups and business modifications.
        verifyNoInteractions(users, em, audit, activity);
    }


    @Test
    void shouldRejectMissingOrForeignTenantMember() {

        // A member outside the authorized company is
        // indistinguishable from a nonexistent member.
        when(users.findByIdAndCompanyId(
                MEMBER_ID,
                COMPANY_ID
        )).thenReturn(Optional.empty());

        MemberCommandException exception = assertThrows(
                MemberCommandException.class,
                () -> update("{\"firstName\":\"James\"}")
        );

        assertEquals(404, exception.getStatus());

        verify(users).findByIdAndCompanyId(
                MEMBER_ID,
                COMPANY_ID
        );

        verifyNoMoreInteractions(users);

        verifyNoInteractions(em, audit, activity);
    }


    @Test
    void shouldRejectMissingIfMatch() {

        MemberCommandException exception = assertThrows(
                MemberCommandException.class,

                () -> service.update(
                        MEMBER_ID,
                        List.of(),
                        "{\"firstName\":\"James\"}",
                        CORRELATION_ID
                )
        );

        assertEquals(428, exception.getStatus());

        assertEquals(FIRST_NAME, member.getFirstName());

        verifyNoInteractions(em, audit, activity);
    }


    @Test
    void shouldRejectStaleVersion() {

        // Simulate a member already modified by
        // another successful transaction.
        ReflectionTestUtils.setField(
                member, "version", 2L);

        MemberCommandException exception = assertThrows(
                MemberCommandException.class,
                () -> update("{\"firstName\":\"James\"}")
        );

        assertEquals(412, exception.getStatus());

        // Existing profile information must be preserved.
        assertEquals(FIRST_NAME, member.getFirstName());

        verifyNoInteractions(em, audit, activity);
    }


    @Test
    void shouldRejectProtectedFieldModification() {

        assertThrows(
                AccessDeniedException.class,
                () -> update("""
                        {
                            "firstName": "James",
                            "status": "SUSPENDED"
                        }
                        """)
        );

        // A mixed request must not partially modify
        // the entity before protected fields are rejected.
        assertEquals(FIRST_NAME, member.getFirstName());
        assertEquals("ACTIVE", member.getStatus());

        verifyNoInteractions(em, audit, activity);
    }


    @Test
    void shouldRejectInvalidProfileValues() {

        MemberCommandException exception = assertThrows(
                MemberCommandException.class,
                () -> update("{\"phone\":\"12345\"}")
        );

        assertEquals(422, exception.getStatus());

        assertEquals(PHONE, member.getPhone());

        verifyNoInteractions(em, audit, activity);
    }


    @Test
    void shouldRejectRestrictedLifecycleStates() {

        for (String status : List.of(
                "SUSPENDED",
                "DEACTIVATED"
        )) {

            ReflectionTestUtils.setField(
                    member, "status", status);

            MemberCommandException exception = assertThrows(
                    MemberCommandException.class,
                    () -> update("{\"firstName\":\"James\"}")
            );

            assertEquals(409, exception.getStatus(), status);

            assertEquals(FIRST_NAME, member.getFirstName());

            assertEquals(status, member.getStatus());
        }

        verifyNoInteractions(em, audit, activity);
    }


    @Test
    void shouldRejectNoOpProfileUpdate() {

        // Sending the existing profile value must not
        // generate a database write or success audit.
        MemberCommandException exception = assertThrows(
                MemberCommandException.class,
                () -> update("{\"firstName\":\"John\"}")
        );

        assertEquals(422, exception.getStatus());

        assertEquals(VERSION, member.getVersion());

        assertEquals(Instant.EPOCH, member.getUpdatedAt());

        verifyNoInteractions(em, audit, activity);
    }


    @Test
    void shouldRejectConcurrentModificationDuringFlush() {

        // Simulate Hibernate detecting a stale version
        // when another transaction wins the update race.
        doThrow(new OptimisticLockException(
                "Concurrent member modification"
        )).when(em).flush();

        MemberCommandException exception = assertThrows(
                MemberCommandException.class,
                () -> update("{\"firstName\":\"James\"}")
        );

        assertEquals(412, exception.getStatus());

        verify(em).flush();

        // A failed database update must never produce
        // successful audit evidence or session activity.
        verifyNoInteractions(audit, activity);
    }


    @Test
    void shouldPropagateAuditFailure() {

        simulateSuccessfulFlush();

        IllegalStateException auditFailure =
                new IllegalStateException(
                        "Audit persistence unavailable"
                );

        doThrow(auditFailure)
                .when(audit)
                .appendProfileSuccess(any());

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> update("{\"firstName\":\"James\"}")
        );

        // The service must not swallow the audit exception.
        // Spring can then roll back the database transaction.
        assertSame(auditFailure, exception);

        verify(em).flush();

        verify(audit).appendProfileSuccess(any());

        verifyNoInteractions(activity);
    }


    @Test
    void shouldPropagateSessionActivityFailure() {

        simulateSuccessfulFlush();

        AccessDeniedException sessionFailure =
                new AccessDeniedException(
                        "Session is no longer valid"
                );

        doThrow(sessionFailure)
                .when(activity)
                .recordCreationActivity();

        AccessDeniedException exception = assertThrows(
                AccessDeniedException.class,
                () -> update("{\"firstName\":\"James\"}")
        );

        // Session rejection must propagate instead of
        // returning a successful profile response.
        assertSame(sessionFailure, exception);

        var order = inOrder(em, audit, activity);

        order.verify(em).flush();

        order.verify(audit).appendProfileSuccess(any());

        order.verify(activity).recordCreationActivity();
    }
}