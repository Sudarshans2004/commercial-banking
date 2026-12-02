
package com.commercialbanking.security;

import com.commercialbanking.common.web.ApiErrorResponse;
import com.commercialbanking.common.web.ApiErrorResponseWriter;
import com.commercialbanking.common.web.CorrelationIdFilter;

import org.junit.jupiter.api.Test;

import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;

import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SecurityAccessDeniedHandlerTest {

    private static final String CORRELATION_ID =
            "8c531cbe-a916-4e65-a716-f9ca5a68e816";

    private final JsonMapper jsonMapper =
            JsonMapper.builder().build();

    private final ApiErrorResponseWriter responseWriter =
            new ApiErrorResponseWriter(jsonMapper);

    private final SecurityAccessDeniedHandler handler =
            new SecurityAccessDeniedHandler(responseWriter);

    private final MockHttpServletRequest request =
            new MockHttpServletRequest();

    private final MockHttpServletResponse response =
            new MockHttpServletResponse();

    @Test
    void shouldReturn403Forbidden() throws Exception {

        handler.handle(
                request,
                response,
                new AccessDeniedException("Access denied")
        );

        assertEquals(403, response.getStatus());

        assertEquals(
                "ACTION_FORBIDDEN",
                readResponse().error().code()
        );

        assertEquals(
                "You are not authorized to perform this action.",
                readResponse().error().message()
        );
    }

    @Test
    void shouldNotExposeInternalExceptionMessage()
            throws Exception {

        handler.handle(
                request,
                response,
                new AccessDeniedException(
                        "Internal company permission details"
                )
        );

        assertFalse(
                response.getContentAsString()
                        .contains("Internal company permission details")
        );
    }

    @Test
    void shouldReuseExistingCorrelationId()
            throws Exception {

        request.setAttribute(
                CorrelationIdFilter.ATTRIBUTE_NAME,
                CORRELATION_ID
        );

        handler.handle(
                request,
                response,
                new AccessDeniedException("Access denied")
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

        handler.handle(
                request,
                response,
                new AccessDeniedException("Access denied")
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
    }

    @Test
    void shouldReturnJsonWithCacheProtection()
            throws Exception {

        handler.handle(
                request,
                response,
                new AccessDeniedException("Access denied")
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

        SecurityAccessDeniedHandler deniedHandler =
                new SecurityAccessDeniedHandler(mockedWriter);

        response.setCommitted(true);

        deniedHandler.handle(
                request,
                response,
                new AccessDeniedException("Access denied")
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
