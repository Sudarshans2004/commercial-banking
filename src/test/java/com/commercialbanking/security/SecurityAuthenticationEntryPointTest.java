
package com.commercialbanking.security;

import com.commercialbanking.common.web.ApiErrorResponse;
import com.commercialbanking.common.web.ApiErrorResponseWriter;
import com.commercialbanking.common.web.CorrelationIdFilter;

import org.junit.jupiter.api.Test;

import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SecurityAuthenticationEntryPointTest {

    private static final String CORRELATION_ID =
            "8c531cbe-a916-4e65-a716-f9ca5a68e816";

    private final JsonMapper jsonMapper =
            JsonMapper.builder().build();

    private final ApiErrorResponseWriter responseWriter =
            new ApiErrorResponseWriter(jsonMapper);

    private final SecurityAuthenticationEntryPoint entryPoint =
            new SecurityAuthenticationEntryPoint(responseWriter);

    private final MockHttpServletRequest request =
            new MockHttpServletRequest();

    private final MockHttpServletResponse response =
            new MockHttpServletResponse();

    @Test
    void shouldReturn401WhenCredentialsAreMissing()
            throws Exception {

        entryPoint.commence(
                request,
                response,
                new AuthenticationCredentialsNotFoundException(
                        "Missing credentials"
                )
        );

        assertEquals(401, response.getStatus());

        assertEquals(
                "Bearer",
                response.getHeader(HttpHeaders.WWW_AUTHENTICATE)
        );

        assertEquals(
                "AUTHENTICATION_REQUIRED",
                readResponse().error().code()
        );
    }

    @Test
    void shouldReturn401ForInvalidBearerToken()
            throws Exception {

        entryPoint.commence(
                request,
                response,
                new InvalidBearerTokenException(
                        "Internal token validation details"
                )
        );

        assertEquals(401, response.getStatus());

        assertEquals(
                "Bearer error=\"invalid_token\"",
                response.getHeader(HttpHeaders.WWW_AUTHENTICATE)
        );

        assertEquals(
                "AUTHENTICATION_REQUIRED",
                readResponse().error().code()
        );

        assertFalse(
                response.getContentAsString()
                        .contains("Internal token validation details")
        );
    }

    @Test
    void shouldReturn503WhenAuthenticationServiceIsUnavailable()
            throws Exception {

        entryPoint.commence(
                request,
                response,
                new AuthenticationServiceException(
                        "Keycloak connection failed"
                )
        );

        assertEquals(503, response.getStatus());

        assertEquals(
                "DEPENDENCY_UNAVAILABLE",
                readResponse().error().code()
        );

        assertNull(
                response.getHeader(HttpHeaders.WWW_AUTHENTICATE)
        );

        assertFalse(
                response.getContentAsString()
                        .contains("Keycloak connection failed")
        );
    }

    @Test
    void shouldReturn400ForMalformedBearerRequest()
            throws Exception {

        entryPoint.commence(
                request,
                response,
                new OAuth2AuthenticationException(
                        new OAuth2Error("invalid_request")
                )
        );

        assertEquals(400, response.getStatus());

        assertEquals(
                "REQUEST_MALFORMED",
                readResponse().error().code()
        );
    }

    @Test
    void shouldReuseExistingCorrelationId()
            throws Exception {

        request.setAttribute(
                CorrelationIdFilter.ATTRIBUTE_NAME,
                CORRELATION_ID
        );

        entryPoint.commence(
                request,
                response,
                new InvalidBearerTokenException("Invalid token")
        );

        assertEquals(
                CORRELATION_ID,
                readResponse().error().correlationId()
        );

        assertEquals(
                CORRELATION_ID,
                response.getHeader(
                        CorrelationIdFilter.HEADER_NAME
                )
        );
    }

    @Test
    void shouldGenerateFallbackCorrelationId()
            throws Exception {

        entryPoint.commence(
                request,
                response,
                new InvalidBearerTokenException("Invalid token")
        );

        String correlationId =
                readResponse().error().correlationId();

        assertDoesNotThrow(
                () -> UUID.fromString(correlationId)
        );

        assertEquals(
                correlationId,
                response.getHeader(
                        CorrelationIdFilter.HEADER_NAME
                )
        );

        assertEquals(
                correlationId,
                request.getAttribute(
                        CorrelationIdFilter.ATTRIBUTE_NAME
                )
        );
    }

    @Test
    void shouldReturnJsonWithCacheProtection()
            throws Exception {

        entryPoint.commence(
                request,
                response,
                new InvalidBearerTokenException("Invalid token")
        );

        assertTrue(
                response.getContentType()
                        .startsWith("application/json")
        );

        assertEquals(
                "no-store",
                response.getHeader(HttpHeaders.CACHE_CONTROL)
        );
    }

    @Test
    void shouldNotWriteWhenResponseIsAlreadyCommitted()
            throws Exception {

        ApiErrorResponseWriter mockedWriter =
                mock(ApiErrorResponseWriter.class);

        SecurityAuthenticationEntryPoint handler =
                new SecurityAuthenticationEntryPoint(mockedWriter);

        response.setCommitted(true);

        handler.commence(
                request,
                response,
                new InvalidBearerTokenException("Invalid token")
        );

        verifyNoInteractions(mockedWriter);
    }

    private ApiErrorResponse readResponse()
            throws Exception {

        return jsonMapper.readValue(
                response.getContentAsString(),
                ApiErrorResponse.class
        );
    }
}
