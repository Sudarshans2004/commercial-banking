package com.commercialbanking.common.web;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Shared HTTP resource version handling for mutable
 * banking resources.
 *
 * Converts If-Match headers into persisted resource
 * versions and formats strong response ETags.
 *
 * Related requirements: FR-037, BR-037 and AT-037.
 */
public final class ResourceVersionHeaders {

    // Accept exactly one quoted positive decimal version.
    // Optional HTTP spaces and tabs are permitted.
    private static final Pattern STRONG_VERSION =
            Pattern.compile(
                    "[ \\t]*\"([1-9][0-9]{0,18})\"[ \\t]*"
            );

    private ResourceVersionHeaders() {
    }

    /**
     * Extracts the expected resource version from
     * the supplied If-Match header values.
     *
     * Missing and malformed preconditions are distinguished
     * so the HTTP layer can return 428 and 400 respectively.
     *
     * @param values complete If-Match header values
     * @return expected persisted resource version
     */
    public static long parseIfMatch(List<String> values) {

        if (values == null || values.isEmpty()) {

            throw new MissingIfMatchException();
        }

        // Reject multiple values to ensure that every
        // mutation specifies one exact resource version.
        if (values.size() != 1
                || values.getFirst() == null) {

            throw new InvalidIfMatchException();
        }

        var matcher =
                STRONG_VERSION.matcher(values.getFirst());

        if (!matcher.matches()) {

            throw new InvalidIfMatchException();
        }

        try {

            return Long.parseLong(matcher.group(1));

        } catch (NumberFormatException exception) {

            // Reject numbers exceeding the supported
            // Java Long and PostgreSQL BIGINT range.
            throw new InvalidIfMatchException();
        }
    }

    /**
     * Formats a persisted resource version as a strong ETag.
     *
     * @param version persisted resource version
     * @return quoted HTTP entity tag
     */
    public static String formatETag(long version) {

        if (version < 1) {

            throw new IllegalArgumentException(
                    "Persisted resource version is required"
            );
        }

        return "\"" + version + "\"";
    }

    /**
     * Indicates that a required update precondition
     * was not supplied by the client.
     *
     * Intended HTTP status: 428.
     */
    public static final class MissingIfMatchException
            extends RuntimeException {

        public MissingIfMatchException() {

            super("If-Match header is required");
        }
    }

    /**
     * Indicates that the supplied version precondition
     * does not match the supported API convention.
     *
     * Intended HTTP status: 400.
     */
    public static final class InvalidIfMatchException
            extends RuntimeException {

        public InvalidIfMatchException() {

            super(
                    "If-Match must contain one strong resource version"
            );
        }
    }
}