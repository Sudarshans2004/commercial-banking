
package com.commercialbanking.common.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Enumeration;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String HEADER_NAME = "X-Correlation-ID";

    public static final String ATTRIBUTE_NAME = "correlationId";

    public static final String MDC_KEY = "correlationId";

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-"
                    + "[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-"
                    + "[0-9a-fA-F]{12}$"
    );

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain)
            throws ServletException, IOException {

        String correlationId = resolveCorrelationId(request);

        String previousCorrelationId = MDC.get(MDC_KEY);

        request.setAttribute(ATTRIBUTE_NAME, correlationId);

        response.setHeader(HEADER_NAME, correlationId);

        MDC.put(MDC_KEY, correlationId);

        try {
            filterChain.doFilter(request, response);

        } finally {

            if (previousCorrelationId == null) {
                MDC.remove(MDC_KEY);
            } else {
                MDC.put(MDC_KEY, previousCorrelationId);
            }
        }
    }

    private String resolveCorrelationId(
            HttpServletRequest request) {

        Enumeration<String> headers =
                request.getHeaders(HEADER_NAME);

        if (headers != null && headers.hasMoreElements()) {

            String incomingId = headers.nextElement();

            if (!headers.hasMoreElements()
                    && isValidCorrelationId(incomingId)) {

                return incomingId;
            }
        }

        return UUID.randomUUID().toString();
    }

    private boolean isValidCorrelationId(String correlationId) {

        return correlationId != null
                && correlationId.length() == 36
                && UUID_PATTERN.matcher(correlationId).matches();
    }
}
