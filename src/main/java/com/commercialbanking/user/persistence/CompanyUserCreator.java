package com.commercialbanking.user.persistence;

import com.commercialbanking.user.application.CreateCompanyUser;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Native insert uses V1 defaults;
 * subsequent JPA updates remain @Version managed.
 */
@Repository
public class CompanyUserCreator {

    @PersistenceContext
    private EntityManager entityManager;

    @Transactional(propagation = Propagation.MANDATORY)
    public void insert(
            UUID id,
            UUID companyId,
            String actorRef,
            Instant now,
            CreateCompanyUser request) {

        entityManager.createNativeQuery("""
                INSERT INTO public.company_user
                    (id, company_id, first_name, last_name,
                     username, email, phone,
                     status, mfa_status, created_by,
                     created_at, updated_at)
                VALUES (:id, :company, :first, :last,
                        :username, :email, :phone,
                        'INVITED', 'PENDING', :actor,
                        :created, :updated)
                """)
                .setParameter("id", id)
                .setParameter("company", companyId)
                .setParameter("first", request.firstName())
                .setParameter("last", request.lastName())
                .setParameter("username", request.username())
                .setParameter("email", request.email())
                .setParameter("phone", request.phone())
                .setParameter("actor", actorRef)
                .setParameter("created", now)
                .setParameter("updated", now)
                .executeUpdate();
    }
}