package com.commercialbanking.keycloak.events;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Extracts the target session identifier from an
 * individual Keycloak administrative session deletion.
 *
 * Does not perform session revocation.
 */
public final class AdminSessionPathParser {

    // Accept exactly one safe session ID path segment.
    // Reject additional paths, query strings, encoded
    // characters and whitespace.
    private static final Pattern SESSION_PATH =
            Pattern.compile(
                    "sessions/([A-Za-z0-9_-]{1,512})"
            );

    private AdminSessionPathParser() {

        // Stateless utility class.
    }

    public static Optional<String> extractSessionId(
            String resourcePath
    ) {

        if (resourcePath == null
                || resourcePath.isBlank()
                || resourcePath.length() > 521) {

            return Optional.empty();
        }

        var matcher = SESSION_PATH.matcher(resourcePath);

        // matches() validates the complete resource path,
        // rather than finding a valid substring within it.
        if (!matcher.matches()) {

            return Optional.empty();
        }

        // Preserve the exact identifier. Session IDs
        // are opaque and must not be normalized.
        return Optional.of(matcher.group(1));
    }
}