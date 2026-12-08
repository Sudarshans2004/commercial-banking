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

@SpringJUnitWebConfig(
        CompanyUserEndpointSecurityTest.TestConfiguration.class
)
@TestPropertySource(properties = {

        "app.identity.bank-staff.issuer-uri=https://identity.example/bank-staff",

        "app.identity.company.issuer-uri=https://identity.example/company",

        "app.identity.audience=commercial-banking-api",

        // Isolate endpoint authorization from external
        // session infrastructure in this test class.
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

    private static final String CORRELATION_ID =
            "8c531cbe-a916-4e65-a716-f9ca5a68e816";


    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CompanyUserListService listService;

    @Autowired
    private CompanyUserMemberService memberService;

    private MockMvc mvc;


    @BeforeEach
    void setup() {

        // Spring reuses the application context.
        // Reset mocks to isolate every test execution.
        reset(listService, memberService);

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
    void keepsUndevelopedLifecycleOperationsBlocked()
            throws Exception {

        mvc.perform(patch(DETAIL_PATH)

                        .with(jwt().jwt(token -> token
                                .issuer(COMPANY_ISSUER)
                                .subject("company-admin-101")))

                        .contentType("application/json")

                        .content("""
                            {
                                "status": "SUSPENDED"
                            }
                            """))

                .andExpect(status().isForbidden())

                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"));

        // Adding GET authorization must not accidentally
        // expose future member lifecycle operations.
        verifyNoInteractions(listService, memberService);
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
    }
}