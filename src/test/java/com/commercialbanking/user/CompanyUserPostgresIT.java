package com.commercialbanking.user;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.commercialbanking.CommercialBankingApplication;
import com.commercialbanking.user.application.CompanyUserListException;
import com.commercialbanking.user.application.CompanyUserListService;
import com.commercialbanking.user.application.port.CompanyUserListAuthority;
import com.commercialbanking.user.persistence.CompanyUserRepository;
import jakarta.servlet.Filter;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Uses the real committed Flyway migrations and PostgreSQL. Run only against a
 * disposable database named d21_*_test with the banking_app role bootstrapped.
 */

class CompanyUserPostgresIT {
    @Test
    void mapsMergedSchemaAndListsOnlyCurrentTenantAcrossTiedKeys() throws Exception {
        // Fail explicitly when the dedicated integration database
// has not been configured instead of silently skipping tests.
        String url = System.getenv("D21_TEST_DB_URL");

        assertNotNull(
                url,
                "D21_TEST_DB_URL must be configured"
        );

        assertFalse(
                url.isBlank(),
                "D21_TEST_DB_URL must not be blank"
        );
        assertTrue(url.matches("jdbc:postgresql://[^/]+/d21_[a-z0-9_]+_test"),
                "Use a dedicated disposable D2.1 test database");
        String owner = System.getenv("D21_TEST_DB_OWNER");
        String ownerPassword =System.getenv("TEST_DB_OWNER_PASSWORD");
        // Require the expected migration owner for fixture administration.
        assertEquals(
                "banking_owner",
                owner,
                "Integration tests require the banking_owner role"
        );

        // Fail before starting Spring if credentials are missing.
        assertNotNull(ownerPassword, "TEST_DB_OWNER_PASSWORD is required");
        assertFalse(ownerPassword.isBlank());

        String runtimePassword = System.getenv("TEST_DB_PASSWORD");

        assertNotNull(runtimePassword, "TEST_DB_PASSWORD is required");
        assertFalse(runtimePassword.isBlank());

        var app = new SpringApplication(CommercialBankingApplication.class);
        CompanyUserListAuthority authority =
                mock(CompanyUserListAuthority.class);

        app.addInitializers(applicationContext -> {

            GenericApplicationContext context =
                    (GenericApplicationContext) applicationContext;

            context.registerBean(
                    "testCompanyListAuthority",
                    CompanyUserListAuthority.class,
                    () -> authority,
                    beanDefinition -> beanDefinition.setPrimary(true)
            );
        });
        try (var context = (ServletWebServerApplicationContext) app.run(
                "--server.port=0",

                // Use isolated test identity provider configuration.
                "--spring.profiles.active=test",

                // Connect to the dedicated D2.1 PostgreSQL database.
                "--spring.datasource.url=" + url,
                "--spring.datasource.username=banking_app",
                "--spring.datasource.password=" + runtimePassword,

                // Use the dedicated PostgreSQL integration database.
                "--spring.datasource.driver-class-name=org.postgresql.Driver",
                "--spring.jpa.properties.hibernate.dialect="
                        + "org.hibernate.dialect.PostgreSQLDialect",

                // Validate the existing schema without modifying it.
                "--spring.jpa.hibernate.ddl-auto=validate",

                // Flyway remains responsible for schema management.
                "--spring.flyway.enabled=true",
                "--spring.flyway.url=" + url,
                "--spring.flyway.user=" + owner,
                "--spring.flyway.password=" + ownerPassword,
                "--spring.flyway.clean-disabled=true",

                // Keep test sessions separate from development sessions.
                "--spring.data.redis.database=1"
        )) {

            UUID bank = UUID.randomUUID();
            UUID company = UUID.randomUUID();
            UUID foreign = UUID.randomUUID();
            try (Connection connection = DriverManager.getConnection(url, owner, ownerPassword)) {
                JdbcTemplate jdbc = new JdbcTemplate(new org.springframework.jdbc.datasource.SingleConnectionDataSource(
                        connection, true));
                seed(jdbc, bank, company, foreign);
                try {
                    var service = context.getBean(CompanyUserListService.class);
                    when(authority.requireActivePrimaryCompanyId()).thenReturn(company);
                    List<UUID> ids = new ArrayList<>();
                    String cursor = null;
                    do {
                        var page = service.list(null, null, 1, cursor);
                        assertEquals(1, page.data().size());
                        ids.add(page.data().getFirst().id());
                        cursor = page.nextCursor();
                    } while (cursor != null);
                    assertEquals(List.of(
                            UUID.fromString("00000000-0000-0000-0000-000000000001"),
                            UUID.fromString("7fffffff-ffff-ffff-ffff-ffffffffffff"),
                            UUID.fromString("80000000-0000-0000-0000-000000000001")), ids);
                    assertEquals(1, service.list("INVITED", "alice_", 25, null).data().size());
                    assertEquals(0, service.list("ACTIVE", null, 25, null).data().size());
                    assertEquals(0, service.list(null, "foreign", 25, null).data().size());
                    assertEquals(1L, service.list(null, null, 25, null).data().getFirst().version());
                    assertTrue(context.getBean(CompanyUserRepository.class)
                            .findByIdAndCompanyId(ids.getFirst(), foreign).isEmpty());

                    String oldCursor = service.list(null, null, 1, null).nextCursor();
                    when(authority.requireActivePrimaryCompanyId()).thenReturn(foreign);
                    assertEquals("foreign", service.list(null, null, 25, null).data().getFirst().username());
                    Assertions.assertEquals(400, assertThrows(CompanyUserListException.class,
                            () -> service.list(null, null, 1, oldCursor)).getStatus());
                    when(authority.requireActivePrimaryCompanyId()).thenThrow(new AccessDeniedException("blocked"));
                    assertThrows(AccessDeniedException.class, () -> service.list(null, null, 25, null));

                    // Unauthenticated requests must be rejected before reaching application authorization.
                    clearInvocations(authority);
                    MockMvcBuilders.webAppContextSetup(context)
                            .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                            .build().perform(get("/api/v1/company/users"))
                            .andExpect(status().isUnauthorized());

                    verifyNoInteractions(authority);
                    assertEquals(2, jdbc.queryForObject(
                            "select count(*) from flyway_schema_history where version in ('1','2') and success",
                            Integer.class));
                    verifyPrimaryAuthorization(
                            jdbc,
                            context.getBean(CompanyUserRepository.class),
                            company
                    );
                } finally {
                    jdbc.update("delete from company_user where company_id in (?,?)", company, foreign);
                    jdbc.update("delete from company where id in (?,?)", company, foreign);
                    jdbc.update("delete from bank where id = ?", bank);
                }
            }
        }
    }
    @Test
    void listsUsersOnlyForCurrentlyAuthorizedCompanyAdmin()
            throws Exception {

        // Fail explicitly when the dedicated integration database
// has not been configured instead of silently skipping tests.
        String url = System.getenv("D21_TEST_DB_URL");

        assertNotNull(
                url,
                "D21_TEST_DB_URL must be configured"
        );

        assertFalse(
                url.isBlank(),
                "D21_TEST_DB_URL must not be blank"
        );

        assertTrue(url.matches(
                        "jdbc:postgresql://[^/]+/d21_[a-z0-9_]+_test"),
                "Use a dedicated disposable D2.1 test database");

        String owner =
                System.getenv("D21_TEST_DB_OWNER");

        String ownerPassword =
                System.getenv("TEST_DB_OWNER_PASSWORD");
        // Require the expected migration owner for fixture administration.
        assertEquals(
                "banking_owner",
                owner,
                "Integration tests require the banking_owner role"
        );

// Fail before starting Spring if credentials are missing.
        assertNotNull(ownerPassword, "TEST_DB_OWNER_PASSWORD is required");
        assertFalse(ownerPassword.isBlank());

        String runtimePassword = System.getenv("TEST_DB_PASSWORD");

        assertNotNull(runtimePassword, "TEST_DB_PASSWORD is required");
        assertFalse(runtimePassword.isBlank());

        var app = new SpringApplication(
                CommercialBankingApplication.class);

        try (var context = (ServletWebServerApplicationContext) app.run(
                "--server.port=0",

                // Use isolated test identity provider configuration.
                "--spring.profiles.active=test",

                // Connect to the dedicated D2.1 PostgreSQL database.
                "--spring.datasource.url=" + url,
                "--spring.datasource.username=banking_app",
                "--spring.datasource.password=" + runtimePassword,

                // Use the dedicated PostgreSQL integration database.
                "--spring.datasource.driver-class-name=org.postgresql.Driver",
                "--spring.jpa.properties.hibernate.dialect="
                        + "org.hibernate.dialect.PostgreSQLDialect",

                // Validate the existing schema without modifying it.
                "--spring.jpa.hibernate.ddl-auto=validate",

                // Flyway remains responsible for schema management.
                "--spring.flyway.enabled=true",
                "--spring.flyway.url=" + url,
                "--spring.flyway.user=" + owner,
                "--spring.flyway.password=" + ownerPassword,
                "--spring.flyway.clean-disabled=true",

                // Keep test sessions separate from development sessions.
                "--spring.data.redis.database=1"
        )) {

            UUID bank = UUID.randomUUID();
            UUID company = UUID.randomUUID();
            UUID foreign = UUID.randomUUID();

            String issuer = context.getEnvironment()
                    .getRequiredProperty(
                            "app.identity.company.issuer-uri");

            String bankIssuer = context.getEnvironment()
                    .getRequiredProperty(
                            "app.identity.bank-staff.issuer-uri");

            try (Connection connection =
                         DriverManager.getConnection(
                                 url, owner, ownerPassword)) {

                JdbcTemplate jdbc = new JdbcTemplate(
                        new org.springframework.jdbc.datasource
                                .SingleConnectionDataSource(
                                connection, true));

                try {

                    seed(jdbc, bank, company, foreign);

                    UUID adminA = UUID.fromString(
                            "00000000-0000-0000-0000-000000000001");

                    UUID ordinaryUser = UUID.fromString(
                            "80000000-0000-0000-0000-000000000001");

                    UUID adminB = jdbc.queryForObject("""
                        SELECT id
                        FROM public.company_user
                        WHERE company_id = ?
                          AND username = 'foreign'
                        """, UUID.class, foreign);

                    String subjectA = UUID.randomUUID().toString();
                    String subjectB = UUID.randomUUID().toString();
                    String ordinarySubject =
                            UUID.randomUUID().toString();

                    activateUser(jdbc, adminA, issuer, subjectA);
                    activateUser(jdbc, adminB, issuer, subjectB);

                    activateUser(
                            jdbc, ordinaryUser,
                            issuer, ordinarySubject);

                    UUID bindingA =
                            assignPrimaryRole(jdbc, company, adminA);

                    assignPrimaryRole(jdbc, foreign, adminB);

                    var service = context.getBean(
                            CompanyUserListService.class);

                    // Authorization assertions will be added here.
                    authenticate(issuer, subjectA);

                    var resultA = service.list(null, null, 25, null);

                    assertEquals(3, resultA.data().size());

                    assertTrue(resultA.data().stream()
                            .noneMatch(user ->
                                    user.username().equals("foreign")));

                    String cursorA =
                            service.list(null, null, 1, null).nextCursor();

                    assertNotNull(cursorA);
                    authenticate(issuer, subjectB);

                    var resultB = service.list(null, null, 25, null);

                    assertEquals(1, resultB.data().size());

                    assertEquals("foreign",
                            resultB.data().getFirst().username());
                    assertEquals(400, assertThrows(
                            CompanyUserListException.class,
                            () -> service.list(null, null, 1, cursorA)
                    ).getStatus());
                    authenticate(issuer, ordinarySubject);

                    assertThrows(
                            AccessDeniedException.class,
                            () -> service.list(null, null, 25, null));
                    authenticate(issuer, "unknown-subject");

                    assertThrows(
                            AccessDeniedException.class,
                            () -> service.list(null, null, 25, null));
                    authenticate(bankIssuer, subjectA);

                    assertThrows(
                            AccessDeniedException.class,
                            () -> service.list(null, null, 25, null));
                    authenticate(issuer, subjectA);

                    jdbc.update("""
                            UPDATE public.company_user
                            SET status = 'SUSPENDED'
                            WHERE id = ?
                            """, adminA);

                    assertThrows(
                            AccessDeniedException.class,
                            () -> service.list(null, null, 25, null));

                    jdbc.update("""
                            UPDATE public.company_user
                            SET status = 'ACTIVE'
                            WHERE id = ?
                            """, adminA);

                    jdbc.update("""
                            UPDATE public.company_user
                            SET status = 'DEACTIVATED',
                            deactivated_at = now()
                            WHERE id = ?
                            """, adminA);

                    assertThrows(
                            AccessDeniedException.class,
                            () -> service.list(null, null, 25, null));

                    jdbc.update("""
                            UPDATE public.company_user
                            SET status = 'ACTIVE',
                            deactivated_at = NULL
                            WHERE id = ?
                            """, adminA);

                    jdbc.update("""
                            UPDATE public.company
                            SET digital_status = 'SUSPENDED'
                            WHERE id = ?
                            """, company);

                    assertThrows(
                            AccessDeniedException.class,
                            () -> service.list(null, null, 25, null));

                    jdbc.update("""
                            UPDATE public.company
                            SET digital_status = 'ACTIVE'
                            WHERE id = ?
                            """, company);

                    jdbc.update("""
                            UPDATE public.company_user
                            SET mfa_status = 'RESET_REQUIRED'
                            WHERE id = ?
                            """, adminA);

                    jdbc.update("""
                            UPDATE public.company_user
                            SET mfa_status = 'PENDING'
                            WHERE id = ?
                            """, adminA);

                    assertThrows(
                            AccessDeniedException.class,
                            () -> service.list(null, null, 25, null));

                    assertThrows(
                            AccessDeniedException.class,
                            () -> service.list(null, null, 25, null));

                    jdbc.update("""
                            UPDATE public.company_user
                            SET mfa_status = 'RESET_REQUIRED'
                            WHERE id = ?
                            """, adminA);

                    assertThrows(
                            AccessDeniedException.class,
                            () -> service.list(null, null, 25, null));
                    jdbc.update("""
                            UPDATE public.user_role
                            SET status = 'ENDED'
                            WHERE id = ?
                            """, bindingA);
                    assertThrows(
                            AccessDeniedException.class,
                            () -> service.list(null, null, 1, cursorA));

                    assertThrows(
                            AccessDeniedException.class,
                            () -> service.list(null, null, 25, null));

                } finally {

                    SecurityContextHolder.clearContext();

                    jdbc.update("""
                        DELETE FROM public.user_role
                        WHERE company_id IN (?, ?)
                        """, company, foreign);

                    jdbc.update("""
                        DELETE FROM public.company_user
                        WHERE company_id IN (?, ?)
                        """, company, foreign);

                    jdbc.update("""
                        DELETE FROM public.company
                        WHERE id IN (?, ?)
                        """, company, foreign);

                    jdbc.update("""
                        DELETE FROM public.bank
                        WHERE id = ?
                        """, bank);
                }
            }
        }
    }

    private void seed(JdbcTemplate jdbc, UUID bank, UUID company, UUID foreign) {
        jdbc.update("""
                insert into bank(id, bank_code, legal_name, support_email, created_by, created_at, updated_at)
                values (?, ?, 'Test Bank', 'support@example.test', 'test', now(), now())
                """, bank, bank.toString().substring(0, 16).toUpperCase(java.util.Locale.ROOT));
        for (UUID tenant : List.of(company, foreign)) {
            jdbc.update("""
                    insert into company(id, bank_id, customer_ref, legal_name, entity_type, contact_name,
                    contact_email, representative_ref, relationship_status, digital_status,
                    activated_at, created_by, created_at, updated_at)
                    values (?, ?, ?, 'Test Company', 'LLC', 'Test', 'contact@example.test', 'verified-test',
                    'APPROVED', 'ACTIVE', now(), 'test', now(), now())
                    """, tenant, bank, tenant.toString());
        }
        insertMember(jdbc, company, "00000000-0000-0000-0000-000000000001", "alice_1");
        insertMember(jdbc, company, "7fffffff-ffff-ffff-ffff-ffffffffffff", "aliceX");
        insertMember(jdbc, company, "80000000-0000-0000-0000-000000000001", "bob");
        insertMember(jdbc, foreign, UUID.randomUUID().toString(), "foreign");
    }

    private void insertMember(JdbcTemplate jdbc, UUID company, String id, String username) {
        jdbc.update("""
                insert into company_user(id,company_id,first_name,last_name,username,email,
                mfa_status,status,created_by,created_at,updated_at)
                values (?,?,'Test','Member',?,'member@example.test','PENDING','INVITED','test',
                '2026-11-26T00:00:00Z','2026-11-26T00:00:00Z')
                """, UUID.fromString(id), company, username);
    }
    private void verifyPrimaryAuthorization(
            JdbcTemplate jdbc,
            CompanyUserRepository repository,
            UUID companyId) {

        UUID userId = UUID.fromString(
                "00000000-0000-0000-0000-000000000001");

        UUID bindingId = UUID.randomUUID();

        String issuer =
                "http://localhost:8180/realms/company";

        String subject = UUID.randomUUID().toString();

        // Activate the existing test member.
        jdbc.update("""
            UPDATE public.company_user
            SET identity_issuer = ?,
                subject_ref = ?,
                status = 'ACTIVE',
                mfa_status = 'ENROLLED',
                activated_at = now(),
                updated_at = now()
            WHERE id = ? AND company_id = ?
            """, issuer, subject, userId, companyId);

        // Active member without primary role must be denied.
        assertTrue(repository
                .findAuthorizedPrimaryCompanyId(issuer, subject)
                .isEmpty());

        try {

            // Assign the protected primary role.
            assertEquals(1, jdbc.update("""
                INSERT INTO public.user_role (
                    id, company_id, user_id, role_id,
                    binding_kind, appointment_ref,
                    status, created_by,
                    created_at, updated_at
                )
                SELECT ?, ?, ?, id,
                       'PRIMARY', 'test-appointment',
                       'CURRENT', 'test', now(), now()
                FROM public.role
                WHERE role_code = 'COMPANY_ADMIN'
                """, bindingId, companyId, userId));

            // Valid primary administrator.
            assertEquals(companyId,
                    repository.findAuthorizedPrimaryCompanyId(
                            issuer, subject).orElseThrow());

            // Wrong identity provider.
            assertTrue(repository.findAuthorizedPrimaryCompanyId(
                    "http://localhost:8180/realms/bank-staff",
                    subject).isEmpty());

            // Unknown subject.
            assertTrue(repository.findAuthorizedPrimaryCompanyId(
                    issuer, "unknown-subject").isEmpty());

            // Suspended administrator.
            jdbc.update("""
                UPDATE public.company_user
                SET status = 'SUSPENDED'
                WHERE id = ?
                """, userId);

            assertTrue(repository
                    .findAuthorizedPrimaryCompanyId(issuer, subject)
                    .isEmpty());

            // Reactivate the administrator.
            jdbc.update("""
                UPDATE public.company_user
                SET status = 'ACTIVE'
                WHERE id = ?
                """, userId);

            // Suspend the company.
            jdbc.update("""
                UPDATE public.company
                SET digital_status = 'SUSPENDED'
                WHERE id = ?
                """, companyId);

            assertTrue(repository
                    .findAuthorizedPrimaryCompanyId(issuer, subject)
                    .isEmpty());

            // Reactivate the company.
            jdbc.update("""
                UPDATE public.company
                SET digital_status = 'ACTIVE'
                WHERE id = ?
                """, companyId);

            // End the administrator's primary role binding.
            jdbc.update("""
                UPDATE public.user_role
                SET status = 'ENDED'
                WHERE id = ?
                """, bindingId);

            assertTrue(repository
                    .findAuthorizedPrimaryCompanyId(issuer, subject)
                    .isEmpty());

        } finally {

            // Remove synthetic role binding before member cleanup.
            jdbc.update("""
                DELETE FROM public.user_role
                WHERE id = ?
                """, bindingId);
        }
    }
    private void authenticate(String issuer, String subject) {

        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .issuer(issuer)
                .subject(subject)
                .build();

        JwtAuthenticationToken authentication =
                new JwtAuthenticationToken(jwt, List.of());

        SecurityContextHolder.getContext()
                .setAuthentication(authentication);
    }
    private void activateUser(
            JdbcTemplate jdbc,
            UUID userId,
            String issuer,
            String subject) {

        assertEquals(1, jdbc.update("""
            UPDATE public.company_user
            SET identity_issuer = ?,
                subject_ref = ?,
                status = 'ACTIVE',
                mfa_status = 'ENROLLED',
                activated_at = now(),
                updated_at = now()
            WHERE id = ?
            """, issuer, subject, userId));
    }
    private UUID assignPrimaryRole(
            JdbcTemplate jdbc,
            UUID companyId,
            UUID userId) {

        UUID bindingId = UUID.randomUUID();

        assertEquals(1, jdbc.update("""
            INSERT INTO public.user_role (
                id, company_id, user_id,
                role_id, binding_kind,
                appointment_ref, status,
                created_by, created_at, updated_at
            )
            SELECT ?, ?, ?, id,
                   'PRIMARY',
                   'test-appointment',
                   'CURRENT',
                   'test', now(), now()
            FROM public.role
            WHERE role_code = 'COMPANY_ADMIN'
            """, bindingId, companyId, userId));

        return bindingId;
    }
}