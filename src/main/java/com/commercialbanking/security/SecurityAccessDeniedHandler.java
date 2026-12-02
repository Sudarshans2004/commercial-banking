
package com.commercialbanking.security;

import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.ApiErrorResponseWriter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;

import java.io.IOException;

public class SecurityAccessDeniedHandler
        implements AccessDeniedHandler {

    private final ApiErrorResponseWriter responseWriter;

    public SecurityAccessDeniedHandler(
            ApiErrorResponseWriter responseWriter) {

        this.responseWriter = responseWriter;
    }

    @Override
    public void handle(
            HttpServletRequest request,
            HttpServletResponse response,
            AccessDeniedException exception)
            throws IOException {

        if (response.isCommitted()) {
            return;
        }

        responseWriter.write(
                request,
                response,
                ApiErrorCode.ACTION_FORBIDDEN
        );
    }
}
