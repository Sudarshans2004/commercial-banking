package com.commercialbanking.bank.infrastructure.persistence;

import com.commercialbanking.bank.domain.Company;
import com.commercialbanking.bank.domain.CompanyAddress;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.OptimisticLockException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.transaction.AfterTransaction;
import static org.junit.jupiter.api.Assertions.*;
/**
 * PostgreSQL integration tests for company persistence.
 *
 * Verifies company registration, address relationships,
 * initial entity versions and database integrity against
 * the actual Flyway-managed PostgreSQL schema.
 */
@SpringBootTest
@ActiveProfiles("integration")
@Transactional
class CompanyPersistenceIT {

    /**
     * Records diagnostic information for integration tests
     * without exposing sensitive banking information.
     */
    private static final Logger log =
            LoggerFactory.getLogger(CompanyPersistenceIT.class);

    // Existing fields and test methods.


    @Autowired
    private CompanyRepository companyRepository;
    /**
     * Tracks the synthetic company created during a test
     * so its removal can be verified after transaction rollback.
     */
    private UUID rollbackVerificationCompanyId;
    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final UUID BANK_ID = UUID.fromString(
            "10000000-0000-0000-0000-000000000001"
    );

    @Test
    void registration_persistsCompanyAndBothAddresses() {

        // Verify isolated database and runtime user.
        assertEquals(
                "banking_test",
                jdbcTemplate.queryForObject(
                        "SELECT current_database()", String.class)
        );

        assertEquals(
                "banking_app",
                jdbcTemplate.queryForObject(
                        "SELECT current_user", String.class)
        );

        Instant now = Instant.now();

        UUID companyId = UUID.randomUUID();
        UUID businessAddressId = UUID.randomUUID();
        UUID mailingAddressId = UUID.randomUUID();

        CompanyAddress businessAddress =
                CompanyAddress.createBusiness(
                        businessAddressId,
                        null,
                        "123 Industrial Blvd",
                        "Suite 400",
                        "New York",
                        "NY",
                        "10001",
                        now
                );

        CompanyAddress mailingAddress =
                CompanyAddress.createMailing(
                        mailingAddressId,
                        null,
                        "456 Business Avenue",
                        null,
                        "New York",
                        "NY",
                        "10002",
                        now
                );

        Company company = Company.register(
                companyId,
                BANK_ID,
                "CUST-IT-" + UUID.randomUUID(),
                "Integration Test Company LLC",
                "IT Company",
                null,
                Company.EntityType.LLC,
                "REP-IT-001",
                "Test Representative",
                "contact@example.com",
                "+12125550123",
                businessAddress,
                mailingAddress,
                "integration-test",
                now
        );

        companyRepository.saveAndFlush(company);

        entityManager.clear();

        Company reloaded = companyRepository
                .findByIdAndBankId(companyId, BANK_ID)
                .orElseThrow();

        assertNotNull(reloaded.getBusinessAddress());
        assertNotNull(reloaded.getMailingAddress());

        assertAll(
                () -> assertEquals(
                        BANK_ID, reloaded.getBankId()),

                () -> assertEquals(
                        Company.DigitalStatus.PENDING,
                        reloaded.getDigitalStatus()),

                () -> assertEquals(
                        1L, reloaded.getVersion()),

                () -> assertEquals(
                        businessAddressId,
                        reloaded.getBusinessAddress().getId()),

                () -> assertEquals(
                        mailingAddressId,
                        reloaded.getMailingAddress().getId()),

                () -> assertEquals(
                        companyId,
                        reloaded.getBusinessAddress().getCompanyId()),

                () -> assertEquals(
                        companyId,
                        reloaded.getMailingAddress().getCompanyId()),

                () -> assertEquals(
                        1L,
                        reloaded.getBusinessAddress().getVersion()),

                () -> assertEquals(
                        1L,
                        reloaded.getMailingAddress().getVersion()),

                () -> assertEquals(
                        "US",
                        reloaded.getBusinessAddress().getCountryCode()),

                () -> assertEquals(
                        "NY",
                        reloaded.getBusinessAddress().getStateCode())
        );

        Integer addressCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.company_address
                WHERE company_id = ?
                """,
                Integer.class,
                companyId
        );

        assertEquals(2, addressCount);

        // Record successful verification after all assertions pass.
        log.info("Company persistence verification passed");
        log.info("Business and mailing address verification passed");
        log.info("Initial entity version verification passed");
        log.info("Company address ownership verification passed");

        // Confirm that exactly two address records were persisted.
        log.info("Persisted address count: {}", addressCount);
    }
    /**
     * Creates and persists a synthetic company for maintenance tests.
     *
     * Uses the existing integration test bank fixture.
     * A business address is always created, while the mailing
     * address is created only when requested.
     *
     * Reloads the company from PostgreSQL to ensure subsequent
     * tests operate on persisted data rather than cached objects.
     *
     * @param includeMailingAddress whether to create a mailing address
     * @return the persisted and reloaded company
     */
    private Company createPersistedCompany(
            boolean includeMailingAddress
    ) {
        // Prevent accidental execution against the development database.
        assertEquals(
                "banking_test",
                jdbcTemplate.queryForObject(
                        "SELECT current_database()", String.class)
        );

        assertEquals(
                "banking_app",
                jdbcTemplate.queryForObject(
                        "SELECT current_user", String.class)
        );

        Instant now = Instant.now();
        UUID companyId = UUID.randomUUID();
// Track the synthetic company for post-rollback verification.
        this.rollbackVerificationCompanyId = companyId;
        // Create the mandatory business address.
        CompanyAddress businessAddress =
                CompanyAddress.createBusiness(
                        UUID.randomUUID(),
                        null,
                        "123 Industrial Blvd",
                        null,
                        "New York",
                        "NY",
                        "10001",
                        now
                );

        CompanyAddress mailingAddress = null;

        // Mailing addresses are optional during registration.
        if (includeMailingAddress) {
            mailingAddress = CompanyAddress.createMailing(
                    UUID.randomUUID(),
                    null,
                    "456 Business Avenue",
                    null,
                    "New York",
                    "NY",
                    "10002",
                    now
            );
        }

        // Generate unique synthetic customer data for each test.
        Company company = Company.register(
                companyId,
                BANK_ID,
                "CUST-IT-" + UUID.randomUUID(),
                "Integration Test Company LLC",
                "IT Company",
                null,
                Company.EntityType.LLC,
                "REP-IT-001",
                "Test Representative",
                "contact@example.com",
                "+12125550123",
                businessAddress,
                mailingAddress,
                "integration-test",
                now
        );

        // Execute INSERT statements against PostgreSQL.
        companyRepository.saveAndFlush(company);

        // Remove cached entities from the persistence context.
        entityManager.clear();

        // Reload the company using the existing bank-scoped query.
        return companyRepository
                .findByIdAndBankId(companyId, BANK_ID)
                .orElseThrow();
    }
    /**
     * Verifies that company maintenance updates an existing mailing
     * address without replacing the company or its address records.
     *
     * Confirms that Hibernate increments versions only for modified
     * entities and preserves immutable customer ownership information.
     *
     * Related requirements: FR-004, BR-004 and partial AT-004.
     */
    @Test
    void maintenance_updatesMailingAddressAndPreservesIdentity() {

        Company company = createPersistedCompany(true);

        // Capture the original company and address identities.
        UUID companyId = company.getId();
        String customerRef = company.getCustomerRef();

        UUID businessAddressId =
                company.getBusinessAddress().getId();

        UUID mailingAddressId =
                company.getMailingAddress().getId();

        Long originalCompanyVersion = company.getVersion();

        Long originalBusinessVersion =
                company.getBusinessAddress().getVersion();

        Long originalMailingVersion =
                company.getMailingAddress().getVersion();

        Long originalEpoch = company.getEpoch();

        // Use a later timestamp to guarantee a meaningful update.
        Instant updatedAt = company.getUpdatedAt().plusSeconds(1);

        CompanyAddress mailingAddress =
                company.getMailingAddress();

        // Correct the existing address rather than creating a new one.
        mailingAddress.updateDetails(
                "789 Updated Business Avenue",
                "Suite 200",
                "Boston",
                "MA",
                "02108",
                updatedAt
        );

        // Update the company using its current optimistic lock version.
        company.updateProfile(
                "Updated IT Company",
                company.getContactName(),
                company.getContactEmail(),
                company.getContactPhone(),
                company.getBusinessAddress(),
                mailingAddress,
                "integration-test",
                updatedAt,
                originalCompanyVersion
        );

        // Flush the UPDATE statements to PostgreSQL.
        companyRepository.saveAndFlush(company);

        // Clear cached entities and verify the actual database state.
        entityManager.clear();

        Company reloaded = companyRepository
                .findByIdAndBankId(companyId, BANK_ID)
                .orElseThrow();

        assertAll(
                // Company identity and ownership must remain unchanged.
                () -> assertEquals(companyId, reloaded.getId()),

                () -> assertEquals(BANK_ID, reloaded.getBankId()),

                () -> assertEquals(
                        customerRef, reloaded.getCustomerRef()),

                // The editable company profile must be updated.
                () -> assertEquals(
                        "Updated IT Company", reloaded.getDbaName()),

                // Both original address identities must be preserved.
                () -> assertEquals(
                        businessAddressId,
                        reloaded.getBusinessAddress().getId()),

                () -> assertEquals(
                        mailingAddressId,
                        reloaded.getMailingAddress().getId()),

                // Verify the corrected mailing address.
                () -> assertEquals(
                        "Boston",
                        reloaded.getMailingAddress().getCity()),

                () -> assertEquals(
                        "MA",
                        reloaded.getMailingAddress().getStateCode()),

                () -> assertEquals(
                        "02108",
                        reloaded.getMailingAddress().getPostalCode()),

                // Modified company and mailing address versions increase.
                () -> assertEquals(
                        originalCompanyVersion + 1,
                        reloaded.getVersion()),

                () -> assertEquals(
                        originalMailingVersion + 1,
                        reloaded.getMailingAddress().getVersion()),

                // Unmodified business address keeps its original version.
                () -> assertEquals(
                        originalBusinessVersion,
                        reloaded.getBusinessAddress().getVersion()),

                // Profile maintenance must not change authorization epoch.
                () -> assertEquals(
                        originalEpoch, reloaded.getEpoch())
        );

        // Confirm that maintenance did not create duplicate addresses.
        Integer addressCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.company_address
                WHERE company_id = ?
                """,
                Integer.class,
                companyId
        );

        assertEquals(2, addressCount);

        log.info("Company maintenance verification passed");
        log.info("Original company and address identities preserved");

        log.info(
                "Company version: {} -> {}",
                originalCompanyVersion,
                reloaded.getVersion()
        );

        log.info(
                "Mailing address version: {} -> {}",
                originalMailingVersion,
                reloaded.getMailingAddress().getVersion()
        );

        log.info("Business address version remains unchanged");
        log.info("Authorization epoch remains unchanged");
    }
    /**
     * Verifies that maintenance can add a mailing address to a company
     * that was originally registered with only a business address.
     *
     * Confirms cascade persistence, correct company ownership,
     * preservation of the business address and initial version of 1.
     */
    @Test
    void maintenance_addsPreviouslyAbsentMailingAddress() {

        // Register a company without a mailing address.
        Company company = createPersistedCompany(false);

        UUID companyId = company.getId();

        UUID businessAddressId =
                company.getBusinessAddress().getId();

        Long originalVersion = company.getVersion();

        assertNull(company.getMailingAddress());

        Instant updatedAt = company.getUpdatedAt().plusSeconds(1);

        UUID mailingAddressId = UUID.randomUUID();

        // Create a new mailing address owned by the existing company.
        CompanyAddress mailingAddress =
                CompanyAddress.createMailing(
                        mailingAddressId,
                        companyId,
                        "500 Mailing Avenue",
                        null,
                        "Chicago",
                        "IL",
                        "60601",
                        updatedAt
                );

        // Attach the new mailing address through the aggregate root.
        company.updateProfile(
                company.getDbaName(),
                company.getContactName(),
                company.getContactEmail(),
                company.getContactPhone(),
                company.getBusinessAddress(),
                mailingAddress,
                "integration-test",
                updatedAt,
                originalVersion
        );

        // Cascade persistence should insert the new mailing address.
        companyRepository.saveAndFlush(company);

        entityManager.clear();

        Company reloaded = companyRepository
                .findByIdAndBankId(companyId, BANK_ID)
                .orElseThrow();

        assertNotNull(reloaded.getMailingAddress());

        assertAll(
                // Preserve the existing business address.
                () -> assertEquals(
                        businessAddressId,
                        reloaded.getBusinessAddress().getId()),

                // Verify the newly created mailing address.
                () -> assertEquals(
                        mailingAddressId,
                        reloaded.getMailingAddress().getId()),

                () -> assertEquals(
                        companyId,
                        reloaded.getMailingAddress().getCompanyId()),

                // New entities must start with version 1.
                () -> assertEquals(
                        1L,
                        reloaded.getMailingAddress().getVersion()),

                // The company itself has been modified.
                () -> assertEquals(
                        originalVersion + 1,
                        reloaded.getVersion())
        );

        Integer addressCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.company_address
                WHERE company_id = ?
                """,
                Integer.class,
                companyId
        );

        assertEquals(2, addressCount);

        log.info("New mailing address persistence verification passed");
        log.info("Existing business address preserved");
        log.info("Persisted address count: {}", addressCount);
    }
    /**
     * Verifies that company maintenance rejects an outdated
     * expected version before modifying the company profile.
     *
     * Prevents an administrator from overwriting newer data
     * using an older copy of the company profile.
     */
    @Test
    void maintenance_rejectsStaleExpectedVersion() {

        Company company = createPersistedCompany(true);

        Long staleVersion = company.getVersion();

        Instant updatedAt = company.getUpdatedAt().plusSeconds(1);

        // Apply the first valid update.
        company.updateProfile(
                "First Valid Update",
                company.getContactName(),
                company.getContactEmail(),
                company.getContactPhone(),
                company.getBusinessAddress(),
                company.getMailingAddress(),
                "integration-test",
                updatedAt,
                staleVersion
        );

        companyRepository.saveAndFlush(company);

        assertEquals(staleVersion + 1, company.getVersion());

        // Attempt another update using the original, outdated version.
        assertThrows(
                OptimisticLockException.class,
                () -> company.updateProfile(
                        "Stale Update",
                        company.getContactName(),
                        company.getContactEmail(),
                        company.getContactPhone(),
                        company.getBusinessAddress(),
                        company.getMailingAddress(),
                        "integration-test",
                        updatedAt.plusSeconds(1),
                        staleVersion
                )
        );

        UUID companyId = company.getId();

        entityManager.clear();

        Company reloaded = companyRepository
                .findByIdAndBankId(companyId, BANK_ID)
                .orElseThrow();

        // Verify that the rejected request did not overwrite valid data.
        assertEquals(
                "First Valid Update", reloaded.getDbaName());

        assertEquals(
                staleVersion + 1, reloaded.getVersion());

        log.info("Stale expected version correctly rejected");
        log.info("Previously saved company profile preserved");
    }
    /**
     * Verifies Hibernate's database-level optimistic locking.
     *
     * Simulates a stale managed entity by advancing the database
     * version directly through JDBC while Hibernate retains its
     * original version.
     *
     * Hibernate must reject the subsequent stale UPDATE operation.
     * All changes are rolled back after the test.
     *
     * This is a controlled version-conflict simulation, not a
     * simultaneous two-transaction concurrency test.
     */
    @Test
    void optimisticLocking_rejectsStaleDatabaseUpdate() {

        Company company = createPersistedCompany(true);

        Long originalVersion = company.getVersion();

        Instant updatedAt = company.getUpdatedAt().plusSeconds(1);

        // Advance the database version without refreshing the JPA entity.
        int affectedRows = jdbcTemplate.update(
                """
                UPDATE public.company
                SET dba_name = ?,
                    updated_at = ?,
                    version = version + 1
                WHERE id = ?
                  AND version = ?
                """,
                "Newer Database Update",
                java.sql.Timestamp.from(updatedAt),
                company.getId(),
                originalVersion
        );

        assertEquals(1, affectedRows);

        // Hibernate still holds the original version in memory.
        assertEquals(originalVersion, company.getVersion());

        // Modify the stale managed entity.
        company.updateProfile(
                "Outdated Hibernate Update",
                company.getContactName(),
                company.getContactEmail(),
                company.getContactPhone(),
                company.getBusinessAddress(),
                company.getMailingAddress(),
                "integration-test",
                updatedAt.plusSeconds(1),
                originalVersion
        );

        // Hibernate's UPDATE must fail because the database version
        // no longer matches the version held by the managed entity.
        assertThrows(
                OptimisticLockException.class,
                () -> entityManager.flush()
        );

        // Do not perform further database operations after this exception.
        // The test transaction will be rolled back automatically.
        log.info("Database-level optimistic lock conflict detected");
    }
    /**
     * Executes a database operation that is expected to fail.
     *
     * Verifies the PostgreSQL SQLSTATE and, when supplied,
     * the exact database constraint responsible for the failure.
     *
     * This ensures that a test passes for the intended database
     * violation rather than an unrelated SQL or connection error.
     *
     * @param expectedSqlState expected PostgreSQL error code
     * @param expectedConstraint expected constraint name, or null
     * @param operation database operation expected to fail
     */
    private void assertDatabaseViolation(
            String expectedSqlState,
            String expectedConstraint,
            Runnable operation
    ) {
        // Spring translates JDBC errors into DataAccessException.
        DataAccessException exception = assertThrows(
                DataAccessException.class,
                operation::run
        );

        // Retrieve the original PostgreSQL driver exception.
        PSQLException cause = assertInstanceOf(
                PSQLException.class,
                exception.getMostSpecificCause()
        );

        // Verify that PostgreSQL rejected the operation
        // for the expected reason.
        assertEquals(expectedSqlState, cause.getSQLState());

        // Verify the exact constraint when its name is known.
        if (expectedConstraint != null) {
            assertNotNull(cause.getServerErrorMessage());

            assertEquals(
                    expectedConstraint,
                    cause.getServerErrorMessage().getConstraint()
            );
        }

        // Log only safe diagnostic information.
        log.info(
                "Database rejection verified: SQLSTATE={}, constraint={}",
                expectedSqlState,
                expectedConstraint
        );
    }
    /**
     * Verifies that the same customer reference cannot be
     * registered twice within the same bank.
     *
     * Tests the database uniqueness constraint independently
     * of CompanyRegistrationService validation.
     *
     * Related requirements: FR-003, BR-003 and AT-003.
     */
    @Test
    void constraints_rejectDuplicateCompanyCustomerReference() {

        Company existing = createPersistedCompany(true);

        UUID duplicateCompanyId = UUID.randomUUID();

        // Copy an existing valid company using a different primary key.
        // Retain its bank ID and customer reference to deliberately
        // violate the bank/customer uniqueness constraint.
        assertDatabaseViolation(
                "23505",
                "uq_company_bank_customer",
                () -> jdbcTemplate.update(
                        """
                        INSERT INTO public.company (
                            id,
                            bank_id,
                            customer_ref,
                            legal_name,
                            entity_type,
                            contact_name,
                            contact_email,
                            representative_ref,
                            relationship_status,
                            digital_status,
                            created_by,
                            created_at,
                            updated_at,
                            version,
                            epoch
                        )
                        SELECT
                            ?,
                            bank_id,
                            customer_ref,
                            legal_name,
                            entity_type,
                            contact_name,
                            contact_email,
                            representative_ref,
                            relationship_status,
                            digital_status,
                            created_by,
                            created_at,
                            updated_at,
                            version,
                            epoch
                        FROM public.company
                        WHERE id = ?
                        """,
                        duplicateCompanyId,
                        existing.getId()
                )
        );
    }
    /**
     * Verifies that a company cannot have multiple addresses
     * with the same address kind.
     *
     * A company may contain one BUSINESS address and one
     * MAILING address, but duplicate kinds are prohibited.
     */
    @Test
    void constraints_rejectDuplicateBusinessAddress() {

        Company company = createPersistedCompany(true);

        // Attempt to insert another BUSINESS address for the
        // same company using a different address primary key.
        assertDatabaseViolation(
                "23505",
                "uq_company_address_kind",
                () -> jdbcTemplate.update(
                        """
                        INSERT INTO public.company_address (
                            id,
                            company_id,
                            kind,
                            street_1,
                            city,
                            state_code,
                            postal_code,
                            country_code,
                            created_at,
                            updated_at,
                            version
                        )
                        VALUES (
                            ?, ?, 'BUSINESS',
                            '100 Duplicate Avenue',
                            'New York',
                            'NY',
                            '10001',
                            'US',
                            now(),
                            now(),
                            1
                        )
                        """,
                        UUID.randomUUID(),
                        company.getId()
                )
        );
    }
    /**
     * Verifies that a company cannot reference a bank
     * that does not exist in the database.
     *
     * Protects referential integrity between the BANK
     * and COMPANY tables.
     */
    @Test
    void constraints_rejectUnknownBankReference() {

        Company company = createPersistedCompany(true);

        UUID unknownBankId = UUID.randomUUID();

        // Confirm that the generated bank ID does not exist.
        Integer bankCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.bank
                WHERE id = ?
                """,
                Integer.class,
                unknownBankId
        );

        assertEquals(0, bankCount);

        // Attempt to associate the company with a nonexistent bank.
        assertDatabaseViolation(
                "23503",
                null,
                () -> jdbcTemplate.update(
                        """
                        UPDATE public.company
                        SET bank_id = ?
                        WHERE id = ?
                        """,
                        unknownBankId,
                        company.getId()
                )
        );
    }
    /**
     * Verifies that PostgreSQL rejects a company version
     * below the minimum permitted value of 1.
     *
     * Protects the version baseline required for optimistic
     * locking and consistent entity maintenance.
     */
    @Test
    void constraints_rejectZeroCompanyVersion() {

        Company company = createPersistedCompany(true);

        // Bypass Hibernate and deliberately submit an invalid version.
        assertDatabaseViolation(
                "23514",
                "ck_company_generation",
                () -> jdbcTemplate.update(
                        """
                        UPDATE public.company
                        SET version = 0
                        WHERE id = ?
                        """,
                        company.getId()
                )
        );
    }
    /**
     * Verifies that the database rejects company lifecycle
     * values outside the approved digital status catalog.
     *
     * Protects persistent company lifecycle data even when
     * Java enum validation is bypassed.
     */
    @Test
    void constraints_rejectInvalidDigitalStatus() {

        Company company = createPersistedCompany(true);

        // UNKNOWN is not an approved company digital status.
        assertDatabaseViolation(
                "23514",
                "ck_company_digital_status",
                () -> jdbcTemplate.update(
                        """
                        UPDATE public.company
                        SET digital_status = 'UNKNOWN'
                        WHERE id = ?
                        """,
                        company.getId()
                )
        );
    }
    /**
     * Verifies the effective privileges of the application
     * database user after Flyway migrations have been applied.
     *
     * Ensures that banking_app can perform permitted operations
     * without receiving database administration privileges
     * or unrestricted access to historical banking records.
     */
    @Test
    void privileges_runtimeUserHasRestrictedAccess() {

        // Verify the actual database and connected runtime identity.
        assertEquals(
                "banking_test",
                jdbcTemplate.queryForObject(
                        "SELECT current_database()", String.class)
        );

        assertEquals(
                "banking_app",
                jdbcTemplate.queryForObject(
                        "SELECT current_user", String.class)
        );

        // Verify that the runtime user is not a PostgreSQL superuser.
        assertEquals(
                Boolean.FALSE,
                jdbcTemplate.queryForObject(
                        """
                        SELECT rolsuper
                        FROM pg_roles
                        WHERE rolname = current_user
                        """,
                        Boolean.class)
        );

        // Company records support normal administrative operations.
        for (String privilege :
                new String[]{"SELECT", "INSERT", "UPDATE"}) {

            assertEquals(
                    Boolean.TRUE,
                    jdbcTemplate.queryForObject(
                            """
                            SELECT has_table_privilege(
                                current_user,
                                'public.company',
                                ?
                            )
                            """,
                            Boolean.class,
                            privilege
                    )
            );
        }

        // Runtime users must not physically delete or truncate
        // these business and historical records.
        String[] protectedTables = {
                "public.bank",
                "public.bank_admin",
                "public.company",
                "public.company_address",
                "public.bank_account",
                "public.audit_log",
                "public.command_receipt"
        };

        for (String table : protectedTables) {

            for (String privilege :
                    new String[]{"DELETE", "TRUNCATE"}) {

                assertEquals(
                        Boolean.FALSE,
                        jdbcTemplate.queryForObject(
                                """
                                SELECT has_table_privilege(
                                    current_user, ?, ?
                                )
                                """,
                                Boolean.class,
                                table,
                                privilege
                        ),
                        table + " must deny " + privilege
                );
            }
        }

        // Audit evidence and command receipts must be append-only
        // from the application's normal runtime perspective.
        for (String table : new String[]{
                "public.audit_log",
                "public.command_receipt"
        }) {

            assertEquals(
                    Boolean.FALSE,
                    jdbcTemplate.queryForObject(
                            """
                            SELECT has_table_privilege(
                                current_user, ?, 'UPDATE'
                            )
                            """,
                            Boolean.class,
                            table
                    )
            );

            assertEquals(
                    Boolean.TRUE,
                    jdbcTemplate.queryForObject(
                            """
                            SELECT has_table_privilege(
                                current_user, ?, 'INSERT'
                            )
                            """,
                            Boolean.class,
                            table
                    )
            );
        }

        // Runtime user must not create schema objects.
        assertEquals(
                Boolean.FALSE,
                jdbcTemplate.queryForObject(
                        """
                        SELECT has_schema_privilege(
                            current_user, 'public', 'CREATE'
                        )
                        """,
                        Boolean.class)
        );

        // Runtime user must not create additional schemas.
        assertEquals(
                Boolean.FALSE,
                jdbcTemplate.queryForObject(
                        """
                        SELECT has_database_privilege(
                            current_user,
                            current_database(),
                            'CREATE'
                        )
                        """,
                        Boolean.class)
        );

        log.info("Runtime database privilege verification passed");
    }
    /**
     * Verifies that PostgreSQL denies DELETE operations
     * attempted by the application runtime user.
     *
     * Uses an always-false condition so that no existing
     * company record can be deleted, even if privileges
     * have been incorrectly configured.
     */
    @Test
    void privileges_runtimeUserCannotDeleteCompany() {

        assertEquals(
                "banking_test",
                jdbcTemplate.queryForObject(
                        "SELECT current_database()", String.class)
        );

        assertEquals(
                "banking_app",
                jdbcTemplate.queryForObject(
                        "SELECT current_user", String.class)
        );

        // PostgreSQL checks DELETE privileges even when no rows match.
        assertDatabaseViolation(
                "42501",
                null,
                () -> jdbcTemplate.update(
                        """
                        DELETE FROM public.company
                        WHERE 1 = 0
                        """
                )
        );
    }
    /**
     * Verifies that the application runtime user cannot
     * create database tables.
     *
     * Schema changes must be performed by the authorized
     * migration user through the Flyway migration process.
     *
     * Uses an isolated test database and transactional DDL
     * to prevent permanent schema changes.
     */
    @Test
    void privileges_runtimeUserCannotCreateTable() {

        assertEquals(
                "banking_test",
                jdbcTemplate.queryForObject(
                        "SELECT current_database()", String.class)
        );

        assertEquals(
                "banking_app",
                jdbcTemplate.queryForObject(
                        "SELECT current_user", String.class)
        );

        // Generate a unique synthetic table name to avoid
        // conflicts with existing database objects.
        String tableName = "it_privilege_"
                + UUID.randomUUID().toString().replace("-", "");

        // PostgreSQL must reject this DDL operation.
        assertDatabaseViolation(
                "42501",
                null,
                () -> jdbcTemplate.execute(
                        "CREATE TABLE public." + tableName
                                + " (id integer)"
                )
        );
    }
    /**
     * Executes after Spring completes the test transaction.
     *
     * Verifies that synthetic company and address records
     * created during the test were not permanently committed
     * to the PostgreSQL integration database.
     */
    @AfterTransaction
    void verifyTestTransactionRollback() {

        // Some privilege tests do not create a company.
        if (rollbackVerificationCompanyId == null) {
            return;
        }

        // Verify that the synthetic company no longer exists.
        Integer companyCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.company
                WHERE id = ?
                """,
                Integer.class,
                rollbackVerificationCompanyId
        );

        // Verify that its dependent addresses were also rolled back.
        Integer addressCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.company_address
                WHERE company_id = ?
                """,
                Integer.class,
                rollbackVerificationCompanyId
        );

        assertAll(
                () -> assertEquals(0, companyCount),
                () -> assertEquals(0, addressCount)
        );

        log.info("Integration test transaction rollback verified");

        // Clear the tracked identity after successful verification.
        rollbackVerificationCompanyId = null;
    }
}