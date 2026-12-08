package com.commercialbanking.user.application.port;

import java.util.UUID;

public interface CompanyUserListAuthority {
    UUID requireActivePrimaryCompanyId();
}
