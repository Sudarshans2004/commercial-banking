package com.commercialbanking.security;

import com.commercialbanking.common.web.CorrelationIdFilter;

import com.commercialbanking.security.session.application.SessionValidationService;
import com.commercialbanking.security.session.application.port.BankingSessionStore;
import com.commercialbanking.security.session.application.port.BankingSessionStore.AccessResult;
import com.commercialbanking.security.session.domain.SessionIdentity;

import com.commercialbanking.user.application.CompanyUserListService;
import com.commercialbanking.user.application.CompanyUserMemberService;
import com.commercialbanking.user.application.CompanyUserSummary;

import jakarta.servlet.http.HttpServletRequest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtIssuerAuthenticationManagerResolver;

import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.*;

import static org.springframework.security.test.web.servlet.setup
        .SecurityMockMvcConfigurers.springSecurity;

import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.get;

import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.post;

@SpringJUnitWebConfig(
        CompanyUserEndpointSecurityTest.TestConfiguration.class
)
@TestPropertySource(properties = {

        "app.identity.bank-staff.issuer-uri=https://identity.example/bank-staff",

        "app.identity.company.issuer-uri=https://identity.example/company",

        "app.identity.audience=commercial-banking-api",

        // External identity-event infrastructure is disabled
        // in this context. The test explicitly installs a
        // session-aware manager with Redis validation enabled.
        "app.identity.events.enabled=false"
})
class CompanyUserSessionSecurityTest {

    private static final String ISSUER =
            "https://identity.example/company";

    private static final String SUBJECT =
            "company-admin-101";

    private static final String SESSION_ID =
            "session-001";

    private static final String TOKEN =
            "test-access-token";

    private static final String USERS_PATH =
            "/api/v1/company/users";

    private static final UUID MEMBER_ID =
            UUID.fromString(
                    "550e8400-e29b-41d4-a716-446655440000");

    private static final String DETAIL_PATH =
            USERS_PATH + "/" + MEMBER_ID;

    private static final String CORRELATION_ID =
            "8c531cbe-a916-4e65-a716-f9ca5a68e816";

    private static final SessionIdentity IDENTITY =
            new SessionIdentity(
                    ISSUER,
                    SUBJECT,
                    SESSION_ID
            );


    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CompanyUserListService listService;

    @Autowired
    private CompanyUserMemberService memberService;


    // Replace the production issuer resolver only within
    // this test context.
    @MockitoBean(
            name = "trustedIssuers",
            enforceOverride = true
    )
    private JwtIssuerAuthenticationManagerResolver resolver;


    // Simulates successful or failed JWT verification.
    private final AuthenticationManager delegate =
            mock(AuthenticationManager.class);

    // Simulates the identity-provider session status.
    private final SessionStatusVerifier providerVerifier =
            mock(SessionStatusVerifier.class);

    // Simulates the different Redis session outcomes.
    private final BankingSessionStore store =
            mock(BankingSessionStore.class);

    private MockMvc mvc;


    @BeforeEach
    void setup() {

        reset(
                resolver,
                delegate,
                providerVerifier,
                store,
                listService,
                memberService
        );

        // Represent a JWT that has already passed
        // cryptographic verification.
        Jwt verifiedJwt = Jwt.withTokenValue(TOKEN)

                .header("alg", "RS256")

                .issuer(ISSUER)

                .subject(SUBJECT)

                .audience(List.of(
                        "commercial-banking-api"))

                .claim("amr", List.of("pwd", "otp"))

                .claim("sid", SESSION_ID)

                .build();


        var authentication =
                new JwtAuthenticationToken(
                        verifiedJwt,
                        List.of()
                );


        when(delegate.authenticate(
                any(BearerTokenAuthenticationToken.class)
        )).thenReturn(authentication);


        // Reuse the actual session validation service.
        var validationService =
                new SessionValidationService(store);


        // Reuse the actual session-aware authentication manager.
        // Optional.of enables Redis session validation.
        var manager =
                new SessionAwareAuthenticationManager(
                        delegate,
                        providerVerifier,
                        Optional.of(validationService)
                );


        when(resolver.resolve(
                any(HttpServletRequest.class)
        )).thenReturn(manager);


        // Install the actual Spring Security filter chain.
        mvc = MockMvcBuilders

                .webAppContextSetup(context)

                .addFilters(new CorrelationIdFilter())

                .apply(springSecurity())

                .build();
    }
    /**
     * Verifies every possible Redis session validation result
     * against both company user read endpoints.
     */
    @ParameterizedTest
    @EnumSource(AccessResult.class)
    void enforcesRedisSessionStateAtHttpBoundary(
            AccessResult sessionResult) throws Exception {

        // The identity provider confirms that the token
        // is still active.
        when(providerVerifier.verify(ISSUER, TOKEN))
                .thenReturn(SessionStatus.ACTIVE);

        // Redis independently determines whether the
        // application-managed banking session is eligible.
        when(store.validate(IDENTITY))
                .thenReturn(sessionResult);


        switch (sessionResult) {

            case ACTIVE -> {

                // Simulate authorized business results.
                when(listService.list(null, null, 25, null))

                        .thenReturn(
                                new CompanyUserListService.Result(
                                        List.of(),
                                        null,
                                        25
                                )
                        );

                when(memberService.detail(MEMBER_ID))

                        .thenReturn(
                                new CompanyUserSummary(
                                        MEMBER_ID,
                                        "Emma",
                                        "Smith",
                                        "emma.smith",
                                        "INVITED",
                                        1L
                                )
                        );


                // Active session may reach the listing service.
                mvc.perform(get(USERS_PATH)

                                .header(
                                        "Authorization",
                                        "Bearer " + TOKEN
                                )

                                .header(
                                        "X-Correlation-ID",
                                        CORRELATION_ID
                                ))

                        .andExpect(status().isOk())

                        .andExpect(jsonPath("$.data").isArray())

                        .andExpect(jsonPath("$.meta.correlationId")
                                .value(CORRELATION_ID));


                // Active session may reach the detail service.
                mvc.perform(get(DETAIL_PATH)

                                .header(
                                        "Authorization",
                                        "Bearer " + TOKEN
                                )

                                .header(
                                        "X-Correlation-ID",
                                        CORRELATION_ID
                                ))

                        .andExpect(status().isOk())

                        .andExpect(jsonPath("$.data.id")
                                .value(MEMBER_ID.toString()))

                        .andExpect(jsonPath("$.meta.correlationId")
                                .value(CORRELATION_ID));


                verify(listService)
                        .list(null, null, 25, null);

                verify(memberService)
                        .detail(MEMBER_ID);
            }


            case UNAVAILABLE, INVALID_STATE -> {

                // An unverifiable session must fail closed
                // with a dependency-unavailable response.
                assertBothEndpointsRejected(
                        503,
                        "DEPENDENCY_UNAVAILABLE"
                );
            }


            default -> {

                // Expired, revoked, missing or mismatched
                // sessions must not access business services.
                assertBothEndpointsRejected(
                        401,
                        "AUTHENTICATION_REQUIRED"
                );
            }
        }


        // Each HTTP request independently verifies
        // the provider session and Redis session.
        verify(providerVerifier, times(2))
                .verify(ISSUER, TOKEN);

        verify(store, times(2))
                .validate(IDENTITY);


        // GET requests must never extend the inactivity deadline.
        verify(store, never())
                .recordActivity(any());


        // Validation must not register or recreate a session,
        // revoke a session or perform another storage operation.
        verifyNoMoreInteractions(store);
    }
    /**
     * Verifies that failed provider session verification
     * prevents Redis and business service access.
     */
    @ParameterizedTest
    @EnumSource(
            value = SessionStatus.class,
            names = {
                    "INACTIVE",
                    "UNAVAILABLE"
            }
    )
    void rejectsInvalidProviderSessionBeforeRedisAccess(
            SessionStatus providerStatus) throws Exception {

        when(providerVerifier.verify(ISSUER, TOKEN))
                .thenReturn(providerStatus);


        if (providerStatus == SessionStatus.INACTIVE) {

            assertBothEndpointsRejected(
                    401,
                    "AUTHENTICATION_REQUIRED"
            );

        } else {

            assertBothEndpointsRejected(
                    503,
                    "DEPENDENCY_UNAVAILABLE"
            );
        }


        verify(providerVerifier, times(2))
                .verify(ISSUER, TOKEN);


        // Redis must not be accessed when the identity
        // provider has already rejected the session.
        verifyNoInteractions(store);
    }
    /**
     * Verifies that company user creation cannot bypass
     * the existing provider and Redis session checks.
     */
    @ParameterizedTest
    @EnumSource(AccessResult.class)
    void enforcesRedisSessionStateForMemberCreation(
            AccessResult sessionResult) throws Exception {

        // Identity provider confirms that the token is active.
        when(providerVerifier.verify(ISSUER, TOKEN))
                .thenReturn(SessionStatus.ACTIVE);

        // Redis independently determines session eligibility.
        when(store.validate(IDENTITY))
                .thenReturn(sessionResult);

        if (sessionResult == AccessResult.ACTIVE) {

            when(memberService.create(
                    any(),
                    eq("security-test-create"),
                    eq(UUID.fromString(CORRELATION_ID))
            )).thenReturn(
                    new CompanyUserSummary(
                            MEMBER_ID,
                            "Emma",
                            "Smith",
                            "emma.smith",
                            "INVITED",
                            1L
                    )
            );
        }

        var response = mvc.perform(post(USERS_PATH)

                .header(
                        "Authorization",
                        "Bearer " + TOKEN
                )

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
                    """));

        switch (sessionResult) {

            case ACTIVE -> {

                response.andExpect(status().isCreated())

                        .andExpect(jsonPath("$.data.id")
                                .value(MEMBER_ID.toString()));

                verify(memberService).create(
                        any(),
                        eq("security-test-create"),
                        eq(UUID.fromString(CORRELATION_ID))
                );
            }

            case UNAVAILABLE, INVALID_STATE -> {

                // Unverifiable sessions must fail closed.
                response.andExpect(
                                status().isServiceUnavailable())

                        .andExpect(jsonPath("$.error.code")
                                .value("DEPENDENCY_UNAVAILABLE"));

                verifyNoInteractions(memberService);
            }

            default -> {

                // Revoked, expired, missing or mismatched
                // sessions must never create a member.
                response.andExpect(status().isUnauthorized())

                        .andExpect(jsonPath("$.error.code")
                                .value("AUTHENTICATION_REQUIRED"));

                verifyNoInteractions(memberService);
            }
        }

        verify(providerVerifier).verify(ISSUER, TOKEN);

        verify(store).validate(IDENTITY);

        verifyNoInteractions(listService);
    }
    /**
     * Invalid JWT authentication must fail before either
     * provider session verification or Redis validation.
     */
    @Test
    void rejectsInvalidJwtBeforeSessionVerification()
            throws Exception {

        // Simulate rejection by the JWT authentication delegate.
        when(delegate.authenticate(
                any(BearerTokenAuthenticationToken.class)
        )).thenThrow(
                new InvalidBearerTokenException(
                        "Invalid JWT"
                )
        );


        assertBothEndpointsRejected(
                401,
                "AUTHENTICATION_REQUIRED"
        );


        // An untrusted JWT must never reach session validation.
        verifyNoInteractions(providerVerifier, store);
    }
    /**
     * Verifies consistent authentication failure responses
     * for both company user read endpoints.
     */
    private void assertBothEndpointsRejected(
            int expectedStatus,
            String expectedCode) throws Exception {

        for (String path : List.of(
                USERS_PATH,
                DETAIL_PATH
        )) {

            var response = mvc.perform(get(path)

                            .header(
                                    "Authorization",
                                    "Bearer " + TOKEN
                            )

                            .header(
                                    "X-Correlation-ID",
                                    CORRELATION_ID
                            ))

                    .andExpect(
                            status().is(expectedStatus))

                    .andExpect(header().string(
                            "X-Correlation-ID",
                            CORRELATION_ID
                    ))

                    .andExpect(header().string(
                            "Cache-Control",
                            "no-store"
                    ))

                    .andExpect(jsonPath("$.error.code")
                            .value(expectedCode))

                    .andExpect(jsonPath("$.error.correlationId")
                            .value(CORRELATION_ID));


            if (expectedStatus == 401) {

                // An inactive or invalid token must produce
                // the existing invalid-token challenge.
                response.andExpect(header().string(
                        "WWW-Authenticate",
                        "Bearer error=\"invalid_token\""
                ));

            } else if (expectedStatus == 503) {

                // A dependency outage does not necessarily
                // mean the user's credentials are invalid.
                response.andExpect(header().doesNotExist(
                        "WWW-Authenticate"
                ));
            }
        }


        // Neither endpoint may execute business logic
        // after authentication failure.
        verifyNoInteractions(listService, memberService);
    }


    // Add the test methods and helper methods here.

}