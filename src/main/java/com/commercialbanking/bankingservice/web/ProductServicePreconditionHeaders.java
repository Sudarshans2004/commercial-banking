package com.commercialbanking.bankingservice.web;

import com.commercialbanking.bankingservice.domain.policy.ProductServicePrecondition;

import com.commercialbanking.common.web.ResourceVersionHeaders;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Parses conditional HTTP headers for product-service
 * compatibility creation and maintenance.
 *
 * Requirements:
 * FR-037 - Concurrent update protection.
 * BR-037 - Resource version enforcement.
 *
 * Exactly one conditional mutation mode is supported:
 *
 * If-None-Match: *  -> create-only
 * If-Match: "1"    -> version-checked update
 */
public final class ProductServicePreconditionHeaders {

    /*
     * Accept only the create-only wildcard.
     *
     * Optional HTTP spaces and horizontal tabs are
     * permitted around the value.
     */
    private static final Pattern CREATE_ONLY =
            Pattern.compile("[ \\t]*\\*[ \\t]*");

    private ProductServicePreconditionHeaders() {

        // Stateless HTTP parsing utility.
    }

    /**
     * Converts complete conditional header values
     * into a validated application precondition.
     *
     * Never silently select one header when both
     * conditional mutation modes are present.
     */
    public static ProductServicePrecondition parse(

            List<String> ifMatch,

            List<String> ifNoneMatch

    ) {

        boolean hasIfMatch =
                ifMatch != null
                        && !ifMatch.isEmpty();

        boolean hasIfNoneMatch =
                ifNoneMatch != null
                        && !ifNoneMatch.isEmpty();

        /*
         * Conflicting conditional mutation modes
         * represent a malformed request.
         */
        if (hasIfMatch && hasIfNoneMatch) {

            throw BankServiceRequestException.malformed();
        }

        /*
         * First creation requires exactly one
         * If-None-Match wildcard.
         *
         * Multiple values, concrete tags and
         * weak tags are not supported.
         */
        if (hasIfNoneMatch) {

            if (ifNoneMatch.size() != 1
                    || ifNoneMatch.getFirst() == null
                    || !CREATE_ONLY.matcher(
                    ifNoneMatch.getFirst()
            ).matches()) {

                throw BankServiceRequestException.malformed();
            }

            return ProductServicePrecondition.forCreation();
        }

        /*
         * Reuse the existing shared version parser.
         *
         * Missing If-Match produces the existing
         * MissingIfMatchException.
         *
         * Invalid If-Match produces the existing
         * InvalidIfMatchException.
         */
        long expectedVersion =
                ResourceVersionHeaders.parseIfMatch(
                        ifMatch
                );

        return ProductServicePrecondition.forUpdate(
                expectedVersion
        );
    }
}