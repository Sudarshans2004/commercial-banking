package com.commercialbanking.user.application;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Shared resource-specific ETag format for company members.
 *
 * Binding the version to the member ID prevents an ETag
 * belonging to one member from authorizing another member's
 * mutation.
 */
final class MemberVersionTag {

    private static final Pattern STRONG_TAG =
            Pattern.compile(
                    "\"[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}"
                            + "[0-9a-f]{12}-v[1-9][0-9]{0,18}\""
            );

    private MemberVersionTag() {
    }

    /**
     * Reject weak, wildcard and malformed entity tags.
     */
    static boolean isStrong(String value) {

        return value != null
                && STRONG_TAG.matcher(value).matches();
    }

    /**
     * Preserve the existing company member ETag format.
     */
    static String format(UUID memberId, long version) {

        return "\"" + memberId + "-v" + version + "\"";
    }
}