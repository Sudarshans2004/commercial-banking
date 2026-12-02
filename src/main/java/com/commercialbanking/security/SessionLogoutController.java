package com.commercialbanking.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

@RestController
@RequestMapping("/api/v1/auth")
public class SessionLogoutController {

    private final SessionLogoutService logoutService;

    private final SecurityAuthenticationEntryPoint
            authenticationEntryPoint;

    public SessionLogoutController(
            SessionLogoutService logoutService,
            SecurityAuthenticationEntryPoint authenticationEntryPoint
    ) {
        this.logoutService = logoutService;
        this.authenticationEntryPoint = authenticationEntryPoint;
    }

    @DeleteMapping("/session")
    public ResponseEntity<Void> logout(
            Authentication authentication
    ) {

        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)
                || !jwtAuthentication.isAuthenticated()) {

            throw new InvalidBearerTokenException(
                    "Authenticated session is required"
            );
        }

        logoutService.logout(jwtAuthentication);

        return ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .build();
    }

    @ExceptionHandler(AuthenticationException.class)
    public void handleAuthenticationException(
            AuthenticationException exception,
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {

        authenticationEntryPoint.commence(
                request,
                response,
                exception
        );
    }
}