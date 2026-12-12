package com.commercialbanking.bankingservice.web;

import com.commercialbanking.common.web.ApiErrorCode;

import com.commercialbanking.common.web.ResourceVersionHeaders
        .InvalidIfMatchException;

import com.commercialbanking.common.web.ResourceVersionHeaders
        .MissingIfMatchException;

import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the conditional HTTP contract before
 * requests reach the compatibility application service.
 */
class ProductServicePreconditionHeadersTest {

    /**
     * First PUT creation accepts only a wildcard,
     * with optional HTTP whitespace.
     */
    @ParameterizedTest
    @ValueSource(strings = {

            "*",

            " * ",

            "\t*\t"
    })
    void shouldAcceptCreateOnlyPrecondition(
            String header
    ) {

        var result =
                ProductServicePreconditionHeaders.parse(

                        List.of(),

                        List.of(header)
                );

        assertTrue(result.createOnly());

        assertNull(result.expectedVersion());
    }

    /**
     * Existing compatibility maintenance requires
     * a strong positive numeric version.
     */
    @Test
    void shouldAcceptVersionCheckedUpdate() {

        var result =
                ProductServicePreconditionHeaders.parse(

                        List.of("\"12\""),

                        List.of()
                );

        assertFalse(result.createOnly());

        assertEquals(
                12L,
                result.expectedVersion()
        );
    }

    /**
     * Every compatibility mutation requires
     * a conditional precondition.
     */
    @Test
    void shouldRejectMissingPreconditions() {

        assertThrowsExactly(

                MissingIfMatchException.class,

                () -> ProductServicePreconditionHeaders.parse(

                        List.of(),

                        List.of()
                )
        );
    }

    /**
     * Null header collections represent absent
     * conditional headers.
     */
    @Test
    void shouldRejectNullHeaderCollections() {

        assertThrowsExactly(

                MissingIfMatchException.class,

                () -> ProductServicePreconditionHeaders.parse(

                        null,

                        null
                )
        );
    }

    /**
     * A request cannot specify both creation
     * and update modes simultaneously.
     */
    @Test
    void shouldRejectConflictingPreconditions() {

        var failure = assertThrowsExactly(

                BankServiceRequestException.class,

                () -> ProductServicePreconditionHeaders.parse(

                        List.of("\"1\""),

                        List.of("*")
                )
        );

        assertEquals(

                ApiErrorCode.REQUEST_MALFORMED,

                failure.getErrorCode()
        );
    }

    /**
     * If-None-Match accepts only one wildcard.
     *
     * Concrete ETags, weak tags and comma-separated
     * values are outside the supported PUT contract.
     */
    @ParameterizedTest
    @ValueSource(strings = {

            "",

            " ",

            "\"1\"",

            "1",

            "W/\"1\"",

            "*, *",

            "*, \"1\"",

            "**"
    })
    void shouldRejectInvalidCreateOnlyHeader(
            String header
    ) {

        var failure = assertThrowsExactly(

                BankServiceRequestException.class,

                () -> ProductServicePreconditionHeaders.parse(

                        List.of(),

                        List.of(header)
                )
        );

        assertEquals(

                ApiErrorCode.REQUEST_MALFORMED,

                failure.getErrorCode()
        );
    }

    @Test
    void shouldRejectDuplicateCreateOnlyHeaders() {

        var failure = assertThrowsExactly(

                BankServiceRequestException.class,

                () -> ProductServicePreconditionHeaders.parse(

                        List.of(),

                        List.of("*", "*")
                )
        );

        assertEquals(

                ApiErrorCode.REQUEST_MALFORMED,

                failure.getErrorCode()
        );
    }

    @Test
    void shouldRejectNullCreateOnlyHeaderValue() {

        assertThrowsExactly(

                BankServiceRequestException.class,

                () -> ProductServicePreconditionHeaders.parse(

                        List.of(),

                        Arrays.asList((String) null)
                )
        );
    }

    /**
     * The existing shared parser must continue
     * rejecting unsupported update preconditions.
     */
    @ParameterizedTest
    @ValueSource(strings = {

            "",

            "*",

            "1",

            "\"0\"",

            "\"-1\"",

            "\"01\"",

            "W/\"1\"",

            "\"1\", \"2\"",

            "\"9223372036854775808\""
    })
    void shouldRejectInvalidUpdateHeader(
            String header
    ) {

        assertThrowsExactly(

                InvalidIfMatchException.class,

                () -> ProductServicePreconditionHeaders.parse(

                        List.of(header),

                        List.of()
                )
        );
    }

    @Test
    void shouldRejectDuplicateUpdateHeaders() {

        assertThrowsExactly(

                InvalidIfMatchException.class,

                () -> ProductServicePreconditionHeaders.parse(

                        List.of("\"1\"", "\"1\""),

                        List.of()
                )
        );
    }
}