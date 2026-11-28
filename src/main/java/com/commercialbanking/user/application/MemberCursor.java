package com.commercialbanking.user.application;

import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.UUID;

@Component
public class MemberCursor {
    private static final int TOKEN_BYTES = 49;

    public String encode(UUID companyId, MemberListQuery query, UUID anchorId) {
        ByteBuffer bytes = ByteBuffer.allocate(TOKEN_BYTES);
        bytes.put((byte) 1).putLong(anchorId.getMostSignificantBits())
                .putLong(anchorId.getLeastSignificantBits()).put(fingerprint(companyId, query));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.array());
    }

    public UUID decode(String token, UUID companyId, MemberListQuery query) {
        if (token.length() != 66 || !token.matches("[A-Za-z0-9_-]+")) {
            throw CompanyUserListException.malformed();
        }
        try {
            byte[] raw = Base64.getUrlDecoder().decode(token);
            if (raw.length != TOKEN_BYTES
                    || !Base64.getUrlEncoder().withoutPadding().encodeToString(raw).equals(token)) {
                throw CompanyUserListException.malformed();
            }
            ByteBuffer bytes = ByteBuffer.wrap(raw);
            if (bytes.get() != 1) {
                throw CompanyUserListException.malformed();
            }
            UUID anchor = new UUID(bytes.getLong(), bytes.getLong());
            byte[] digest = new byte[32];
            bytes.get(digest);
            if (!MessageDigest.isEqual(digest, fingerprint(companyId, query))) {
                throw CompanyUserListException.malformed();
            }
            return anchor;
        } catch (IllegalArgumentException exception) {
            throw CompanyUserListException.malformed();
        }
    }

    private byte[] fingerprint(UUID companyId, MemberListQuery query) {
        String scope = companyId + "\n" + query.status() + "\n" + query.search();
        try {
            return MessageDigest.getInstance("SHA-256").digest(scope.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
