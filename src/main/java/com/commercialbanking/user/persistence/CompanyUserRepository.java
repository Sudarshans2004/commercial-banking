package com.commercialbanking.user.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.Repository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CompanyUserRepository
        extends Repository<CompanyUserEntity, UUID>, CompanyUserListing {

    Optional<CompanyUserEntity> findByIdAndCompanyId(UUID id, UUID companyId);
    @Query(value = """
        SELECT cu.company_id
        FROM public.company_user cu

        JOIN public.company c
            ON c.id = cu.company_id

        JOIN public.user_role ur
            ON ur.user_id = cu.id
            AND ur.company_id = cu.company_id

        JOIN public.role r
            ON r.id = ur.role_id

        JOIN public.role_permission rp
            ON rp.role_id = r.id

        JOIN public.permission p
            ON p.id = rp.permission_id

        WHERE cu.identity_issuer = :issuer
          AND cu.subject_ref = :subject
          AND cu.status = 'ACTIVE'
          AND cu.mfa_status = 'ENROLLED'

          AND c.relationship_status = 'APPROVED'
          AND c.digital_status = 'ACTIVE'

          AND ur.binding_kind = 'PRIMARY'
          AND ur.status = 'CURRENT'

          AND r.role_code = 'COMPANY_ADMIN'
          AND r.role_kind = 'PRIMARY'

          AND p.permission_code = 'USER.MANAGE'
          AND p.scope = 'COMPANY'
        """, nativeQuery = true)
    Optional<UUID> findAuthorizedPrimaryCompanyId(
            @Param("issuer") String issuer,
            @Param("subject") String subject);
    /**
     * Revalidates the company's eligibility for member creation
     * and locks its row until the command transaction completes.
     */
    @Query(value = """
        SELECT c.bank_id
        FROM public.company c
        WHERE c.id = :companyId
          AND c.relationship_status = 'APPROVED'
          AND c.digital_status = 'ACTIVE'
        FOR SHARE OF c
        """, nativeQuery = true)
    Optional<UUID> lockActiveCompany(
            @Param("companyId") UUID companyId);
    /**
     * Revalidates and locks the authenticated administrator's
     * membership and MFA enrollment until the command completes.
     *
     * Acquire a write-compatible row lock before profile editing
     * to prevent concurrent administrator self-edit transactions
     * from acquiring shared locks and attempting lock upgrades.
     *
     * Commands using the same administrator are serialized.
     * Company and primary role authorization remain protected
     * by their existing shared locks.
     */
    @Query(value = """
    SELECT cu.id
    FROM public.company_user cu
    WHERE cu.company_id = :companyId
      AND cu.identity_issuer = :issuer
      AND cu.subject_ref = :subject
      AND cu.status = 'ACTIVE'
      AND cu.mfa_status = 'ENROLLED'
    FOR NO KEY UPDATE OF cu
    """, nativeQuery = true)
    Optional<UUID> lockActiveMember(
            @Param("companyId") UUID companyId,
            @Param("issuer") String issuer,
            @Param("subject") String subject);
    /**
     * Requires the current protected primary administrator
     * binding and its USER.MANAGE permission.
     *
     * Lock the mutable role binding so authority cannot be
     * withdrawn concurrently with member creation.
     */
    @Query(value = """
        SELECT ur.id
        FROM public.user_role ur

        JOIN public.role r
            ON r.id = ur.role_id

        JOIN public.role_permission rp
            ON rp.role_id = r.id

        JOIN public.permission p
            ON p.id = rp.permission_id

        WHERE ur.company_id = :companyId
          AND ur.user_id = :userId
          AND ur.binding_kind = 'PRIMARY'
          AND ur.status = 'CURRENT'

          AND r.role_code = 'COMPANY_ADMIN'
          AND r.role_kind = 'PRIMARY'

          AND p.permission_code = 'USER.MANAGE'
          AND p.scope = 'COMPANY'

        FOR SHARE OF ur
        """, nativeQuery = true)
    Optional<UUID> lockPrimaryUserManagementBinding(
            @Param("companyId") UUID companyId,
            @Param("userId") UUID userId);


}
