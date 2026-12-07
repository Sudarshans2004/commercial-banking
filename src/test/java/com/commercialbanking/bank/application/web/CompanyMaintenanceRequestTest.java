package com.commercialbanking.bank.application.web;

import com.commercialbanking.bank.web.CompanyMaintenanceRequest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Validates requests for FR-004 Company Maintenance.
 *
 * <p>Checks version requirements and address completeness using the
 * same Bean Validation annotations applied by the controller.</p>
 */
class CompanyMaintenanceRequestTest {

    private static ValidatorFactory validatorFactory;
    private static Validator validator;

    @BeforeAll
    static void setUpValidator() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        validator = validatorFactory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        validatorFactory.close();
    }

    /**
     * Allows a profile update that omits both addresses.
     */
    @Test
    void omittedAddresses_areValid() {
        CompanyMaintenanceRequest request = profileRequest(1L);

        assertTrue(validator.validate(request).isEmpty());
    }

    /**
     * Accepts an explicitly supplied version zero, matching the
     * version currently produced by the project's Hibernate mapping.
     */
    @Test
    void versionZero_isValid() {
        assertTrue(validator.validate(profileRequest(0L)).isEmpty());
    }

    @Test
    void missingVersion_isRejected() {
        assertInvalidProperty(profileRequest(null), "expectedVersion");
    }

    @Test
    void negativeVersion_isRejected() {
        assertInvalidProperty(profileRequest(-1L), "expectedVersion");
    }

    /**
     * Accepts complete business and mailing addresses.
     * A second street line is optional.
     */
    @Test
    void completeAddresses_areValid() {
        CompanyMaintenanceRequest request = new CompanyMaintenanceRequest(
                "ABC Mfg", "Jane Doe", "jane@abc.com", "+12125550999",

                UUID.randomUUID(),
                "456 New St", null, "Boston", "MA", "02101",

                null,
                "PO Box 1000", null, "New York", "NY", "10001-1234",

                1L
        );

        assertTrue(validator.validate(request).isEmpty());
    }

    /**
     * An address ID identifies the address but does not supply
     * the required replacement details.
     */
    @Test
    void businessAddressIdOnly_isRejected() {
        CompanyMaintenanceRequest request = new CompanyMaintenanceRequest(
                "ABC Mfg", "Jane Doe", "jane@abc.com", "+12125550999",

                UUID.randomUUID(), null, null, null, null, null,
                null, null, null, null, null, null,

                1L
        );

        assertInvalidProperty(request, "businessAddressComplete");
    }

    /**
     * Detects a partial update even when street1 and addressId
     * are both omitted.
     */
    @Test
    void mailingCityOnly_isRejected() {
        CompanyMaintenanceRequest request = new CompanyMaintenanceRequest(
                "ABC Mfg", "Jane Doe", "jane@abc.com", "+12125550999",

                null, null, null, null, null, null,
                null, null, null, "Boston", null, null,

                1L
        );

        assertInvalidProperty(request, "mailingAddressComplete");
    }

    @Test
    void invalidBusinessState_isRejected() {
        CompanyMaintenanceRequest request = new CompanyMaintenanceRequest(
                "ABC Mfg", "Jane Doe", "jane@abc.com", "+12125550999",

                null, "456 New St", null, "Boston", "ZZ", "02101",
                null, null, null, null, null, null,

                1L
        );

        assertInvalidProperty(request, "businessStateCode");
    }

    @Test
    void invalidMailingPostalCode_isRejected() {
        CompanyMaintenanceRequest request = new CompanyMaintenanceRequest(
                "ABC Mfg", "Jane Doe", "jane@abc.com", "+12125550999",

                null, null, null, null, null, null,
                null, "PO Box 1000", null, "New York", "NY", "123",

                1L
        );

        assertInvalidProperty(request, "mailingPostalCode");
    }

    @Test
    void invalidPhone_isRejected() {
        CompanyMaintenanceRequest request = new CompanyMaintenanceRequest(
                "ABC Mfg", "Jane Doe", "jane@abc.com", "2125550999",

                null, null, null, null, null, null,
                null, null, null, null, null, null,

                1L
        );

        assertInvalidProperty(request, "contactPhone");
    }

    private CompanyMaintenanceRequest profileRequest(Long version) {
        return new CompanyMaintenanceRequest(
                "ABC Mfg",
                "Jane Doe",
                "jane@abc.com",
                "+12125550999",

                null, null, null, null, null, null,
                null, null, null, null, null, null,

                version
        );
    }

    /**
     * Checks the specific property so an unrelated validation failure
     * cannot make the test pass.
     */
    private void assertInvalidProperty(
            CompanyMaintenanceRequest request,
            String property
    ) {
        var violations = validator.validate(request);

        assertTrue(
                violations.stream().anyMatch(
                        violation -> property.equals(
                                violation.getPropertyPath().toString()
                        )
                ),
                () -> "Expected a violation for " + property
                        + ", but received " + violations
        );
    }
}