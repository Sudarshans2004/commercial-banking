
package com.commercialbanking.common.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.slf4j.MDC;

import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CorrelationIdFilterTest {

    private static final String VALID_ID =
            "8c531cbe-a916-4e65-a716-f9ca5a68e816";

    private final CorrelationIdFilter filter =
            new CorrelationIdFilter();

    private final MockHttpServletRequest request =
            new MockHttpServletRequest();

    private final MockHttpServletResponse response =
            new MockHttpServletResponse();

    @BeforeEach
    void setUp() {
        MDC.remove(CorrelationIdFilter.MDC_KEY);
    }

    @AfterEach
    void tearDown() {
        MDC.remove(CorrelationIdFilter.MDC_KEY);
    }

    @Test
    void shouldReuseValidIncomingCorrelationId()
            throws Exception {

        request.addHeader(
                CorrelationIdFilter.HEADER_NAME,
                VALID_ID
        );

        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(
                VALID_ID,
                response.getHeader(
                        CorrelationIdFilter.HEADER_NAME
                )
        );

        assertEquals(
                VALID_ID,
                request.getAttribute(
                        CorrelationIdFilter.ATTRIBUTE_NAME
                )
        );

        verify(chain).doFilter(request, response);
    }

    @Test
    void shouldGenerateCorrelationIdWhenHeaderIsMissing()
            throws Exception {

        filter.doFilter(
                request,
                response,
                mock(FilterChain.class)
        );

        String generatedId = response.getHeader(
                CorrelationIdFilter.HEADER_NAME
        );

        assertNotNull(generatedId);

        assertDoesNotThrow(
                () -> UUID.fromString(generatedId)
        );

        assertEquals(
                generatedId,
                request.getAttribute(
                        CorrelationIdFilter.ATTRIBUTE_NAME
                )
        );
    }

    @Test
    void shouldReplaceInvalidCorrelationId()
            throws Exception {

        request.addHeader(
                CorrelationIdFilter.HEADER_NAME,
                "invalid-correlation-id"
        );

        filter.doFilter(
                request,
                response,
                mock(FilterChain.class)
        );

        String generatedId = response.getHeader(
                CorrelationIdFilter.HEADER_NAME
        );

        assertNotEquals(
                "invalid-correlation-id",
                generatedId
        );

        assertDoesNotThrow(
                () -> UUID.fromString(generatedId)
        );
    }

    @Test
    void shouldReplaceBlankCorrelationId()
            throws Exception {

        request.addHeader(
                CorrelationIdFilter.HEADER_NAME,
                " "
        );

        filter.doFilter(
                request,
                response,
                mock(FilterChain.class)
        );

        String generatedId = response.getHeader(
                CorrelationIdFilter.HEADER_NAME
        );

        assertDoesNotThrow(
                () -> UUID.fromString(generatedId)
        );
    }

    @Test
    void shouldReplaceMultipleCorrelationHeaders()
            throws Exception {

        request.addHeader(
                CorrelationIdFilter.HEADER_NAME,
                VALID_ID
        );

        request.addHeader(
                CorrelationIdFilter.HEADER_NAME,
                UUID.randomUUID().toString()
        );

        filter.doFilter(
                request,
                response,
                mock(FilterChain.class)
        );

        String generatedId = response.getHeader(
                CorrelationIdFilter.HEADER_NAME
        );

        assertNotEquals(VALID_ID, generatedId);

        assertDoesNotThrow(
                () -> UUID.fromString(generatedId)
        );
    }

    @Test
    void shouldExposeCorrelationIdDuringRequestProcessing()
            throws Exception {

        request.addHeader(
                CorrelationIdFilter.HEADER_NAME,
                VALID_ID
        );

        FilterChain chain = (req, res) -> {

            assertEquals(
                    VALID_ID,
                    MDC.get(CorrelationIdFilter.MDC_KEY)
            );

            assertEquals(
                    VALID_ID,
                    req.getAttribute(
                            CorrelationIdFilter.ATTRIBUTE_NAME
                    )
            );
        };

        filter.doFilter(request, response, chain);

        assertNull(MDC.get(CorrelationIdFilter.MDC_KEY));
    }

    @Test
    void shouldCleanMdcEvenWhenRequestFails()
            throws Exception {

        FilterChain chain = mock(FilterChain.class);

        doThrow(new ServletException("Test failure"))
                .when(chain)
                .doFilter(request, response);

        assertThrows(
                ServletException.class,
                () -> filter.doFilter(
                        request,
                        response,
                        chain
                )
        );

        assertNull(MDC.get(CorrelationIdFilter.MDC_KEY));
    }

    @Test
    void shouldRestorePreviousMdcValue()
            throws Exception {

        MDC.put(
                CorrelationIdFilter.MDC_KEY,
                "previous-context"
        );

        filter.doFilter(
                request,
                response,
                mock(FilterChain.class)
        );

        assertEquals(
                "previous-context",
                MDC.get(CorrelationIdFilter.MDC_KEY)
        );
    }
}
