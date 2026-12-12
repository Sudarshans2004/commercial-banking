package com.commercialbanking.bankingservice.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class ProductServiceCompatibilityCommandTest {

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAcceptSupportedDecisions(boolean supported) {

        var command = new ProductServiceCompatibilityCommand(

                supported,

                "Approved compatibility decision"
        );

        assertEquals(supported, command.supported());

        assertEquals(
                "Approved compatibility decision",
                command.reason()
        );
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "abc", "abcd"})
    void shouldRejectInvalidReason(String reason) {

        assertThrowsExactly(

                IllegalArgumentException.class,

                () -> new ProductServiceCompatibilityCommand(
                        true,
                        reason
                )
        );
    }

    @Test
    void shouldRejectOversizedReason() {

        assertThrowsExactly(

                IllegalArgumentException.class,

                () -> new ProductServiceCompatibilityCommand(
                        true,
                        "a".repeat(241)
                )
        );
    }

    @Test
    void shouldRejectNullCharacter() {

        assertThrowsExactly(

                IllegalArgumentException.class,

                () -> new ProductServiceCompatibilityCommand(
                        true,
                        "Invalid\0reason"
                )
        );
    }

    @Test
    void shouldRejectMalformedUnicode() {

        assertThrowsExactly(

                IllegalArgumentException.class,

                () -> new ProductServiceCompatibilityCommand(
                        true,
                        "Invalid " + (char) 0xD800
                )
        );
    }

    @Test
    void shouldPreserveExactAuditReason() {

        String reason = "  Approved compatibility decision  ";

        var command =
                new ProductServiceCompatibilityCommand(
                        false,
                        reason
                );

        assertEquals(reason, command.reason());
    }
}