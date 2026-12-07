package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.AccountTypeFamily;
import com.commercialbanking.account.web.dto.AccountTypeCreateRequest;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for canonical account product creation commands.
 *
 * Verifies normalization, deterministic digest generation
 * and detection of changed business inputs.
 *
 * Related requirements: FR-002 and FR-041.
 */
class AccountTypeCreateCommandTest {

    private static final Logger log =
            LoggerFactory.getLogger(
                    AccountTypeCreateCommandTest.class
            );

    /**
     * Verifies normalization of product code and display name.
     */
    @Test
    void normalizesProductCreationFields() {

        AccountTypeCreateRequest request =
                new AccountTypeCreateRequest(
                        " COMM_DDA ",
                        AccountTypeFamily.DDA,
                        " Commercial Checking ",
                        false,
                        "Create product catalog"
                );

        AccountTypeCreateCommand command =
                AccountTypeCreateCommand.from(request);

        assertEquals("COMM_DDA", command.productCode());
        assertEquals("Commercial Checking", command.displayName());
        assertFalse(command.interestBearing());

        log.info("Canonical product normalization verified");
    }

    /**
     * Verifies that equivalent normalized requests
     * generate the same body digest.
     */
    @Test
    void equivalentRequestsProduceIdenticalDigests() {

        AccountTypeCreateCommand first = originalCommand();

        AccountTypeCreateCommand second =
                new AccountTypeCreateCommand(
                        " COMM_DDA ",
                        AccountTypeFamily.DDA,
                        " Commercial Checking ",
                        false,
                        "Create product catalog"
                );

        assertArrayEquals(
                first.bodyDigest(),
                second.bodyDigest()
        );

        assertEquals(32, first.bodyDigest().length);

        log.info("Equivalent command digest verified");
    }

    /**
     * Verifies that changing any business input field
     * changes the canonical command digest.
     */
    @Test
    void changedBusinessFieldsProduceDifferentDigests() {

        AccountTypeCreateCommand original = originalCommand();

        List<AccountTypeCreateCommand> changedCommands =
                List.of(

                        // Changed product code.
                        new AccountTypeCreateCommand(
                                "COMM_DDA_PLUS",
                                original.family(),
                                original.displayName(),
                                original.interestBearing(),
                                original.reason()
                        ),

                        // Changed product family.
                        new AccountTypeCreateCommand(
                                original.productCode(),
                                AccountTypeFamily.SAVINGS,
                                original.displayName(),
                                original.interestBearing(),
                                original.reason()
                        ),

                        // Changed display name.
                        new AccountTypeCreateCommand(
                                original.productCode(),
                                original.family(),
                                "Business Checking",
                                original.interestBearing(),
                                original.reason()
                        ),

                        // Changed interest-bearing attribute.
                        new AccountTypeCreateCommand(
                                original.productCode(),
                                original.family(),
                                original.displayName(),
                                true,
                                original.reason()
                        ),

                        // Changed audit justification.
                        new AccountTypeCreateCommand(
                                original.productCode(),
                                original.family(),
                                original.displayName(),
                                original.interestBearing(),
                                "Updated justification"
                        )
                );

        for (AccountTypeCreateCommand changed : changedCommands) {

            assertFalse(Arrays.equals(
                    original.bodyDigest(),
                    changed.bodyDigest()
            ));
        }

        log.info("All business field changes detected");
    }

    /**
     * Verifies that a missing interest-bearing attribute
     * is not silently converted to false.
     */
    @Test
    void rejectsMissingInterestBearingAttribute() {

        AccountTypeCreateRequest request =
                new AccountTypeCreateRequest(
                        "COMM_DDA",
                        AccountTypeFamily.DDA,
                        "Commercial Checking",
                        null,
                        "Create product catalog"
                );

        assertThrows(
                NullPointerException.class,
                () -> AccountTypeCreateCommand.from(request)
        );

        log.info("Missing interest-bearing attribute rejected");
    }

    /**
     * Creates a valid synthetic canonical command.
     *
     * @return original product creation command
     */
    private AccountTypeCreateCommand originalCommand() {

        return new AccountTypeCreateCommand(
                "COMM_DDA",
                AccountTypeFamily.DDA,
                "Commercial Checking",
                false,
                "Create product catalog"
        );
    }
}