package com.commercialbanking.bank.web;

import com.commercialbanking.bank.application.CompanyNotFoundException;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;
import jakarta.persistence.OptimisticLockException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Handles application errors from bank administration endpoints.
 *
 * <p>Converts known exceptions into HTTP responses so clients can
 * distinguish missing companies, denied access, and concurrent updates.</p>
 *
 * <p>This advice applies to BankAdministrationController.</p>
 */
@RestControllerAdvice(assignableTypes = BankAdministrationController.class)
public class BankAdministrationErrors {

    /**
     * Returns HTTP 404 when a company cannot be found within the
     * authenticated bank administrator's bank scope.
     */
    @ExceptionHandler(CompanyNotFoundException.class)
    public ResponseEntity<Void> handleCompanyNotFound(
            CompanyNotFoundException exception
    ) {
        return ResponseEntity.notFound().build();
    }

    /**
     * Returns HTTP 409 when the submitted version is stale or another
     * transaction updates the entity before this transaction completes.
     *
     * <p>Handles both the explicit JPA exception and Spring's translated
     * persistence exception.</p>
     */
    @ExceptionHandler({
            OptimisticLockException.class,
            OptimisticLockingFailureException.class
    })
    public ResponseEntity<Void> handleConcurrentUpdate(
            RuntimeException exception
    ) {
        return ResponseEntity.status(HttpStatus.CONFLICT).build();
    }

    /**
     * Returns HTTP 403 when application-level bank administrator
     * verification rejects the current identity.
     */
    @ExceptionHandler(UnauthorizedBankAdminException.class)
    public ResponseEntity<Void> handleUnauthorizedBankAdmin(
            UnauthorizedBankAdminException exception
    ) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    }
}