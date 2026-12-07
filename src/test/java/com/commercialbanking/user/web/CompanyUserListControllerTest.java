package com.commercialbanking.user.web;


import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.commercialbanking.user.application.CompanyUserListService;
import com.commercialbanking.user.application.CompanyUserListException;
import com.commercialbanking.user.application.CompanyUserSummary;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.commercialbanking.common.web.CorrelationIdFilter;

class CompanyUserListControllerTest {
    private final CompanyUserListService service = mock(CompanyUserListService.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {

        mvc = MockMvcBuilders.standaloneSetup(
                        new CompanyUserListController(service))

                .setControllerAdvice(new CompanyUserListErrors())

                // Register the actual shared filter because standalone
                // MockMvc does not automatically load servlet filters.
                .addFilters(new CorrelationIdFilter())

                .build();
    }

    @Test
    void usesDefaultsAndReturnsSafeEnvelope() throws Exception {
        when(service.list(null, null, 25, null)).thenReturn(new CompanyUserListService.Result(
                List.of(new CompanyUserSummary(UUID.randomUUID(), "Alice", "Member", "alice", "INVITED", 1L)),
                null, 25));
        String correlationId =
                "8c531cbe-a916-4e65-a716-f9ca5a68e816";
        mvc.perform(get("/api/v1/company/users")
                        .header(
                                CorrelationIdFilter.HEADER_NAME,
                                correlationId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].username").value("alice"))
                .andExpect(jsonPath("$.page.pageSize").value(25))
                // The response header and JSON metadata must match.
                .andExpect(header().string(
                        CorrelationIdFilter.HEADER_NAME,
                        correlationId))

                .andExpect(jsonPath("$.meta.correlationId").value(correlationId))
                .andExpect(jsonPath("$.data[0].identityIssuer").doesNotExist())
                .andExpect(jsonPath("$.data[0].email").doesNotExist())
                .andExpect(jsonPath("$.data[0].companyId").doesNotExist());
        verify(service).list(null, null, 25, null);
    }

    @Test
    void clientCompanyParameterCannotChangeServiceScope() throws Exception {
        when(service.list(null, null, 25, null))
                .thenReturn(new CompanyUserListService.Result(List.of(), null, 25));
        mvc.perform(get("/api/v1/company/users").param("companyId", UUID.randomUUID().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        verify(service).list(null, null, 25, null);
    }

    @Test
    void translatesAuthorityAndDependencyErrorsSafely() throws Exception {
        doThrow(new AuthenticationCredentialsNotFoundException("internal"))
                .when(service).list(any(), any(), anyInt(), any());
        mvc.perform(get("/api/v1/company/users")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTHENTICATION_REQUIRED"));
        doThrow(new AccessDeniedException("internal"))
                .when(service).list(any(), any(), anyInt(), any());
        mvc.perform(get("/api/v1/company/users")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACTION_FORBIDDEN"));
        doThrow(CompanyUserListException.unavailable())
                .when(service).list(any(), any(), anyInt(), any());
        mvc.perform(get("/api/v1/company/users")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.correlationId").isNotEmpty());
    }

    @Test
    void invalidPageSyntaxReturnsSafe400() throws Exception {
        mvc.perform(get("/api/v1/company/users").param("pageSize", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_MALFORMED"));
        verifyNoInteractions(service);
    }
}