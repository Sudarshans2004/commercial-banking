
package com.commercialbanking.security;

import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.ApiErrorResponseWriter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;

public class SecurityAuthenticationEntryPoint
        implements AuthenticationEntryPoint {

    private final ApiErrorResponseWriter responseWriter;

    public SecurityAuthenticationEntryPoint(
            ApiErrorResponseWriter responseWriter) {

        this.responseWriter = responseWriter;
    }

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException exception)
            throws IOException {

        if (response.isCommitted()) {
            return;
        }

        if (exception instanceof AuthenticationServiceException) {

            responseWriter.write(
                    request,
                    response,
                    ApiErrorCode.DEPENDENCY_UNAVAILABLE
            );

            return;
        }

        if (exception instanceof OAuth2AuthenticationException oauth
                && "invalid_request".equals(
                oauth.getError().getErrorCode())) {

            response.setHeader(
                    HttpHeaders.WWW_AUTHENTICATE,
                    "Bearer error=\"invalid_request\""
            );

            responseWriter.write(
                    request,
                    response,
                    ApiErrorCode.REQUEST_MALFORMED
            );

            return;
        }

        String challenge =
                exception instanceof InvalidBearerTokenException
                        ? "Bearer error=\"invalid_token\""
                        : "Bearer";

        response.setHeader(
                HttpHeaders.WWW_AUTHENTICATE,
                challenge
        );

        responseWriter.write(
                request,
                response,
                ApiErrorCode.AUTHENTICATION_REQUIRED
        );
    }
}
