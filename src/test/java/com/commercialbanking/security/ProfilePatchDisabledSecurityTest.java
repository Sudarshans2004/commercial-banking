package com.commercialbanking.security;

import com.commercialbanking.common.web.CorrelationIdFilter;
import com.commercialbanking.user.application.ProfileService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import org.springframework.web.context.WebApplicationContext;

import static org.mockito.Mockito.*;

import static org.springframework.security.test.web.servlet.request
        .SecurityMockMvcRequestPostProcessors.jwt;

import static org.springframework.security.test.web.servlet.setup
        .SecurityMockMvcConfigurers.springSecurity;

import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.patch;

import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.*;

@SpringJUnitWebConfig(
        CompanyUserEndpointSecurityTest.TestConfiguration.class
)
@TestPropertySource(properties = {

        "app.identity.bank-staff.issuer-uri=https://identity.example/bank-staff",

        "app.identity.company.issuer-uri=https://identity.example/company",

        "app.identity.audience=commercial-banking-api",

        "app.identity.events.enabled=false"

        // Intentionally omit the profile feature flag.
        // FoundationSecurity must default to disabled.
})
class ProfilePatchDisabledSecurityTest {

    private static final String COMPANY_ISSUER =
            "https://identity.example/company";

    private static final String MEMBER_ID =
            "550e8400-e29b-41d4-a716-446655440000";

    private static final String DETAIL_PATH =
            "/api/v1/company/users/" + MEMBER_ID;

    private static final String CORRELATION_ID =
            "8c531cbe-a916-4e65-a716-f9ca5a68e816";


    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ProfileService profileService;

    private MockMvc mvc;


    @BeforeEach
    void setup() {

        reset(profileService);

        mvc = MockMvcBuilders
                .webAppContextSetup(context)

                .addFilters(new CorrelationIdFilter())

                .apply(springSecurity())

                .build();
    }


    @Test
    void rejectsAuthenticatedProfileUpdateWhenDisabledByDefault()
            throws Exception {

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
                                "\"" + MEMBER_ID + "-v1\""
                        )

                        .contentType("application/json")

                        .content("{\"firstName\":\"Ada\"}"))

                .andExpect(status().isForbidden())

                .andExpect(jsonPath("$.error.code")
                        .value("ACTION_FORBIDDEN"))

                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID));

        // A valid company identity must still be rejected
        // before business execution when the feature is disabled.
        verifyNoInteractions(profileService);
    }
}
