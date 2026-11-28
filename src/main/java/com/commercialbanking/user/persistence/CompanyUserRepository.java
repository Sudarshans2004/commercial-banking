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


}
