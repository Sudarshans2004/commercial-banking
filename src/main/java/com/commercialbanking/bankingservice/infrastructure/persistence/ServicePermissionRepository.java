package com.commercialbanking.bankingservice.infrastructure.persistence;

import com.commercialbanking.bankingservice.domain.ServicePermission;

import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for explicit bank service/action associations.
 *
 * A service-permission association defines an action
 * supported by the service. It does not represent
 * a company user's effective entitlement.
 *
 * Requirements:
 * FR-007, FR-019, FR-022 and FR-023.
 */
public interface ServicePermissionRepository
        extends Repository<ServicePermission, UUID> {

    /**
     * Persists an approved service/action association.
     *
     * Service creation and permission mappings must
     * participate in the same application transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    ServicePermission saveAndFlush(
            ServicePermission servicePermission
    );

    /**
     * Retrieves the permission mappings belonging
     * to one service within the authorized bank.
     *
     * A foreign service identifier must not expose
     * another bank's supported actions.
     */
    List<ServicePermission>
    findAllByServiceIdAndBankIdOrderByPermissionIdAsc(
            UUID serviceId,
            UUID bankId
    );

    /**
     * Resolves an exact service/action association.
     *
     * Used by future provisioning and entitlement
     * validation workflows.
     */
    Optional<ServicePermission>
    findByServiceIdAndBankIdAndPermissionId(
            UUID serviceId,
            UUID bankId,
            UUID permissionId
    );

    /**
     * Checks whether a particular permission is
     * associated with the specified bank-owned service.
     */
    boolean existsByServiceIdAndBankIdAndPermissionId(
            UUID serviceId,
            UUID bankId,
            UUID permissionId
    );
    /**
     * Read-only projection of the actual fixed permission
     * associated with a bank service.
     *
     * Keeps permission code and scope together.
     */
    interface PermissionView {

        String getPermissionCode();

        String getPermissionScope();
    }

    /**
     * Retrieves actual persisted service/action mappings.
     *
     * Bank scope is applied before returning permission data.
     * The fixed permission catalog is accessed read-only.
     *
     * Never infer supported actions from a service code alone.
     */
    @Query(value = """
        SELECT
            p.permission_code AS "permissionCode",
            p.scope AS "permissionScope"
        FROM public.service_permission sp
        JOIN public.permission p
            ON p.id = sp.permission_id
        WHERE sp.service_id = :serviceId
          AND sp.bank_id = :bankId
        ORDER BY p.permission_code ASC
        """, nativeQuery = true)
    List<PermissionView> findPermissionViews(
            @Param("serviceId") UUID serviceId,
            @Param("bankId") UUID bankId
    );
    /**
     * Read-only representation of one authoritative
     * permission catalog record.
     *
     * The identifier, code and scope must originate
     * from the same database row.
     */
    interface FixedPermissionView {

        UUID getPermissionId();

        String getPermissionCode();

        String getPermissionScope();
    }

    /**
     * Resolves an exact atomic permission from the
     * existing fixed V2 permission catalog.
     *
     * The permission catalog is global and read-only
     * for the application runtime role.
     *
     * This method does not authorize a permission
     * for a particular bank or service.
     *
     * The application service must separately validate
     * service compatibility and authenticated bank scope.
     */
    @Query(value = """
        SELECT
            p.id AS "permissionId",
            p.permission_code AS "permissionCode",
            p.scope AS "permissionScope"
        FROM public.permission p
        WHERE p.permission_code = :permissionCode
        """, nativeQuery = true)
    Optional<FixedPermissionView> findFixedPermissionByCode(
            @Param("permissionCode") String permissionCode
    );
}