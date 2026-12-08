package com.commercialbanking.user.application;

import jakarta.validation.constraints.Email;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Locale;

/** The five documented A11 creation fields, normalized before validation. */
public record CreateCompanyUser(
        @NotBlank @Size(max = 70) String firstName,
        @NotBlank @Size(max = 70) String lastName,
        @NotBlank @Pattern(regexp = "[A-Za-z0-9._-]{3,64}") String username,
        @NotBlank @Email @Size(max = 254) String email,
        @Pattern(regexp = "\\+[1-9][0-9]{1,14}") String phone) {

    public CreateCompanyUser {
        firstName = trim(firstName);
        lastName = trim(lastName);
        username = trim(username);
        email = normalizeEmail(email);
        phone = trim(phone);
    }

    @JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported member field");
    }

    private static String trim(String value) {
        return value == null ? null : value.strip();
    }

    private static String normalizeEmail(String value) {
        String normalized = trim(value);
        if (normalized == null) return null;
        int separator = normalized.lastIndexOf('@');
        if (separator < 0) return normalized;
        return normalized.substring(0, separator + 1)
                + normalized.substring(separator + 1).toLowerCase(Locale.ROOT);
    }
}