package com.commercialbanking.account.infrastructure.persistence;

import com.commercialbanking.account.domain.BankAccount;
import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;
import com.commercialbanking.account.domain.CompanyAccountLink;
import com.commercialbanking.account.domain.CompanyAccountLinkStatus;
import com.commercialbanking.account.infrastructure.persistence.BankAccountRepository;
import com.commercialbanking.account.infrastructure.persistence.CompanyAccountLinkRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.commercialbanking.account.application.BankAccountInventoryItem;

import java.util.List;
import java.util.Set;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PostgreSQL persistence verification for A04 (FR-005, FR-006,
 * FR-025, FR-026, FR-036 and FR-037).
 *
 * The owner creates only isolated synthetic fixtures. The actual
 * repositories run as banking_app, and each test transaction rolls back.
 * No application account-opening API or additional grants are needed.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.url=jdbc:postgresql://127.0.0.1:5434/banking_test",
                "spring.datasource.username=banking_app",
                "spring.datasource.password=${TEST_DB_PASSWORD}",
                "spring.flyway.url=jdbc:postgresql://127.0.0.1:5434/banking_test",
                "spring.flyway.user=banking_owner",
                "spring.flyway.password=${TEST_DB_OWNER_PASSWORD}",
                "spring.jpa.hibernate.ddl-auto=validate",
                "spring.flyway.clean-disabled=true",
                "spring.sql.init.mode=never"
        }
)
@ActiveProfiles("integration")
class BankAccountPersistenceIT {

    private static final String TEST_URL =
            "jdbc:postgresql://127.0.0.1:5434/banking_test";
    private static final Instant CREATED = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant CHANGED = CREATED.plusSeconds(60);
    private static final String ACTOR = "p5-persistence-fixture";
    private static final String CUSTOMER = "CUST-ABC";

    @Autowired private BankAccountRepository accounts;
    @Autowired private CompanyAccountLinkRepository links;
    @Autowired private EntityManager entityManager;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private JdbcTemplate runtime;
    @Autowired private Environment environment;

    private JdbcTemplate owner;
    private TransactionTemplate ownerTransaction;
    private boolean seeded;
    private UUID bankId;
    private UUID foreignBankId;
    private UUID companyId;
    private UUID otherCompanyId;
    private UUID foreignCompanyId;
    private UUID productId;
    private UUID accountId;

    @BeforeEach
    void createFixtures() {
        // Verify the actual runtime principal before any fixture writes.
        verifyConnection(runtime, "banking_app");

// Source inventory cannot be inserted by the normal runtime role.
// Use the common UIT migration-owner credential for synthetic fixtures.
// Actual repository operations continue using banking_app.
        var ownerDataSource = new DriverManagerDataSource();
        ownerDataSource.setUrl(TEST_URL);
        ownerDataSource.setUsername("banking_owner");
        ownerDataSource.setPassword(
                environment.getRequiredProperty("TEST_DB_OWNER_PASSWORD"));

        owner = new JdbcTemplate(ownerDataSource);

        ownerTransaction = new TransactionTemplate(
                new DataSourceTransactionManager(ownerDataSource));

        verifyConnection(owner, "banking_owner");
        bankId = UUID.randomUUID();
        foreignBankId = UUID.randomUUID();
        companyId = UUID.randomUUID();
        otherCompanyId = UUID.randomUUID();
        foreignCompanyId = UUID.randomUUID();
        productId = UUID.randomUUID();
        accountId = UUID.randomUUID();
        Timestamp time = Timestamp.from(CREATED);

        // Fixtures must be committed before the separate runtime connection
        // can see them. Fixture creation itself is atomic.
        ownerTransaction.executeWithoutResult(tx -> {
            insertBank(bankId, time);
            insertBank(foreignBankId, time);
            insertCompany(companyId, bankId, CUSTOMER, time);
            insertCompany(otherCompanyId, bankId, "CUST-XYZ", time);
            insertCompany(foreignCompanyId, foreignBankId, CUSTOMER, time);

            owner.update("""
                    INSERT INTO public.account_type
                        (id, bank_id, product_code, family, display_name,
                         interest_bearing, status, created_by, created_at, updated_at, version)
                    VALUES (?, ?, 'COMM_DDA', 'DDA', 'Commercial Checking',
                            false, 'ACTIVE', ?, ?, ?, 1)
                    """, productId, bankId, ACTOR, time, time);

            owner.update("""
                    INSERT INTO public.bank_account
                        (id, bank_id, source_account_ref, owner_customer_ref,
                         account_type_id, title, last_four, purpose, currency, status,
                         created_at, updated_at, version, epoch)
                    VALUES (?, ?, ?, ?, ?, 'Business Operating', '4521', 'OPERATING',
                            'USD', 'ACTIVE', ?, ?, 1, 1)
                    """, accountId, bankId, "P5-" + accountId, CUSTOMER,
                    productId, time, time);
        });
        seeded = true;
    }

    @AfterEach
    void removeOnlyTestFixtures() {
        if (!seeded) {
            return;
        }
        verifyConnection(owner, "banking_owner");

        // Runtime transactions have already rolled back. Delete only the
        // generated fixture IDs, in foreign-key dependency order.
        // Never truncate tables, reset sequences or clean the schema.
        ownerTransaction.executeWithoutResult(tx -> {
            owner.update("DELETE FROM public.company_address WHERE company_id IN (?, ?, ?)",
                    companyId, otherCompanyId, foreignCompanyId);
            owner.update("DELETE FROM public.company WHERE id IN (?, ?, ?)",
                    companyId, otherCompanyId, foreignCompanyId);
            owner.update("DELETE FROM public.bank_account WHERE id = ? AND bank_id = ?",
                    accountId, bankId);
            owner.update("DELETE FROM public.account_type WHERE id = ? AND bank_id = ?",
                    productId, bankId);
            owner.update("DELETE FROM public.bank WHERE id IN (?, ?)", bankId, foreignBankId);
        });
        seeded = false;
    }

    @Test
    void shouldLoadExistingAccountOnlyWithinBankScope() {
        inRollbackTransaction(() -> {
            BankAccount account = accounts.findByIdAndBankId(accountId, bankId).orElseThrow();
            assertEquals(accountId, account.getId());
            assertEquals(bankId, account.getBankId());
            assertEquals(productId, account.getAccountTypeId());
            assertEquals("4521", account.getLastFour());
            assertEquals("USD", account.getCurrency());
            assertTrue(account.isOwnedBy(CUSTOMER));
            assertEquals(BankAccountPurpose.OPERATING, account.getPurpose());
            assertEquals(BankAccountStatus.ACTIVE, account.getStatus());
            assertEquals(1L, account.getVersion());
            assertEquals(1L, account.getEpoch());
            assertTrue(accounts.findByIdAndBankId(accountId, foreignBankId).isEmpty());
            assertTrue(accounts.findByIdAndBankId(UUID.randomUUID(), bankId).isEmpty());
        });
    }

    @Test
    void shouldRequireExistingTransactionForLocksAndInsertion() {
        // Call through Spring-managed repository proxies, outside a transaction.
        assertThrows(IllegalTransactionStateException.class,
                () -> accounts.lockByIdAndBankId(accountId, bankId));
        assertThrows(IllegalTransactionStateException.class,
                () -> links.lockByIdAndCompanyIdAndBankId(UUID.randomUUID(), companyId, bankId));
        assertThrows(IllegalTransactionStateException.class,
                () -> links.insert(newLink(bankId, companyId)));
    }

    @Test
    void shouldLockOnlyRecordsWithinRequestedScope() {
        inRollbackTransaction(() -> {
            assertTrue(accounts.lockByIdAndBankId(accountId, foreignBankId).isEmpty());
            assertTrue(accounts.lockByIdAndBankId(accountId, bankId).isPresent());
            CompanyAccountLink link = insertNewLink();
            entityManager.clear();

            assertTrue(links.lockByIdAndCompanyIdAndBankId(
                    link.getId(), otherCompanyId, bankId).isEmpty());
            assertTrue(links.lockByIdAndCompanyIdAndBankId(
                    link.getId(), companyId, foreignBankId).isEmpty());
            assertTrue(links.lockByIdAndCompanyIdAndBankId(
                    link.getId(), companyId, bankId).isPresent());
        });
    }

    @Test
    void shouldInsertVersionOneLinkWithoutChangingSourceInventory() {
        inRollbackTransaction(() -> {
            long before = inventoryCount();
            CompanyAccountLink link = insertNewLink();
            entityManager.clear();

            CompanyAccountLink persisted = links.findByIdAndCompanyIdAndBankId(
                    link.getId(), companyId, bankId).orElseThrow();
            assertEquals(CompanyAccountLinkStatus.LINKED, persisted.getStatus());
            assertEquals(accountId, persisted.getAccountId());
            assertEquals(1L, persisted.getVersion());
            assertNull(persisted.getEndedAt());
            assertEquals(link.getId(), links.findLiveByAccountIdAndBankId(
                    accountId, bankId).orElseThrow().getId());
            assertTrue(links.findLiveByAccountIdAndBankId(accountId, foreignBankId).isEmpty());
            assertTrue(links.findByIdAndCompanyIdAndBankId(
                    link.getId(), otherCompanyId, bankId).isEmpty());
            assertTrue(links.findByIdAndCompanyIdAndBankId(
                    link.getId(), companyId, foreignBankId).isEmpty());
            assertEquals(before, inventoryCount());
            assertSourceUnchanged();
        });
    }

    @Test
    void shouldPersistMetadataAndIncrementVersionWithoutAdvancingEpoch() {
        inRollbackTransaction(() -> {
            BankAccount account = accounts.lockByIdAndBankId(accountId, bankId).orElseThrow();
            assertTrue(account.updateMetadata("Employee Payroll", BankAccountPurpose.PAYROLL,
                    "Correct account classification", CHANGED));
            entityManager.flush();
            entityManager.clear();

            BankAccount persisted = accounts.findByIdAndBankId(accountId, bankId).orElseThrow();
            assertEquals("Employee Payroll", persisted.getTitle());
            assertEquals(BankAccountPurpose.PAYROLL, persisted.getPurpose());
            assertEquals(productId, persisted.getAccountTypeId());
            assertTrue(persisted.isOwnedBy(CUSTOMER));
            assertEquals(2L, persisted.getVersion());
            assertEquals(1L, persisted.getEpoch());
            assertEquals(BankAccountStatus.ACTIVE, persisted.getStatus());
            assertEquals(CHANGED, persisted.getUpdatedAt());
        });
    }

    @Test
    void shouldPersistSuspensionRestorationAndClosureGenerations() {
        inRollbackTransaction(() -> {
            BankAccount account = accounts.lockByIdAndBankId(accountId, bankId).orElseThrow();
            account.suspend("Security review required", CHANGED);
            entityManager.flush();
            entityManager.clear();
            assertAccountState(BankAccountStatus.SUSPENDED, 2L, 2L);

            account = accounts.lockByIdAndBankId(accountId, bankId).orElseThrow();
            account.restore("Security review completed", CHANGED.plusSeconds(60));
            entityManager.flush();
            entityManager.clear();
            assertAccountState(BankAccountStatus.ACTIVE, 3L, 2L);

            account = accounts.lockByIdAndBankId(accountId, bankId).orElseThrow();
            account.close("Source account closed", CHANGED.plusSeconds(120));
            entityManager.flush();
            entityManager.clear();
            assertAccountState(BankAccountStatus.CLOSED, 4L, 3L);
        });
    }

    @Test
    void shouldPreserveEndedLinkAndAllowNewLinkIdentity() {
        inRollbackTransaction(() -> {
            CompanyAccountLink first = insertNewLink();
            UUID oldId = first.getId();
            entityManager.clear();
            CompanyAccountLink managed = links.lockByIdAndCompanyIdAndBankId(
                    oldId, companyId, bankId).orElseThrow();
            managed.end("Digital access withdrawn", CHANGED);
            entityManager.flush();
            entityManager.clear();

            CompanyAccountLink ended = links.findByIdAndCompanyIdAndBankId(
                    oldId, companyId, bankId).orElseThrow();
            assertEquals(CompanyAccountLinkStatus.ENDED, ended.getStatus());
            assertEquals(CHANGED, ended.getEndedAt());
            assertEquals(2L, ended.getVersion());
            assertTrue(links.findLiveByAccountIdAndBankId(accountId, bankId).isEmpty());
            assertSourceUnchanged();

            CompanyAccountLink replacement = CompanyAccountLink.link(UUID.randomUUID(),
                    bankId, companyId, accountId, ACTOR, "Verified account relinking",
                    CHANGED.plusSeconds(60));
            links.insert(replacement);
            entityManager.flush();
            entityManager.clear();

            assertNotEquals(oldId, replacement.getId());
            assertEquals(replacement.getId(), links.findLiveByAccountIdAndBankId(
                    accountId, bankId).orElseThrow().getId());
            assertEquals(1L, links.findByIdAndCompanyIdAndBankId(
                    replacement.getId(), companyId, bankId).orElseThrow().getVersion());
            assertEquals(CompanyAccountLinkStatus.ENDED,
                    links.findByIdAndCompanyIdAndBankId(oldId, companyId, bankId)
                            .orElseThrow().getStatus());
            assertSourceUnchanged();
        });
    }

    @Test
    void shouldRejectSecondLiveLinkUsingDatabaseUniqueIndex() {
        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> inRollbackTransaction(() -> {
                    insertNewLink();
                    links.insert(newLink(bankId, companyId));
                    entityManager.flush();
                }));
        assertSqlState("23505", failure);
    }

    @Test
    void shouldRejectCrossBankCompanyUsingCompositeForeignKey() {
        // Deliberately bypass the domain policy in this database test to
        // prove that PostgreSQL independently rejects the foreign company.
        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> inRollbackTransaction(() -> {
                    links.insert(newLink(bankId, foreignCompanyId));
                    entityManager.flush();
                }));
        assertSqlState("23503", failure);
    }

    @Test
    void shouldRejectCrossBankAccountUsingCompositeForeignKey() {
        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> inRollbackTransaction(() -> {
                    links.insert(newLink(foreignBankId, foreignCompanyId));
                    entityManager.flush();
                }));
        assertSqlState("23503", failure);
    }

    @Test
    void shouldRetainRestrictedRuntimePrivileges() {
        // Check effective database privileges, including inherited grants.
        assertTrue(hasPrivilege("bank_account", "SELECT"));
        assertTrue(hasPrivilege("bank_account", "UPDATE"));
        assertFalse(hasPrivilege("bank_account", "INSERT"));
        assertFalse(hasPrivilege("bank_account", "DELETE"));
        assertTrue(hasPrivilege("company_account_link", "INSERT"));
        assertTrue(hasPrivilege("company_account_link", "UPDATE"));
        assertFalse(hasPrivilege("company_account_link", "DELETE"));
        assertFalse(hasPrivilege("company_account_link", "TRUNCATE"));
    }

    private void insertBank(UUID id, Timestamp time) {
        String code = "P5" + id.toString().replace("-", "").substring(0, 16).toUpperCase(java.util.Locale.ROOT);
        owner.update("""
                INSERT INTO public.bank
                    (id, bank_code, legal_name, support_email, created_by, created_at, updated_at, version)
                VALUES (?, ?, 'P5 Test Bank', 'support@example.invalid', ?, ?, ?, 1)
                """, id, code, ACTOR, time, time);
    }

    private void insertCompany(UUID id, UUID bank, String customer, Timestamp time) {
        owner.update("""
                INSERT INTO public.company
                    (id, bank_id, customer_ref, legal_name, entity_type, contact_name,
                     contact_email, representative_ref, relationship_status, digital_status,
                     created_by, created_at, updated_at, version, epoch)
                VALUES (?, ?, ?, 'P5 Test Company', 'LLC', 'Test Contact',
                        'contact@example.invalid', 'P5-REP', 'APPROVED', 'PENDING', ?, ?, ?, 1, 1)
                """, id, bank, customer, ACTOR, time, time);
        // Maintain the existing one-business-address invariant in test fixtures.
        owner.update("""
                INSERT INTO public.company_address
                    (id, company_id, kind, street_1, city, state_code, postal_code,
                     country_code, created_at, updated_at, version)
                VALUES (?, ?, 'BUSINESS', '1 Test Street', 'Test City', 'NY', '10001', 'US', ?, ?, 1)
                """, UUID.randomUUID(), id, time, time);
    }

    private static void verifyConnection(JdbcTemplate jdbc, String expectedRole) {
        assertEquals("banking_test", jdbc.queryForObject("SELECT current_database()", String.class));
        assertEquals(expectedRole, jdbc.queryForObject("SELECT current_user", String.class));
    }

    private void inRollbackTransaction(Runnable operation) {
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            try {
                operation.run();
            } finally {
                // Never commit test mutations, including negative test cases.
                tx.setRollbackOnly();
            }
        });
    }

    private CompanyAccountLink newLink(UUID bank, UUID company) {
        return CompanyAccountLink.link(UUID.randomUUID(), bank, company,
                accountId, ACTOR, "Verified fixture ownership", CREATED);
    }

    private CompanyAccountLink insertNewLink() {
        CompanyAccountLink link = newLink(bankId, companyId);
        links.insert(link);
        // Force SQL execution and surface constraint or mapping failures now.
        entityManager.flush();
        return link;
    }

    private long inventoryCount() {
        return ((Number) entityManager.createNativeQuery("""
                SELECT count(*) FROM public.bank_account WHERE bank_id = :bankId
                """).setParameter("bankId", bankId).getSingleResult()).longValue();
    }

    private void assertSourceUnchanged() {
        assertAccountState(BankAccountStatus.ACTIVE, 1L, 1L);
    }

    private void assertAccountState(BankAccountStatus status, long version, long epoch) {
        BankAccount account = accounts.findByIdAndBankId(accountId, bankId).orElseThrow();
        assertEquals(status, account.getStatus());
        assertEquals(version, account.getVersion());
        assertEquals(epoch, account.getEpoch());
    }

    private boolean hasPrivilege(String table, String privilege) {
        return Boolean.TRUE.equals(runtime.queryForObject(
                "SELECT has_table_privilege(current_user, ?, ?)",
                Boolean.class, "public." + table, privilege));
    }

    private static void assertSqlState(String expected, Throwable failure) {
        // Verify PostgreSQL's structured error code, not sensitive SQL text.
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && expected.equals(sql.getSQLState())) {
                return;
            }
        }
        fail("Expected PostgreSQL SQLSTATE " + expected, failure);
    }
    @Test
    void shouldReturnSafeInventoryAndApplyFilters() {

        inRollbackTransaction(() -> {

            // Retrieve the account within its authorized bank.
            List<BankAccountInventoryItem> result =
                    accounts.findInventoryWindow(
                            bankId,
                            null,
                            null,
                            null,
                            null,
                            null,
                            25
                    );

            assertEquals(1, result.size());

            BankAccountInventoryItem item =
                    result.getFirst();

            assertEquals(accountId, item.id());

            assertEquals(productId, item.accountTypeId());

            assertEquals("COMM_DDA", item.productCode());

            assertEquals(
                    "Commercial Checking",
                    item.productDisplayName()
            );

            assertFalse(item.interestBearing());

            assertEquals("Business Operating", item.title());

            assertEquals("4521", item.lastFour());

            assertEquals("USD", item.currency());

            assertEquals(
                    BankAccountPurpose.OPERATING,
                    item.purpose()
            );

            assertEquals(
                    BankAccountStatus.ACTIVE,
                    item.status()
            );

            assertEquals(1L, item.version());

            // All supplied filters must match simultaneously.
            assertEquals(
                    1,
                    accounts.findInventoryWindow(
                            bankId,
                            BankAccountStatus.ACTIVE,
                            BankAccountPurpose.OPERATING,
                            productId,
                            "business",
                            null,
                            25
                    ).size()
            );

            // Search by the permitted four-digit suffix.
            assertEquals(
                    1,
                    accounts.findInventoryWindow(
                            bankId, null, null, null,
                            "4521", null, 25
                    ).size()
            );

            // Nonmatching status.
            assertTrue(
                    accounts.findInventoryWindow(
                            bankId,
                            BankAccountStatus.CLOSED,
                            null, null, null, null, 25
                    ).isEmpty()
            );

            // Nonmatching purpose.
            assertTrue(
                    accounts.findInventoryWindow(
                            bankId,
                            null,
                            BankAccountPurpose.PAYROLL,
                            null, null, null, 25
                    ).isEmpty()
            );

            // Nonmatching product.
            assertTrue(
                    accounts.findInventoryWindow(
                            bankId, null, null,
                            UUID.randomUUID(),
                            null, null, 25
                    ).isEmpty()
            );

            // Wildcards must be treated as literal text.
            assertTrue(
                    accounts.findInventoryWindow(
                            bankId, null, null, null,
                            "%", null, 25
                    ).isEmpty()
            );

            // Restricted customer references cannot be searched.
            assertTrue(
                    accounts.findInventoryWindow(
                            bankId, null, null, null,
                            CUSTOMER, null, 25
                    ).isEmpty()
            );
        });
    }
}
