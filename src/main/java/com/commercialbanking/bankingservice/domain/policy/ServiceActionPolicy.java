package com.commercialbanking.bankingservice.domain.policy;

import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Defines the approved service/action combinations
 * for Release 1.0.
 *
 * References:
 * SRS Section 3.3
 * FR-007, BR-007, FR-022 and FR-023.
 *
 * Service permissions are exact atomic permissions.
 * Wildcard or prefix-based authorization is prohibited.
 */
public final class ServiceActionPolicy {

    private static final Map<BankServiceCode, Set<String>>
            APPROVED_PERMISSIONS = Map.of(

            BankServiceCode.BALANCE,
            Set.of("BALANCE.VIEW"),

            BankServiceCode.STATEMENTS,
            Set.of(
                    "STATEMENTS.VIEW",
                    "STATEMENTS.DOWNLOAD"
            ),

            BankServiceCode.REPORTING,
            Set.of(
                    "REPORTING.VIEW",
                    "REPORTING.DOWNLOAD"
            ),

            BankServiceCode.HISTORY,
            Set.of("HISTORY.VIEW"),

            BankServiceCode.ALERTS,
            Set.of("ALERTS.VIEW")
    );

    private ServiceActionPolicy() {
    }

    /**
     * Returns the approved permission ceiling for a service.
     *
     * Returned sets are immutable.
     */
    public static Set<String> approvedPermissions(
            BankServiceCode serviceCode,
            BankServiceScope scope
    ) {

        if (serviceCode == null) {

            throw new IllegalArgumentException(
                    "Service code is required"
            );
        }

        // COMPANY scope is reserved for an approved
        // future extension, not a launch service.
        if (scope != BankServiceScope.ACCOUNT) {

            throw new IllegalArgumentException(
                    "Unsupported service scope"
            );
        }

        Set<String> permissions =
                APPROVED_PERMISSIONS.get(serviceCode);

        if (permissions == null) {

            throw new IllegalArgumentException(
                    "Unsupported service code"
            );
        }

        return permissions;
    }

    /**
     * Validates one exact permission mapping.
     *
     * Permission code and scope must originate from
     * the trusted database permission catalog.
     */
    public static void validatePermission(
            BankServiceCode serviceCode,
            BankServiceScope serviceScope,
            String permissionCode,
            String permissionScope
    ) {

        Set<String> approved =
                approvedPermissions(
                        serviceCode,
                        serviceScope
                );

        // Permission scope must match service scope.
        if (!serviceScope.name().equals(permissionScope)) {

            throw new IllegalArgumentException(
                    "Permission scope does not match service scope"
            );
        }

        // Exact matching prevents wildcard permissions,
        // foreign service actions and administrative actions.
        if (permissionCode == null
                || !approved.contains(permissionCode)) {

            throw new IllegalArgumentException(
                    "Unsupported service permission"
            );
        }
    }

    /**
     * Validates the complete launch action set.
     *
     * Proposed Release 1.0 policy:
     * use the complete fixed action set for each service.
     *
     * Partial or individually removable action sets
     * require a separately reviewed lifecycle design.
     */
    public static void validateActionSet(
            BankServiceCode serviceCode,
            BankServiceScope scope,
            Collection<String> permissionCodes
    ) {

        Set<String> approved =
                approvedPermissions(
                        serviceCode,
                        scope
                );

        if (permissionCodes == null
                || permissionCodes.isEmpty()) {

            throw new IllegalArgumentException(
                    "Service permissions are required"
            );
        }

        Set<String> validated = new HashSet<>();

        for (String permissionCode : permissionCodes) {

            if (permissionCode == null
                    || !approved.contains(permissionCode)) {

                throw new IllegalArgumentException(
                        "Unsupported service permission"
                );
            }

            // Do not silently normalize duplicate input.
            if (!validated.add(permissionCode)) {

                throw new IllegalArgumentException(
                        "Duplicate service permission"
                );
            }
        }

        if (!validated.equals(approved)) {

            throw new IllegalArgumentException(
                    "Incomplete service action set"
            );
        }
    }
}