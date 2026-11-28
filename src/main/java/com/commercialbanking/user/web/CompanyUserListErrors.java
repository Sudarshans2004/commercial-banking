package com.commercialbanking.user.web;

import com.commercialbanking.user.application.CompanyUserListException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Scoped to this controller until the shared error contract is integrated. */
@RestControllerAdvice(assignableTypes = CompanyUserListController.class)
public class CompanyUserListErrors {
    @ExceptionHandler(CompanyUserListException.class)
    ResponseEntity<Failure> listError(CompanyUserListException exception, HttpServletRequest request) {
        return error(exception.getStatus(), exception.getCode(), exception.getMessage(), request);
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<Failure> unauthenticated(HttpServletRequest request) {
        return error(401, "AUTHENTICATION_REQUIRED", "Authentication is required.", request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Failure> forbidden(HttpServletRequest request) {
        return error(403, "ACTION_FORBIDDEN", "This action is forbidden.", request);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<Failure> malformed(HttpServletRequest request) {
        return error(400, "REQUEST_MALFORMED", "Invalid list parameters or cursor.", request);
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Failure> unavailable(HttpServletRequest request) {
        return error(503, "DEPENDENCY_UNAVAILABLE", "Member information is unavailable.", request);
    }

    private ResponseEntity<Failure> error(int status, String code, String message, HttpServletRequest request) {
        return ResponseEntity.status(status).body(new Failure(
                new Detail(code, message, CompanyUserListController.correlationId(request))));
    }

    public record Failure(Detail error) {}
    public record Detail(String code, String message, String correlationId) {}
}
