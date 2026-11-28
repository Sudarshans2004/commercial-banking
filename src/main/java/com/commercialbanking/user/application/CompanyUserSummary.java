package com.commercialbanking.user.application;

import java.util.UUID;
import com.commercialbanking.user.persistence.CompanyUserEntity;

public record CompanyUserSummary(UUID id, String firstName, String lastName,
                                 String username, String status, Long version) {
    public static CompanyUserSummary from(CompanyUserEntity member) {
        return new CompanyUserSummary(member.getId(), member.getFirstName(),
                member.getLastName(), member.getUsername(), member.getStatus(), member.getVersion());
    }
}
