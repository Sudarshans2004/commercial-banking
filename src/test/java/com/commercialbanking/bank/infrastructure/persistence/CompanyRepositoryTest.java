package com.commercialbanking.bank.infrastructure.persistence;

import com.commercialbanking.bank.domain.Company;
import com.commercialbanking.bank.domain.CompanyAddress;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.transaction.BeforeTransaction;
import org.springframework.test.context.transaction.AfterTransaction;
import javax.sql.DataSource;
import java.util.Locale;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
@ActiveProfiles("test")
class CompanyRepositoryTest {

    @Autowired
    private CompanyRepository companyRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private DataSource dataSource;

    @Value("${spring.flyway.url}")
    private String fixtureDatabaseUrl;

    @Value("${spring.flyway.user}")
    private String fixtureDatabaseUser;

    @Value("${spring.flyway.password}")
    private String fixtureDatabasePassword;

    private JdbcTemplate fixtureJdbc;

    private UUID bankId;

    private boolean bankFixtureCreated;

    /**
     * Creates a valid bank before the repository transaction.
     * Only the migration owner may initialize bank fixtures.
     */
    @BeforeTransaction
    void setUpBankFixture() {

        bankFixtureCreated = false;

        // Protect development and production databases.
        assertEquals(
                "jdbc:postgresql://127.0.0.1:5434/banking_shared_test",
                fixtureDatabaseUrl
        );

        assertEquals("banking_owner", fixtureDatabaseUser);

        JdbcTemplate runtimeJdbc =
                new JdbcTemplate(dataSource);

        // Repository operations must use the restricted role.
        assertEquals(
                "banking_app",
                runtimeJdbc.queryForObject(
                        "SELECT current_user",
                        String.class
                )
        );

        assertEquals(
                "banking_shared_test",
                runtimeJdbc.queryForObject(
                        "SELECT current_database()",
                        String.class
                )
        );

        // Use a separate owner connection for fixtures only.
        fixtureJdbc = new JdbcTemplate(
                new DriverManagerDataSource(
                        fixtureDatabaseUrl,
                        fixtureDatabaseUser,
                        fixtureDatabasePassword
                )
        );

        assertEquals(
                "banking_owner",
                fixtureJdbc.queryForObject(
                        "SELECT current_user",
                        String.class
                )
        );

        assertEquals(
                "banking_shared_test",
                fixtureJdbc.queryForObject(
                        "SELECT current_database()",
                        String.class
                )
        );

        // Every test receives an independent bank.
        bankId = UUID.randomUUID();

        String bankCode = "IT_" + bankId.toString()
                .replace("-", "")
                .substring(0, 17)
                .toUpperCase(Locale.ROOT);

        int insertedRows = fixtureJdbc.update("""
                INSERT INTO public.bank (
                    id,
                    bank_code,
                    legal_name,
                    support_email,
                    created_by,
                    created_at,
                    updated_at,
                    version
                )
                VALUES (
                    ?, ?,
                    'Repository Integration Bank',
                    'support@example.test',
                    'integration-test',
                    CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP,
                    1
                )
                """,
                bankId,
                bankCode
        );

        bankFixtureCreated = insertedRows == 1;

        assertEquals(1, insertedRows);
    }

    /**
     * Removes the bank fixture after Spring rolls back
     * the repository test transaction.
     */
    @AfterTransaction
    void removeBankFixture() {

        if (!bankFixtureCreated) {
            return;
        }

        int deletedRows = fixtureJdbc.update("""
                DELETE FROM public.bank
                WHERE id = ?
                """,
                bankId
        );

        assertEquals(1, deletedRows);

        bankFixtureCreated = false;
    }

    @Test
    void save_persistsCompanyWithAddresses() {
        Company company = buildCompany("CUST-001");

        Company saved = companyRepository.saveAndFlush(company);

        assertNotNull(saved.getId());
        assertNotNull(saved.getBusinessAddress().getId());
        assertEquals("CUST-001", saved.getCustomerRef());
    }

    @Test
    void findByBankIdAndCustomerRef_found() {
        Company company = buildCompany("CUST-001");
        companyRepository.saveAndFlush(company);
        entityManager.flush();
        entityManager.clear();

        Optional<Company> found = companyRepository.findByBankIdAndCustomerRef(bankId, "CUST-001");

        assertTrue(found.isPresent());
        assertEquals("CUST-001", found.get().getCustomerRef());
    }

    @Test
    void findByBankIdAndCustomerRef_notFound() {
        Optional<Company> found = companyRepository.findByBankIdAndCustomerRef(bankId, "CUST-MISSING");
        assertFalse(found.isPresent());
    }

    @Test
    void findByBankIdAndCustomerRef_sameCustomerDifferentBank_isolated() {
        Company company = buildCompany("CUST-001");
        companyRepository.saveAndFlush(company);
        UUID otherBankId = UUID.randomUUID();

        Optional<Company> found = companyRepository.findByBankIdAndCustomerRef(otherBankId, "CUST-001");

        assertFalse(found.isPresent());
    }

    @Test
    void findByBankIdAndDigitalStatus_returnsMatching() {
        Company pending = buildCompany("CUST-001");
        Company active = buildCompany("CUST-002");
        active.activate(Instant.now());
        companyRepository.saveAndFlush(pending);
        companyRepository.saveAndFlush(active);

        List<Company> pendingList = companyRepository.findByBankIdAndDigitalStatus(
                bankId, Company.DigitalStatus.PENDING);

        assertEquals(1, pendingList.size());
        assertEquals("CUST-001", pendingList.get(0).getCustomerRef());
    }

    @Test
    void findByIdAndBankId_found() {
        Company company = buildCompany("CUST-001");
        Company saved = companyRepository.saveAndFlush(company);

        Optional<Company> found = companyRepository.findByIdAndBankId(saved.getId(), bankId);

        assertTrue(found.isPresent());
        assertEquals(saved.getId(), found.get().getId());
    }

    @Test
    void findByIdAndBankId_wrongBank_returnsEmpty() {
        Company company = buildCompany("CUST-001");
        Company saved = companyRepository.saveAndFlush(company);

        Optional<Company> found = companyRepository.findByIdAndBankId(saved.getId(), UUID.randomUUID());

        assertFalse(found.isPresent());
    }

    @Test
    void optimisticLocking_versionIncrementsOnUpdate() {
        Company saved = companyRepository.saveAndFlush(buildCompany("CUST-001"));
        Long initialVersion = saved.getVersion();

        saved.activate(Instant.now());
        entityManager.flush();
        entityManager.clear();

        Company reloaded = companyRepository.findById(saved.getId()).orElseThrow();
        assertEquals(initialVersion + 1, reloaded.getVersion());
        assertEquals(Company.DigitalStatus.ACTIVE, reloaded.getDigitalStatus());
    }

    private Company buildCompany(String customerRef) {
        Instant now = Instant.now();
        CompanyAddress address = CompanyAddress.createBusiness(
                UUID.randomUUID(), null,
                "123 Industrial Blvd", "Suite 400", "New York", "NY", "10001", now);
        return Company.register(
                UUID.randomUUID(), bankId, customerRef, "ABC Manufacturing LLC",
                "ABC Mfg", "12-3456789", Company.EntityType.LLC,
                "REP-001", "John Smith", "john@abc.com", "+12125550123",
                address, null, "admin", now);
    }
    @Test
    void initialVersion_matchesDatabaseBaseline() {

        Company saved = companyRepository.saveAndFlush(
                buildCompany("CUST-VERSION-001")
        );

        UUID id = saved.getId();

        entityManager.clear();

        Company reloaded = companyRepository.findById(id)
                .orElseThrow();

        Long companyVersion = reloaded.getVersion();

        Long addressVersion = reloaded
                .getBusinessAddress()
                .getVersion();

        System.out.println(
                "Company version: " + companyVersion);

        System.out.println(
                "Address version: " + addressVersion);

        assertAll(
                () -> assertEquals(1L, companyVersion),
                () -> assertEquals(1L, addressVersion)
        );
    }
}