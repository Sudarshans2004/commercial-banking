package com.commercialbanking.user.application;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

final class MemberCreationDigest {
    private MemberCreationDigest() {}

    static byte[] key(String key) {
        return digest().digest(key.getBytes(StandardCharsets.UTF_8));
    }

    static byte[] body(CreateCompanyUser request) {
        MessageDigest digest = digest();

        add(digest, "company-user-create-v1");
        add(digest, request.firstName());
        add(digest, request.lastName());
        add(digest, request.username().toLowerCase(Locale.ROOT));
        add(digest, request.email());
        add(digest, request.phone());

        return digest.digest();
    }

    private static void add(MessageDigest digest, String value) {
        byte[] bytes = value == null
                ? new byte[0]
                : value.getBytes(StandardCharsets.UTF_8);

        digest.update(ByteBuffer.allocate(4)
                .putInt(value == null ? -1 : bytes.length)
                .array());

        digest.update(bytes);
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 unavailable", exception);
        }
    }
}