package com.commercialbanking.security;

import com.commercialbanking.common.web.CorrelationIdFilter;

import com.commercialbanking.user.application.CompanyUserListService;
import com.commercialbanking.user.application.CompanyUserMemberService;
import com.commercialbanking.user.application.CompanyUserSummary;

import com.commercialbanking.user.web.CompanyUserListController;
import com.commercialbanking.user.web.CompanyUserMemberController;
import com.commercialbanking.user.web.CompanyUserListErrors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;

import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.*;

import static org.springframework.security.test.web.servlet.request
        .SecurityMockMvcRequestPostProcessors.jwt;

import static org.springframework.security.test.web.servlet.setup
        .SecurityMockMvcConfigurers.springSecurity;

import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.*;

import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.*;
import com.commercialbanking.user.application.ProfileService;
import com.commercialbanking.user.application.ProfilePatch;
import com.commercialbanking.user.application.MemberCommandException;
import com.commercialbanking.user.web.ProfileController;
import java.nio.charset.StandardCharsets;
import com.commercialbanking.user.application.InvitationService;
import com.commercialbanking.user.domain.InvitationDeliveryState;
import com.commercialbanking.user.domain.InvitationStatus;
import com.commercialbanking.user.persistence.Invitation;
import com.commercialbanking.user.web.InvitationController;

import java.time.Instant;

@SpringJUnitWebConfig(
        CompanyUserEndpointSecurityTest.TestConfiguration.class
)
@TestPropertySource(properties = {

        // Enable D2.3 only inside this test context.
        "app.company.profile-patch-enabled=true",

        "app.identity.bank-staff.issuer-uri=https://identity.example/bank-staff",

        "app.identity.company.issuer-uri=https://identity.example/company",

        "app.identity.audience=commercial-banking-api",

        // Isolate endpoint security from external session infrastructure.
        "app.identity.events.enabled=false"
})
class CompanyUserEndpointSecurityTest {

    private static final String COMPANY_ISSUER =
            "https://identity.example/company";

    private static final String BANK_ISSUER =
            "https://identity.example/bank-staff";

    private static final String USERS_PATH =
            "/api/v1/company/users";

    private static final String MEMBER_ID =
            "550e8400-e29b-41d4-a716-446655440000";

    private static final String DETAIL_PATH =
            USERS_PATH + "/" + MEMBER_ID;
    private static final String INVITATION_PATH =
            DETAIL_PATH + "/invitations";

    private static final String INVITATION_KEY =
            "invitation-command-test";

    private static final String CORRELATION_ID =
            "8c531cbe-a916-4e65-a716-f9ca5a68e816";


    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CompanyUserListService listService;

    @Autowired
    private CompanyUserMemberService memberService;

    @Autowired
    private ProfileService profileService;

    @Autowired
    private InvitationService invitationService;

    private MockMvc mvc;


    @BeforeEach
    void setup() {

        // Spring reuses the application context.
        // Reset mocks to isolate every test execution.
        // Reset all application service mocks between test executions.
        reset(listService, memberService, profileService,invitationService);

        mvc = MockMvcBuilders

                .webAppContextSetup(context)

                // Reuse the actual correlation ID filter.
                .addFilters(new CorrelationIdFilter())

                // Enable the real Spring Security filter chain.
                .apply(springSecurity())

                .build();
    }
    @ParameterizedTest
    @ValueSource(strings = {
            USERS_PATH,
            DETAIL_PATH
    })
    void rejectsUnauthenticatedCompanyRequests(
            String path) throws Exception {

        mvc.perform(get(path)

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        ))

                .andExpect(status().isUnauthorized())

                .andExpect(header().string(
                        "WWW-Authenticate",
                        "Bearer"
                ))

                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        // An unauthenticated request must not reach
        // either application service.
        verifyNoInteractions(listService, memberService);
    }
    @ParameterizedTest
    @ValueSource(strings = {
            USERS_PATH,
            DETAIL_PATH
    })
    void rejectsBankStaffFromCompanyEndpoints(
            String path) throws Exception {

        mvc.perform(get(path)

                        // Simulate an authenticated bank-staff JWT.
                        .with(jwt().jwt(token -> token
                                .issuer(BANK_ISSUER)
                                .subject("bank-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        ))

                .andExpect(status().isForbidden())

                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        // Realm isolation must occur before business execution.
        verifyNoInteractions(listService, memberService);
    }
    @Test
    void permitsCompanyIdentityToReachListService()
            throws Exception {

        // Simulate successful business authorization
        // and an empty authorized company user list.
        when(listService.list(null, null, 25, null))

                .thenReturn(
                        new CompanyUserListService.Result(
                                List.of(),
                                null,
                                25
                        )
                );

        mvc.perform(get(USERS_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        ))

                .andExpect(status().isOk())

                .andExpect(jsonPath("$.data").isArray())

                .andExpect(jsonPath("$.data").isEmpty())

                .andExpect(jsonPath("$.page.pageSize")
                        .value(25))

                .andExpect(jsonPath("$.meta.correlationId")
                        .value(CORRELATION_ID));

        // Confirm the security filter permits the request
        // to reach the actual controller and service boundary.
        verify(listService).list(
                null, null, 25, null
        );

        verifyNoInteractions(memberService);
    }
    @Test
    void permitsCompanyIdentityToReachDetailService()
            throws Exception {

        UUID memberId = UUID.fromString(MEMBER_ID);

        var member = new CompanyUserSummary(
                memberId,
                "Emma",
                "Smith",
                "emma.smith",
                "INVITED",
                1L
        );

        when(memberService.detail(memberId))
                .thenReturn(member);

        mvc.perform(get(DETAIL_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        ))

                .andExpect(status().isOk())

                .andExpect(header().string(
                        "ETag",
                        "\"" + MEMBER_ID + "-v1\""
                ))

                .andExpect(jsonPath("$.data.id")
                        .value(MEMBER_ID))

                .andExpect(jsonPath("$.data.username")
                        .value("emma.smith"))

                .andExpect(jsonPath("$.meta.correlationId")
                        .value(CORRELATION_ID));

        verify(memberService).detail(memberId);

        verifyNoInteractions(listService);
    }
    @ParameterizedTest
    @ValueSource(strings = {
            USERS_PATH,
            DETAIL_PATH
    })
    void rejectsCompanyIdentityWithoutAdministratorAuthority(
            String path) throws Exception {

        // Simulate rejection by the existing database-backed
        // administrator authorization logic.
        when(listService.list(null, null, 25, null))

                .thenThrow(new AccessDeniedException(
                        "Company administrator authority is required"
                ));

        when(memberService.detail(
                UUID.fromString(MEMBER_ID)))

                .thenThrow(new AccessDeniedException(
                        "Company administrator authority is required"
                ));

        mvc.perform(get(path)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("ordinary-company-user")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        ))

                .andExpect(status().isForbidden())

                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        // Confirm that the request reached the business
        // authorization boundary and was rejected there.
        if (USERS_PATH.equals(path)) {

            verify(listService).list(null, null, 25, null);

            verifyNoInteractions(memberService);

        } else {

            verify(memberService).detail(
                    UUID.fromString(MEMBER_ID)
            );

            verifyNoInteractions(listService);
        }
    }
    @Test
    void permitsCompanyIdentityToReachCreationService()
            throws Exception {

        var member = new CompanyUserSummary(
                UUID.fromString(MEMBER_ID),
                "Emma",
                "Smith",
                "emma.smith",
                "INVITED",
                1L
        );

        // Simulate successful database-backed business
        // authorization and member creation.
        when(memberService.create(
                any(),
                eq("security-test-create"),
                eq(UUID.fromString(CORRELATION_ID))
        )).thenReturn(member);

        mvc.perform(post(USERS_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header(
                                "Idempotency-Key",
                                "security-test-create"
                        )

                        .contentType("application/json")

                        .content("""
                            {
                                "firstName": "Emma",
                                "lastName": "Smith",
                                "username": "emma.smith",
                                "email": "emma@example.test"
                            }
                            """))

                .andExpect(status().isCreated())

                .andExpect(header().string(
                        "Location",
                        DETAIL_PATH
                ))

                .andExpect(header().string(
                        "ETag",
                        "\"" + MEMBER_ID + "-v1\""
                ))

                .andExpect(jsonPath("$.data.id")
                        .value(MEMBER_ID))

                .andExpect(jsonPath("$.data.status")
                        .value("INVITED"))

                .andExpect(jsonPath("$.meta.correlationId")
                        .value(CORRELATION_ID));

        // Verify that the secured endpoint reaches the
        // application service with the correct command metadata.
        verify(memberService).create(
                any(),
                eq("security-test-create"),
                eq(UUID.fromString(CORRELATION_ID))
        );

        verifyNoInteractions(listService);
    }
    @Test
    void rejectsUnauthenticatedMemberCreation()
            throws Exception {

        mvc.perform(post(USERS_PATH)

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header(
                                "Idempotency-Key",
                                "security-test-create"
                        )

                        .contentType("application/json")

                        .content("""
                            {
                                "firstName": "Emma",
                                "lastName": "Smith",
                                "username": "emma.smith",
                                "email": "emma@example.test"
                            }
                            """))

                .andExpect(status().isUnauthorized())

                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"));

        // Authentication must fail before business execution.
        verifyNoInteractions(listService, memberService);
    }
    @Test
    void rejectsBankStaffFromMemberCreation()
            throws Exception {

        mvc.perform(post(USERS_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(BANK_ISSUER)
                                .subject("bank-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header(
                                "Idempotency-Key",
                                "security-test-create"
                        )

                        .contentType("application/json")

                        .content("""
                            {
                                "firstName": "Emma",
                                "lastName": "Smith",
                                "username": "emma.smith",
                                "email": "emma@example.test"
                            }
                            """))

                .andExpect(status().isForbidden())

                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"));

        // Bank identities must not reach the User module's
        // company administrator creation operation.
        verifyNoInteractions(listService, memberService);
    }
    @Test
    void rejectsCreationWithoutAdministratorAuthority()
            throws Exception {

        // Simulate rejection by the database-backed
        // company administrator authorization layer.
        when(memberService.create(
                any(),
                anyString(),
                any(UUID.class)
        )).thenThrow(new AccessDeniedException(
                "Company administrator authority is required"
        ));

        mvc.perform(post(USERS_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("ordinary-company-user")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header(
                                "Idempotency-Key",
                                "security-test-create"
                        )

                        .contentType("application/json")

                        .content("""
                            {
                                "firstName": "Emma",
                                "lastName": "Smith",
                                "username": "emma.smith",
                                "email": "emma@example.test"
                            }
                            """))

                .andExpect(status().isForbidden())

                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"));

        // Realm authorization allows access to the service,
        // but business authorization rejects the operation.
        verify(memberService).create(
                any(),
                eq("security-test-create"),
                eq(UUID.fromString(CORRELATION_ID))
        );

        verifyNoInteractions(listService);
    }
    @Test
    void rejectsUnauthenticatedProfileUpdate()
            throws Exception {

        mvc.perform(patch(DETAIL_PATH)

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .contentType("application/json")

                        .content("{\"firstName\":\"Ada\"}"))

                .andExpect(status().isUnauthorized())

                .andExpect(header().string(
                        "WWW-Authenticate",
                        "Bearer"
                ))

                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        // Authentication must fail before any business execution.
        verifyNoInteractions(
                listService,
                memberService,
                profileService
        );
    }
    @Test
    void rejectsBankStaffFromProfileUpdate()
            throws Exception {

        mvc.perform(patch(DETAIL_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(BANK_ISSUER)
                                .subject("bank-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .contentType("application/json")

                        .content("{\"firstName\":\"Ada\"}"))

                .andExpect(status().isForbidden())

                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        // Bank realm identities must not reach the
        // company profile maintenance service.
        verifyNoInteractions(
                listService,
                memberService,
                profileService
        );
    }
    @Test
    void permitsCompanyIdentityToUpdateProfile()
            throws Exception {

        UUID memberId = UUID.fromString(MEMBER_ID);

        UUID correlationId = UUID.fromString(CORRELATION_ID);

        String previousTag = ProfilePatch.tag(memberId, 1L);

        String updatedTag = ProfilePatch.tag(memberId, 2L);

        String body = """
            {
                "firstName": "Ada"
            }
            """;

        // Simulate a successful transactional profile update.
        var updatedMember = new CompanyUserSummary(
                memberId,
                "Ada",
                "Smith",
                "emma.smith",
                "ACTIVE",
                2L
        );

        when(profileService.update(
                memberId,
                List.of(previousTag),
                body,
                correlationId
        )).thenReturn(updatedMember);

        mvc.perform(patch(DETAIL_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header("If-Match", previousTag)

                        .contentType("application/json")

                        .content(body))

                .andExpect(status().isOk())

                // The response must contain the updated version's ETag.
                .andExpect(header().string(
                        "ETag",
                        updatedTag
                ))

                .andExpect(jsonPath("$.data.id")
                        .value(MEMBER_ID))

                .andExpect(jsonPath("$.data.firstName")
                        .value("Ada"))

                .andExpect(jsonPath("$.data.lastName")
                        .value("Smith"))

                .andExpect(jsonPath("$.data.version")
                        .value(2))

                .andExpect(jsonPath("$.meta.correlationId")
                        .value(CORRELATION_ID));

        // Verify that the controller forwarded all request
        // information correctly to the application service.
        verify(profileService).update(
                memberId,
                List.of(previousTag),
                body,
                correlationId
        );

        verifyNoInteractions(listService, memberService);
    }
    @Test
    void rejectsProfileUpdateWithoutAdministratorAuthority()
            throws Exception {

        UUID memberId = UUID.fromString(MEMBER_ID);

        String tag = ProfilePatch.tag(memberId, 1L);

        String body = "{\"firstName\":\"Ada\"}";

        // Simulate rejection by the database-backed
        // Company Admin authorization mechanism.
        when(profileService.update(
                any(),
                any(),
                any(),
                any()
        )).thenThrow(new AccessDeniedException(
                "Company administrator authority is required"
        ));

        mvc.perform(patch(DETAIL_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("ordinary-company-user")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header("If-Match", tag)

                        .contentType("application/json")

                        .content(body))

                .andExpect(status().isForbidden())

                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"));

        // Authentication and realm validation alone must
        // not grant administrator authority.
        verify(profileService).update(
                memberId,
                List.of(tag),
                body,
                UUID.fromString(CORRELATION_ID)
        );

        verifyNoInteractions(listService, memberService);
    }
    @Test
    void returns428WhenIfMatchIsMissing()
            throws Exception {

        UUID memberId = UUID.fromString(MEMBER_ID);

        String body = "{\"firstName\":\"Ada\"}";

        // Delegate the precondition check to the real validator
        // without executing database-dependent service logic.
        when(profileService.update(
                any(),
                any(),
                any(),
                any()
        )).thenAnswer(invocation -> {

            ProfilePatch.check(
                    invocation.getArgument(1),
                    invocation.getArgument(0),
                    1L
            );

            throw new AssertionError(
                    "Missing If-Match should have been rejected"
            );
        });

        mvc.perform(patch(DETAIL_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .contentType("application/json")

                        .content(body))

                .andExpect(status().is(428))

                .andExpect(jsonPath("$.error.code")
                        .value("PRECONDITION_REQUIRED"))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        // Missing headers must reach the service as an empty list.
        verify(profileService).update(
                memberId,
                List.of(),
                body,
                UUID.fromString(CORRELATION_ID)
        );
    }
    @Test
    void returns412WhenIfMatchIsStale()
            throws Exception {

        UUID memberId = UUID.fromString(MEMBER_ID);

        String staleTag = ProfilePatch.tag(memberId, 1L);

        String body = "{\"firstName\":\"Ada\"}";

        // Simulate a stale concurrency precondition.
        when(profileService.update(
                any(),
                any(),
                any(),
                any()
        )).thenThrow(ProfilePatch.stale());

        mvc.perform(patch(DETAIL_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header("If-Match", staleTag)

                        .contentType("application/json")

                        .content(body))

                .andExpect(status().isPreconditionFailed())

                .andExpect(jsonPath("$.error.code")
                        .value("PRECONDITION_FAILED"))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        verify(profileService).update(
                memberId,
                List.of(staleTag),
                body,
                UUID.fromString(CORRELATION_ID)
        );
    }
    @ParameterizedTest
    @ValueSource(ints = {
            400,
            404,
            409,
            422
    })
    void mapsProfileBusinessExceptions(int httpStatus)
            throws Exception {

        UUID memberId = UUID.fromString(MEMBER_ID);

        String tag = ProfilePatch.tag(memberId, 1L);

        // Use the existing business exceptions where available.
        MemberCommandException failure = switch (httpStatus) {

            case 400 -> new MemberCommandException(
                    400,
                    "REQUEST_MALFORMED",
                    "Invalid profile request."
            );

            case 404 -> MemberCommandException.notFound();

            case 409 -> new MemberCommandException(
                    409,
                    "STATE_CONFLICT",
                    "Member state does not allow profile editing."
            );

            case 422 -> MemberCommandException.invalid();

            default -> throw new IllegalArgumentException(
                    "Unsupported test status"
            );
        };

        when(profileService.update(
                any(),
                any(),
                any(),
                any()
        )).thenThrow(failure);

        mvc.perform(patch(DETAIL_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header("If-Match", tag)

                        .contentType("application/json")

                        .content("{\"firstName\":\"Ada\"}"))

                .andExpect(status().is(httpStatus))

                .andExpect(jsonPath("$.error.code")
                        .value(failure.getCode()))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        // A failed operation must still pass through the
        // centralized company user exception handler.
        verify(profileService).update(
                eq(memberId),
                eq(List.of(tag)),
                anyString(),
                eq(UUID.fromString(CORRELATION_ID))
        );
    }

    @Test
    void rejectsProtectedLifecycleModification()
            throws Exception {

        String body = """
            {
                "status": "SUSPENDED"
            }
            """;

        // The PATCH endpoint is now enabled, but lifecycle
        // modification is still prohibited by the service.
        when(profileService.update(
                any(),
                any(),
                any(),
                any()
        )).thenThrow(new AccessDeniedException(
                "Protected member field"
        ));

        mvc.perform(patch(DETAIL_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header(
                                "If-Match",
                                ProfilePatch.tag(
                                        UUID.fromString(MEMBER_ID),
                                        1L
                                )
                        )

                        .contentType("application/json")

                        .content(body))

                .andExpect(status().isForbidden())

                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        // Realm authorization allows the request to reach
        // the service, where the protected operation is rejected.
        verify(profileService).update(
                eq(UUID.fromString(MEMBER_ID)),
                anyList(),
                eq(body),
                eq(UUID.fromString(CORRELATION_ID))
        );

        verifyNoInteractions(listService, memberService);
    }
    /**
     * Malformed UTF-8 must be rejected before invoking
     * the profile maintenance application service.
     */
    @Test
    void rejectsMalformedUtf8ProfileRequest()
            throws Exception {

        UUID memberId = UUID.fromString(MEMBER_ID);

        // Construct an otherwise valid JSON request.
        byte[] body = "{\"firstName\":\"X\"}"
                .getBytes(StandardCharsets.UTF_8);

        // Replace the ASCII character with an incomplete
        // UTF-8 multibyte sequence.
        for (int i = 0; i < body.length; i++) {

            if (body[i] == 'X') {
                body[i] = (byte) 0xC3;
                break;
            }
        }

        mvc.perform(patch(DETAIL_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header(
                                "If-Match",
                                ProfilePatch.tag(memberId, 1L)
                        )

                        .contentType("application/json")

                        .content(body))

                .andExpect(status().isBadRequest())

                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        // Invalid encoding must never reach business logic
        // or initiate a profile update transaction.
        verifyNoInteractions(
                profileService,
                listService,
                memberService
        );
    }
    /**
     * Strict UTF-8 decoding must continue to support
     * legitimate international names without modification.
     */
    @Test
    void acceptsValidUtf8ProfileRequest()
            throws Exception {

        UUID memberId = UUID.fromString(MEMBER_ID);

        UUID correlationId =
                UUID.fromString(CORRELATION_ID);

        String previousTag =
                ProfilePatch.tag(memberId, 1L);

        String body =
                "{\"firstName\":\"Jos\u00E9\"}";

        // Simulate a successful update while preserving
        // the original international characters.
        var updatedMember = new CompanyUserSummary(
                memberId,
                "Jos\u00E9",
                "Smith",
                "emma.smith",
                "ACTIVE",
                2L
        );

        when(profileService.update(
                memberId,
                List.of(previousTag),
                body,
                correlationId
        )).thenReturn(updatedMember);

        mvc.perform(patch(DETAIL_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header("If-Match", previousTag)

                        .contentType("application/json")

                        .content(
                                body.getBytes(
                                        StandardCharsets.UTF_8
                                )
                        ))

                .andExpect(status().isOk())

                .andExpect(jsonPath("$.data.firstName")
                        .value("Jos\u00E9"))

                .andExpect(header().string(
                        "ETag",
                        ProfilePatch.tag(memberId, 2L)
                ));

        // Verify that decoding preserved the original JSON.
        verify(profileService).update(
                memberId,
                List.of(previousTag),
                body,
                correlationId
        );
    }
    @Test
    void rejectsUnauthenticatedInvitationRequest()
            throws Exception {

        mvc.perform(post(INVITATION_PATH)

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        ))

                .andExpect(status().isUnauthorized())

                .andExpect(header().string(
                        "WWW-Authenticate",
                        "Bearer"
                ))

                .andExpect(jsonPath("$.error.code")
                        .value("AUTHENTICATION_REQUIRED"))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        // Authentication failure must occur before
        // invocation of invitation business logic.
        verifyNoInteractions(invitationService);
    }
    @Test
    void rejectsBankStaffInvitationRequest()
            throws Exception {

        mvc.perform(post(INVITATION_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(BANK_ISSUER)
                                .subject("bank-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        ))

                .andExpect(status().isForbidden())

                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        verifyNoInteractions(invitationService);
    }
    @Test
    void companyInvitationReturnsSafeMetadata()
            throws Exception {

        UUID memberId = UUID.fromString(MEMBER_ID);

        UUID invitationId = UUID.randomUUID();

        UUID correlationId =
                UUID.fromString(CORRELATION_ID);

        String tag = ProfilePatch.tag(memberId, 1L);

        Instant expiresAt =
                Instant.parse("2026-12-10T10:00:00Z");

        var metadata = new Invitation.Metadata(
                invitationId,
                InvitationStatus.ISSUED,
                InvitationDeliveryState.PENDING,
                expiresAt
        );

        when(invitationService.issue(
                memberId,
                null,
                INVITATION_KEY,
                List.of(tag),
                correlationId

        )).thenReturn(metadata);

        mvc.perform(post(INVITATION_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header(
                                "Idempotency-Key",
                                INVITATION_KEY
                        )

                        .header("If-Match", tag))

                .andExpect(status().isCreated())

                .andExpect(header().string(
                        "Cache-Control",
                        "no-store"
                ))

                .andExpect(jsonPath("$.data.id")
                        .value(invitationId.toString()))

                .andExpect(jsonPath("$.data.status")
                        .value("ISSUED"))

                .andExpect(jsonPath("$.data.deliveryState")
                        .value("PENDING"))

                .andExpect(jsonPath("$.data.expiresAt")
                        .exists())

                .andExpect(jsonPath("$.meta.correlationId")
                        .value(CORRELATION_ID))

                // Verify that only safe metadata is exposed.
                .andExpect(jsonPath("$.data.token")
                        .doesNotExist())

                .andExpect(jsonPath("$.data.rawToken")
                        .doesNotExist())

                .andExpect(jsonPath("$.data.tokenDigest")
                        .doesNotExist())

                .andExpect(jsonPath("$.data.email")
                        .doesNotExist());

        verify(invitationService).issue(
                memberId,
                null,
                INVITATION_KEY,
                List.of(tag),
                correlationId
        );
    }
    @Test
    void passesExpectedPreviousInvitationToService()
            throws Exception {

        UUID memberId = UUID.fromString(MEMBER_ID);

        UUID previousId = UUID.randomUUID();

        UUID replacementId = UUID.randomUUID();

        UUID correlationId =
                UUID.fromString(CORRELATION_ID);

        String tag = ProfilePatch.tag(memberId, 1L);

        when(invitationService.issue(
                memberId,
                previousId,
                INVITATION_KEY,
                List.of(tag),
                correlationId

        )).thenReturn(
                new Invitation.Metadata(
                        replacementId,
                        InvitationStatus.ISSUED,
                        InvitationDeliveryState.PENDING,
                        Instant.parse("2026-12-10T10:00:00Z")
                )
        );

        mvc.perform(post(INVITATION_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header(
                                "Idempotency-Key",
                                INVITATION_KEY
                        )

                        .header(
                                "Replace-Invitation-Id",
                                previousId.toString()
                        )

                        .header("If-Match", tag))

                .andExpect(status().isCreated())

                .andExpect(jsonPath("$.data.id")
                        .value(replacementId.toString()));

        // Verify that replacement identifies the exact
        // previous issue rather than replacing arbitrarily.
        verify(invitationService).issue(
                memberId,
                previousId,
                INVITATION_KEY,
                List.of(tag),
                correlationId
        );
    }
    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"email\":\"other@example.test\"}",
            "{\"status\":\"ACTIVE\"}",
            "{\"companyId\":\"foreign-company\"}",
            "{\"token\":\"client-controlled-token\"}",
            "{\"expiresAt\":\"2027-01-01T00:00:00Z\"}"
    })
    void rejectsInvitationRequestBody(String body)
            throws Exception {

        mvc.perform(post(INVITATION_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .contentType("application/json")

                        .content(body))

                .andExpect(status().isBadRequest())

                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));

        // No client-supplied invitation fields may
        // reach the application service.
        verifyNoInteractions(invitationService);
    }
    @Test
    void rejectsInvitationQueryParameters()
            throws Exception {

        mvc.perform(post(
                        INVITATION_PATH
                                + "?email=other@example.test"
                )

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        ))

                .andExpect(status().isBadRequest())

                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));

        verifyNoInteractions(invitationService);
    }
    @ParameterizedTest
    @ValueSource(strings = {
            "invalid-uuid",
            "1-1-1-1-1",
            "",
            " "
    })
    void rejectsInvalidPreviousInvitationReference(
            String previousId) throws Exception {

        mvc.perform(post(INVITATION_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header(
                                "Idempotency-Key",
                                INVITATION_KEY
                        )

                        .header(
                                "Replace-Invitation-Id",
                                previousId
                        ))

                .andExpect(status().isBadRequest())

                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));

        verifyNoInteractions(invitationService);
    }
    @Test
    void rejectsMultipleInvitationIdempotencyKeys()
            throws Exception {

        mvc.perform(post(INVITATION_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header(
                                "Idempotency-Key",
                                "first-key",
                                "second-key"
                        ))

                .andExpect(status().isBadRequest())

                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));

        verifyNoInteractions(invitationService);
    }
    @Test
    void rejectsMultiplePreviousInvitationReferences()
            throws Exception {

        mvc.perform(post(INVITATION_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header(
                                "Idempotency-Key",
                                INVITATION_KEY
                        )

                        .header(
                                "Replace-Invitation-Id",
                                UUID.randomUUID().toString(),
                                UUID.randomUUID().toString()
                        ))

                .andExpect(status().isBadRequest())

                .andExpect(jsonPath("$.error.code")
                        .value("REQUEST_MALFORMED"));

        verifyNoInteractions(invitationService);
    }
    @Test
    void ordinaryCompanyMemberCannotIssueInvitation()
            throws Exception {

        UUID memberId = UUID.fromString(MEMBER_ID);

        String tag = ProfilePatch.tag(memberId, 1L);

        when(invitationService.issue(
                memberId,
                null,
                INVITATION_KEY,
                List.of(tag),
                UUID.fromString(CORRELATION_ID)

        )).thenThrow(
                new AccessDeniedException(
                        "Primary administrator authority required"
                )
        );

        mvc.perform(post(INVITATION_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("ordinary-member-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header(
                                "Idempotency-Key",
                                INVITATION_KEY
                        )

                        .header("If-Match", tag))

                .andExpect(status().isForbidden())

                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        verify(invitationService).issue(
                memberId,
                null,
                INVITATION_KEY,
                List.of(tag),
                UUID.fromString(CORRELATION_ID)
        );
    }
    @ParameterizedTest
    @ValueSource(ints = {
            400,
            404,
            409,
            412,
            428,
            503
    })
    void mapsInvitationBusinessExceptions(int httpStatus)
            throws Exception {

        UUID memberId = UUID.fromString(MEMBER_ID);

        String tag = ProfilePatch.tag(memberId, 1L);

        MemberCommandException failure = switch (httpStatus) {

            case 400 -> new MemberCommandException(
                    400,
                    "REQUEST_MALFORMED",
                    "Invalid invitation command."
            );

            case 404 -> MemberCommandException.notFound();

            case 409 -> new MemberCommandException(
                    409,
                    "STATE_CONFLICT",
                    "Invitation state conflict."
            );

            case 412 -> new MemberCommandException(
                    412,
                    "PRECONDITION_FAILED",
                    "Member version has changed."
            );

            case 428 -> new MemberCommandException(
                    428,
                    "PRECONDITION_REQUIRED",
                    "If-Match is required."
            );

            case 503 -> MemberCommandException.unavailable();

            default -> throw new IllegalArgumentException(
                    "Unsupported test status"
            );
        };

        when(invitationService.issue(
                memberId,
                null,
                INVITATION_KEY,
                List.of(tag),
                UUID.fromString(CORRELATION_ID)

        )).thenThrow(failure);

        mvc.perform(post(INVITATION_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        )

                        .header(
                                "Idempotency-Key",
                                INVITATION_KEY
                        )

                        .header("If-Match", tag))

                .andExpect(status().is(httpStatus))

                .andExpect(header().string(
                        "Cache-Control",
                        "no-store"
                ))

                .andExpect(jsonPath("$.error.code")
                        .value(failure.getCode()))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));
    }
    @Test
    void invitationRedemptionEndpointRemainsBlocked()
            throws Exception {

        // D2.5 redemption has not been implemented.
        // Preserve the existing default-deny policy.
        mvc.perform(post("/api/v1/auth/invitations/redeem")

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-member-101")))

                        .header(
                                "X-Correlation-ID",
                                CORRELATION_ID
                        ))

                .andExpect(status().isForbidden());

        verifyNoInteractions(invitationService);
    }



    // Add the test methods here.


    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    @Import({

            // Use the actual production security configuration.
            FoundationSecurity.class,

            // Use the actual company user controllers.
            CompanyUserListController.class,
            CompanyUserMemberController.class,
            ProfileController.class,

            // D2.4 - Actual invitation REST controller.
            InvitationController.class,

            // Preserve existing module error handling.
            CompanyUserListErrors.class
    })
    static class TestConfiguration {

        @Bean
        CompanyUserListService companyUserListService() {

            return mock(CompanyUserListService.class);
        }

        @Bean
        CompanyUserMemberService companyUserMemberService() {

            return mock(CompanyUserMemberService.class);
        }

        @Bean
        SessionStatusVerifier sessionStatusVerifier() {

            return mock(SessionStatusVerifier.class);
        }

        @Bean
        JsonMapper jsonMapper() {

            return JsonMapper.builder().build();
        }
        @Bean
        ProfileService profileService() {

            // Use the real controller and security configuration,
            // but isolate the application service from its dependencies.
            return mock(ProfileService.class);
        }
        @Bean
        InvitationService invitationService() {

            // Mock application processing while testing
            // the real controller and security filter chain.
            return mock(InvitationService.class);
        }
    }

}