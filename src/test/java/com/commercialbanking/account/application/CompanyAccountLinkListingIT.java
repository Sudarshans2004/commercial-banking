package com.commercialbanking.account.application;

import com.commercialbanking.account.domain.BankAccountPurpose;
import com.commercialbanking.account.domain.BankAccountStatus;
import com.commercialbanking.account.domain.CompanyAccountLinkStatus;
import com.commercialbanking.bank.infrastructure.persistence.CompanyRepository;
import com.commercialbanking.audit.api.CompanyAccountLinkEndedAudit;
import jakarta.persistence.OptimisticLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.domain.policy.AccountLinkPolicyException;
import com.commercialbanking.account.infrastructure.persistence.AccountTypeRepository;
import com.commercialbanking.audit.api.CompanyAccountLinkCreatedAudit;
import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

import com.commercialbanking.account.domain.policy.AccountLinkPolicyException;
import com.commercialbanking.common.idempotency.CommandResult;

import jakarta.persistence.OptimisticLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import java.util.List;
import java.util.UUID;
import com.commercialbanking.common.idempotency.CommandDigests;
import com.commercialbanking.common.idempotency.IdempotencyConflictException;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.mockito.Mockito.*;
import com.commercialbanking.bank.application.BankScopePolicy;
import java.sql.SQLException;

import com.commercialbanking.account.infrastructure.persistence.CompanyAccountLinkRepository;

import com.commercialbanking.bank.application.CompanyNotFoundException;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import org.springframework.boot.test.context.SpringBootTest;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PostgreSQL integration tests for Bank Admin
 * company account link listing.
 *
 * Verifies actual Hibernate projection execution,
 * tenant isolation, historical link visibility,
 * source account status and keyset pagination.
 *
 * Related requirements:
 * FR-005, FR-006, FR-026, FR-036 and NFR-005.
 *
 * Architecture: A04 and Section 7.4.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
@ActiveProfiles("integration")
class CompanyAccountLinkListingIT {

    @Autowired
    private CompanyAccountLinkListService service;

    @Autowired
    private CompanyAccountLinkRepository linkRepository;

    // Restricted application runtime database connection.
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private CompanyRepository companyRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private AccountTypeRepository productRepository;
    @Autowired
    private JdbcTemplate rollbackTestJdbc;
    @Autowired
    private CompanyAccountLinkEligibility eligibility;
    @Autowired
    private CompanyAccountLinkCreationService creationService;
    @Autowired
    private CompanyAccountLinkWithdrawalService withdrawalService;
    @Autowired
    private PlatformTransactionManager denialTestTransactionManager;
    @MockitoSpyBean
    private AuditLogRepository auditLogRepository;
    @Autowired
    private BankScopePolicy bankScopePolicy;
    @Value("${spring.datasource.url}")
    private String databaseUrl;

    @Value("${spring.flyway.password}")
    private String ownerPassword;

    @Value("${app.identity.bank-staff.issuer-uri}")
    private String bankStaffIssuer;

    private JdbcTemplate ownerJdbc;

    private TransactionTemplate ownerTransaction;

    private UUID bankId;

    private UUID foreignBankId;

    private UUID productId;

    private UUID foreignProductId;

    private UUID companyId;

    private UUID otherCompanyId;

    private UUID emptyCompanyId;

    private UUID foreignCompanyId;

    private UUID payrollAccountId;

    private UUID reserveAccountId;

    private UUID oldPayrollLinkId;

    private UUID currentPayrollLinkId;

    private UUID reserveLinkId;

    private UUID otherCompanyLinkId;

    private UUID foreignLinkId;

    private String subjectRef;

    private boolean fixturesCreated;

    /**
     * Creates committed synthetic fixtures before each test.
     *
     * Fixture creation uses banking_owner because source
     * inventory insertion is prohibited for banking_app.
     *
     * Actual application operations continue using banking_app.
     */
    @BeforeEach
    void setUp() {

        verifyIntegrationDatabase();

        bankId = UUID.randomUUID();
        foreignBankId = UUID.randomUUID();

        productId = UUID.randomUUID();
        foreignProductId = UUID.randomUUID();

        companyId = UUID.randomUUID();
        otherCompanyId = UUID.randomUUID();
        emptyCompanyId = UUID.randomUUID();
        foreignCompanyId = UUID.randomUUID();

        payrollAccountId = UUID.randomUUID();
        reserveAccountId = UUID.randomUUID();

        subjectRef = "it-link-admin-" + UUID.randomUUID();

        /*
         * Use an isolated random prefix with deterministic
         * ordering for pagination verification.
         *
         * Other-company and foreign-bank links are deliberately
         * positioned between the target company's link IDs.
         *
         * This helps detect filtering after pagination.
         */
        long prefix = UUID.randomUUID()
                .getMostSignificantBits();

        oldPayrollLinkId = orderedLinkId(prefix, 1);
        otherCompanyLinkId = orderedLinkId(prefix, 2);
        currentPayrollLinkId = orderedLinkId(prefix, 3);
        foreignLinkId = orderedLinkId(prefix, 4);
        reserveLinkId = orderedLinkId(prefix, 5);

        DriverManagerDataSource ownerDataSource =
                new DriverManagerDataSource(
                        databaseUrl,
                        "banking_owner",
                        ownerPassword
                );

        ownerJdbc = new JdbcTemplate(ownerDataSource);

        ownerTransaction = new TransactionTemplate(
                new DataSourceTransactionManager(ownerDataSource)
        );

        // Verify the fixture connection before any writes.
        assertEquals(
                "banking_test",
                ownerJdbc.queryForObject(
                        "SELECT current_database()",
                        String.class
                )
        );

        assertEquals(
                "banking_owner",
                ownerJdbc.queryForObject(
                        "SELECT current_user",
                        String.class
                )
        );

        /*
         * Commit all fixture creation atomically.
         *
         * Application-service transactions must be able
         * to observe these committed records.
         */
        ownerTransaction.executeWithoutResult(
                status -> createFixtures()
        );

        fixturesCreated = true;

        authenticate(subjectRef);
    }

    /**
     * Prevent accidental fixture creation or cleanup
     * against banking_dev or another database.
     */
    private void verifyIntegrationDatabase() {

        assertTrue(
                databaseUrl.matches(
                        "jdbc:postgresql://"
                                + "(127\\.0\\.0\\.1|localhost)"
                                + ":5434/banking_test"
                                + "(\\?.*)?"
                ),
                "Local PostgreSQL integration database required"
        );

        assertEquals(
                "banking_test",
                jdbcTemplate.queryForObject(
                        "SELECT current_database()",
                        String.class
                )
        );

        assertEquals(
                "banking_app",
                jdbcTemplate.queryForObject(
                        "SELECT current_user",
                        String.class
                )
        );
    }

    /**
     * Establishes two banks and four independent companies.
     *
     * Includes historical associations and a source account
     * that is currently suspended.
     */
    private void createFixtures() {

        insertBank(bankId);
        insertBank(foreignBankId);

        insertAdministrator();

        insertProduct(bankId, productId);
        insertProduct(foreignBankId, foreignProductId);

        insertCompany(
                bankId,
                companyId,
                "IT-ABC"
        );

        insertCompany(
                bankId,
                otherCompanyId,
                "IT-XYZ"
        );

        insertCompany(
                bankId,
                emptyCompanyId,
                "IT-EMPTY"
        );

        insertCompany(
                foreignBankId,
                foreignCompanyId,
                "IT-FOREIGN"
        );

        insertAccount(
                payrollAccountId,
                bankId,
                productId,
                "IT-ABC",
                "Business Payroll",
                "7812",
                "PAYROLL",
                "ACTIVE"
        );

        insertAccount(
                reserveAccountId,
                bankId,
                productId,
                "IT-ABC",
                "Business Reserve",
                "9632",
                "RESERVE",
                "SUSPENDED"
        );

        UUID otherAccountId = UUID.randomUUID();

        insertAccount(
                otherAccountId,
                bankId,
                productId,
                "IT-XYZ",
                "Other Company Account",
                "8912",
                "OPERATING",
                "ACTIVE"
        );

        UUID foreignAccountId = UUID.randomUUID();

        insertAccount(
                foreignAccountId,
                foreignBankId,
                foreignProductId,
                "IT-FOREIGN",
                "Foreign Bank Account",
                "4521",
                "OPERATING",
                "ACTIVE"
        );

        /*
         * Insert the historical ENDED association first.
         *
         * The partial unique index permits historical
         * records alongside one current LINKED record.
         */
        insertLink(
                oldPayrollLinkId,
                bankId,
                companyId,
                payrollAccountId,
                "ENDED"
        );

        insertLink(
                currentPayrollLinkId,
                bankId,
                companyId,
                payrollAccountId,
                "LINKED"
        );

        /*
         * Simulates a link retained after the source
         * account was suspended.
         *
         * Suspension must not delete digital history.
         */
        insertLink(
                reserveLinkId,
                bankId,
                companyId,
                reserveAccountId,
                "LINKED"
        );

        insertLink(
                otherCompanyLinkId,
                bankId,
                otherCompanyId,
                otherAccountId,
                "LINKED"
        );

        insertLink(
                foreignLinkId,
                foreignBankId,
                foreignCompanyId,
                foreignAccountId,
                "LINKED"
        );
    }

    private UUID orderedLinkId(
            long prefix,
            long position
    ) {

        return new UUID(
                prefix,
                Long.MIN_VALUE | position
        );
    }

    /**
     * Creates a uniquely identified synthetic bank.
     */
    private void insertBank(UUID id) {

        String bankCode = "IT_"
                + id.toString()
                .replace("-", "")
                .substring(0, 16)
                .toUpperCase(Locale.ROOT);

        ownerJdbc.update(
                """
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
                    'Integration Listing Bank',
                    'test@example.com',
                    'integration-test',
                    CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP,
                    1
                )
                """,
                id,
                bankCode
        );
    }

    /**
     * Registers the trusted local identity associated
     * with the synthetic Bank Staff principal.
     */
    private void insertAdministrator() {

        ownerJdbc.update(
                """
                INSERT INTO public.bank_admin (
                    id,
                    bank_id,
                    issuer,
                    subject_ref,
                    display_name,
                    status,
                    created_at,
                    updated_at,
                    version
                )
                VALUES (
                    ?, ?, ?, ?,
                    'Integration Bank Administrator',
                    'ACTIVE',
                    CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP,
                    1
                )
                """,
                UUID.randomUUID(),
                bankId,
                bankStaffIssuer,
                subjectRef
        );
    }

    private void insertProduct(
            UUID bank,
            UUID product
    ) {

        ownerJdbc.update(
                """
                INSERT INTO public.account_type (
                    id,
                    bank_id,
                    product_code,
                    family,
                    display_name,
                    interest_bearing,
                    status,
                    created_by,
                    created_at,
                    updated_at,
                    version
                )
                VALUES (
                    ?, ?,
                    'IT_DDA',
                    'DDA',
                    'Integration Commercial DDA',
                    false,
                    'ACTIVE',
                    'integration-test',
                    CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP,
                    1
                )
                """,
                product,
                bank
        );
    }

    /**
     * Creates a PENDING company with an approved
     * relationship and required business address.
     *
     * These are test fixtures, not registration API tests.
     */
    private void insertCompany(
            UUID bank,
            UUID company,
            String customerRef
    ) {

        ownerJdbc.update(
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
                VALUES (
                    ?, ?, ?, ?,
                    'CORPORATION',
                    'Integration Contact',
                    'test@example.com',
                    ?,
                    'APPROVED',
                    'PENDING',
                    'integration-test',
                    CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP,
                    1,
                    1
                )
                """,
                company,
                bank,
                customerRef,
                "Integration Company " + customerRef,
                "REP-" + customerRef
        );

        ownerJdbc.update(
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
                    ?, ?,
                    'BUSINESS',
                    '100 Test Street',
                    'New York',
                    'NY',
                    '10001',
                    'US',
                    CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP,
                    1
                )
                """,
                UUID.randomUUID(),
                company
        );
    }

    /**
     * Inserts simulated source inventory using the
     * controlled fixture owner connection.
     */
    private void insertAccount(
            UUID account,
            UUID bank,
            UUID product,
            String customerRef,
            String title,
            String lastFour,
            String purpose,
            String status
    ) {

        ownerJdbc.update(
                """
                INSERT INTO public.bank_account (
                    id,
                    bank_id,
                    source_account_ref,
                    owner_customer_ref,
                    account_type_id,
                    title,
                    last_four,
                    purpose,
                    currency,
                    status,
                    created_at,
                    updated_at,
                    version,
                    epoch
                )
                VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?,
                    'USD',
                    ?,
                    CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP,
                    1,
                    1
                )
                """,
                account,
                bank,
                "IT-SOURCE-" + account,
                customerRef,
                product,
                title,
                lastFour,
                purpose,
                status
        );
    }

    /**
     * Inserts a valid current or historical link.
     *
     * ENDED records must contain an ended_at timestamp.
     */
    private void insertLink(
            UUID link,
            UUID bank,
            UUID company,
            UUID account,
            String status
    ) {

        ownerJdbc.update(
                """
                INSERT INTO public.company_account_link (
                    id,
                    bank_id,
                    company_id,
                    account_id,
                    status,
                    ended_at,
                    created_by,
                    created_at,
                    updated_at,
                    version,
                    reason
                )
                VALUES (
                    ?, ?, ?, ?, ?,
                    CASE
                        WHEN ? = 'ENDED'
                        THEN CURRENT_TIMESTAMP
                        ELSE NULL
                    END,
                    'integration-test',
                    CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP,
                    ?,
                    'Authorized integration fixture'
                )
                """,
                link,
                bank,
                company,
                account,
                status,
                status,
                "ENDED".equals(status) ? 2L : 1L
        );
    }

    /**
     * Establishes a synthetic authenticated principal.
     *
     * BankScopePolicy still resolves actual local
     * administrator authority from PostgreSQL.
     *
     * Cryptographic JWT verification is covered by
     * the existing security test suite.
     */
    private void authenticate(String subject) {

        Instant now = Instant.now();

        Jwt jwt = Jwt.withTokenValue("integration-test-token")
                .header("alg", "RS256")
                .issuer(bankStaffIssuer)
                .subject(subject)
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300))
                .audience(List.of("commercial-banking-api"))
                .claim("amr", List.of("pwd", "otp"))
                .build();

        JwtAuthenticationToken authentication =
                new JwtAuthenticationToken(
                        jwt,
                        List.of()
                );

        var context =
                SecurityContextHolder.createEmptyContext();

        context.setAuthentication(authentication);

        SecurityContextHolder.setContext(context);
    }

    // --------------------------------------------------
    // TEST 1 — Actual Hibernate projection and history
    // --------------------------------------------------

    @Test
    void shouldReturnCurrentAndHistoricalCompanyLinks() {

        CompanyAccountLinkPage page =
                service.list(
                        query(companyId, null, 25, null)
                );

        assertEquals(
                List.of(
                        oldPayrollLinkId,
                        currentPayrollLinkId,
                        reserveLinkId
                ),
                ids(page)
        );

        assertNull(page.nextCursor());

        CompanyAccountLinkItem historical =
                page.items().get(0);

        CompanyAccountLinkItem current =
                page.items().get(1);

        CompanyAccountLinkItem reserve =
                page.items().get(2);

        /*
         * Both payroll associations reference the
         * same underlying source account.
         */
        assertEquals(
                payrollAccountId,
                historical.accountId()
        );

        assertEquals(
                payrollAccountId,
                current.accountId()
        );

        assertEquals(
                CompanyAccountLinkStatus.ENDED,
                historical.linkStatus()
        );

        assertNotNull(historical.endedAt());

        assertEquals(2L, historical.version().longValue());

        assertEquals(
                CompanyAccountLinkStatus.LINKED,
                current.linkStatus()
        );

        assertNull(current.endedAt());

        assertEquals(1L, current.version().longValue());

        // Verify actual projection field mapping.
        assertEquals(companyId, current.companyId());
        assertEquals(productId, current.accountTypeId());
        assertEquals("Business Payroll", current.title());
        assertEquals("7812", current.lastFour());
        assertEquals("USD", current.currency());

        assertEquals(
                BankAccountPurpose.PAYROLL,
                current.purpose()
        );

        assertEquals(
                BankAccountStatus.ACTIVE,
                current.accountStatus()
        );

        assertNotNull(current.createdAt());

        /*
         * Source account suspension does not remove
         * its existing digital association.
         */
        assertEquals(
                BankAccountStatus.SUSPENDED,
                reserve.accountStatus()
        );

        assertEquals(
                CompanyAccountLinkStatus.LINKED,
                reserve.linkStatus()
        );

        assertEquals(
                reserveAccountId,
                reserve.accountId()
        );

        /*
         * Reading a link must not advance its version.
         * Verify committed PostgreSQL state directly.
         */
        assertEquals(
                1L,
                jdbcTemplate.queryForObject(
                        """
                        SELECT version
                        FROM public.company_account_link
                        WHERE id = ?
                          AND bank_id = ?
                        """,
                        Long.class,
                        currentPayrollLinkId,
                        bankId
                ).longValue()
        );
    }

    // --------------------------------------------------
    // TEST 2 — LINKED and ENDED filters
    // --------------------------------------------------

    @Test
    void shouldFilterByDigitalLinkStatus() {

        CompanyAccountLinkPage linked =
                service.list(
                        query(
                                companyId,
                                CompanyAccountLinkStatus.LINKED,
                                25,
                                null
                        )
                );

        assertEquals(
                List.of(
                        currentPayrollLinkId,
                        reserveLinkId
                ),
                ids(linked)
        );

        CompanyAccountLinkPage ended =
                service.list(
                        query(
                                companyId,
                                CompanyAccountLinkStatus.ENDED,
                                25,
                                null
                        )
                );

        assertEquals(
                List.of(oldPayrollLinkId),
                ids(ended)
        );

        assertNull(linked.nextCursor());
        assertNull(ended.nextCursor());
    }

    // --------------------------------------------------
    // TEST 3 — Tenant filtering before pagination
    // --------------------------------------------------

    @Test
    void shouldPaginateWithoutSkippingOrDuplicatingLinks() {

        CompanyAccountLinkPage first =
                service.list(
                        query(companyId, null, 1, null)
                );

        assertEquals(
                List.of(oldPayrollLinkId),
                ids(first)
        );

        assertNotNull(first.nextCursor());

        CompanyAccountLinkPage second =
                service.list(
                        query(
                                companyId,
                                null,
                                1,
                                first.nextCursor()
                        )
                );

        assertEquals(
                List.of(currentPayrollLinkId),
                ids(second)
        );

        assertNotNull(second.nextCursor());

        CompanyAccountLinkPage third =
                service.list(
                        query(
                                companyId,
                                null,
                                1,
                                second.nextCursor()
                        )
                );

        assertEquals(
                List.of(reserveLinkId),
                ids(third)
        );

        assertNull(third.nextCursor());

        /*
         * Other-company and foreign-bank link IDs
         * were interleaved between these records.
         *
         * Receiving all three expected pages proves
         * that tenant filters precede page slicing
         * for this fixture.
         */
        assertFalse(ids(first).contains(otherCompanyLinkId));
        assertFalse(ids(second).contains(otherCompanyLinkId));
        assertFalse(ids(third).contains(foreignLinkId));
    }

    // --------------------------------------------------
    // TEST 4 — Existing company without links
    // --------------------------------------------------

    @Test
    void shouldReturnEmptyPageForCompanyWithoutLinks() {

        CompanyAccountLinkPage page =
                service.list(
                        query(emptyCompanyId, null, 25, null)
                );

        assertTrue(page.items().isEmpty());

        assertNull(page.nextCursor());

        assertEquals(25, page.pageSize());
    }

    // --------------------------------------------------
    // TEST 5 — Same-bank company separation
    // --------------------------------------------------

    @Test
    void shouldReturnOnlySelectedCompanyLinks() {

        CompanyAccountLinkPage page =
                service.list(
                        query(otherCompanyId, null, 25, null)
                );

        assertEquals(
                List.of(otherCompanyLinkId),
                ids(page)
        );

        assertTrue(
                page.items().stream().allMatch(
                        item -> otherCompanyId.equals(
                                item.companyId()
                        )
                )
        );

        /*
         * Bank Admins may inspect other companies
         * within their own authorized bank.
         *
         * They must not receive a combined list of
         * unrelated company records.
         */
        assertFalse(
                ids(page).contains(currentPayrollLinkId)
        );

        assertNull(page.nextCursor());
    }

    // --------------------------------------------------
    // TEST 6 — Foreign and nonexistent company isolation
    // --------------------------------------------------

    @Test
    void shouldRejectForeignAndUnknownCompanies() {

        assertThrows(
                CompanyNotFoundException.class,
                () -> service.list(
                        query(
                                foreignCompanyId,
                                null,
                                25,
                                null
                        )
                )
        );

        assertThrows(
                CompanyNotFoundException.class,
                () -> service.list(
                        query(
                                UUID.randomUUID(),
                                null,
                                25,
                                null
                        )
                )
        );

        /*
         * Both failures are mapped to the same safe
         * public 404 contract by our controller advice.
         *
         * Internal exception messages need not match.
         */
    }

    // --------------------------------------------------
    // TEST 7 — Repository-level scope protection
    // --------------------------------------------------

    @Test
    void shouldReturnNoRowsForMismatchedBankAndCompany() {

        /*
         * Defense in depth:
         *
         * Even if the repository receives a company
         * identifier belonging to another bank,
         * the mandatory scope predicates exclude it.
         */
        List<CompanyAccountLinkItem> result =
                linkRepository.findCompanyLinkWindow(
                        bankId,
                        foreignCompanyId,
                        null,
                        null,
                        25
                );

        assertTrue(result.isEmpty());

        List<CompanyAccountLinkItem> reverseScope =
                linkRepository.findCompanyLinkWindow(
                        foreignBankId,
                        companyId,
                        null,
                        null,
                        25
                );

        assertTrue(reverseScope.isEmpty());
    }

    // --------------------------------------------------
    // TEST 8 — Real database-backed local authorization
    // --------------------------------------------------

    @Test
    void shouldRejectUnregisteredBankStaffIdentity() {

        /*
         * A synthetic Bank Staff principal with no
         * matching local Bank Admin record must not
         * receive account link information.
         */
        authenticate(
                "unregistered-admin-" + UUID.randomUUID()
        );

        assertThrows(
                UnauthorizedBankAdminException.class,
                () -> service.list(
                        query(companyId, null, 25, null)
                )
        );
    }

    private CompanyAccountLinkQuery query(
            UUID selectedCompany,
            CompanyAccountLinkStatus status,
            int pageSize,
            String cursor
    ) {

        return new CompanyAccountLinkQuery(
                selectedCompany,
                status,
                pageSize,
                cursor
        );
    }

    private List<UUID> ids(
            CompanyAccountLinkPage page
    ) {

        return page.items()
                .stream()
                .map(CompanyAccountLinkItem::id)
                .toList();
    }

    /**
     * Remove only the isolated synthetic fixtures.
     *
     * Never truncate tables or delete development
     * records.
     *
     * Foreign-key dependencies require child records
     * to be removed before their parent records.
     */
    @AfterEach
    void cleanUp() {

        SecurityContextHolder.clearContext();

        if (!fixturesCreated) {

            return;
        }

        ownerTransaction.executeWithoutResult(status -> {

            removeBankFixtures(bankId);

            removeBankFixtures(foreignBankId);
        });

        fixturesCreated = false;
    }

    /**
     * Removes isolated synthetic integration test fixtures.
     *
     * Dependent records must be deleted before parent records
     * to preserve PostgreSQL foreign key integrity.
     *
     * This method is restricted to the guarded integration
     * database and uses the fixture owner's connection.
     */
    private void removeBankFixtures(UUID fixtureBankId) {

        // 1. Remove command receipts.
        ownerJdbc.update(
                """
                DELETE FROM public.command_receipt
                WHERE bank_id = ?
                """,
                fixtureBankId
        );

        // 2. Remove synthetic audit evidence.
        ownerJdbc.update(
                """
                DELETE FROM public.audit_log
                WHERE bank_id = ?
                """,
                fixtureBankId
        );

        // 3. Remove historical user account assignments.
        ownerJdbc.update(
                """
                DELETE FROM public.user_account_access
                WHERE company_id IN (
                    SELECT id
                    FROM public.company
                    WHERE bank_id = ?
                )
                """,
                fixtureBankId
        );

        // 4. Remove synthetic company users.
        ownerJdbc.update(
                """
                DELETE FROM public.company_user
                WHERE company_id IN (
                    SELECT id
                    FROM public.company
                    WHERE bank_id = ?
                )
                """,
                fixtureBankId
        );

        // 5. Remove current and historical digital links.
        ownerJdbc.update(
                """
                DELETE FROM public.company_account_link
                WHERE bank_id = ?
                """,
                fixtureBankId
        );

        // 6. Remove company addresses.
        ownerJdbc.update(
                """
                DELETE FROM public.company_address
                WHERE company_id IN (
                    SELECT id
                    FROM public.company
                    WHERE bank_id = ?
                )
                """,
                fixtureBankId
        );

        // 7. Remove companies after their dependencies.
        ownerJdbc.update(
                """
                DELETE FROM public.company
                WHERE bank_id = ?
                """,
                fixtureBankId
        );

        // 8. Remove synthetic source account inventory.
        ownerJdbc.update(
                """
                DELETE FROM public.bank_account
                WHERE bank_id = ?
                """,
                fixtureBankId
        );

        // 9. Remove account products.
        ownerJdbc.update(
                """
                DELETE FROM public.account_type
                WHERE bank_id = ?
                """,
                fixtureBankId
        );

        // 10. Remove synthetic bank administrators.
        ownerJdbc.update(
                """
                DELETE FROM public.bank_admin
                WHERE bank_id = ?
                """,
                fixtureBankId
        );

        // 11. Remove the synthetic bank last.
        ownerJdbc.update(
                """
                DELETE FROM public.bank
                WHERE id = ?
                """,
                fixtureBankId
        );
    }
    /**
     * Verifies that privileged company lookup acquires
     * access only to companies belonging to the authorized
     * bank.
     *
     * The locking query must not retrieve foreign companies
     * or nonexistent resources.
     */
    @Test
    void shouldLockOnlyCompanyWithinAuthorizedBank() {

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {

            var company = companyRepository
                    .lockByIdAndBankId(
                            companyId,
                            bankId
                    )
                    .orElseThrow();

            assertEquals(
                    companyId,
                    company.getId()
            );

            assertEquals(
                    bankId,
                    company.getBankId()
            );

            /*
             * A company belonging to another bank
             * must not be returned or locked.
             */
            assertTrue(
                    companyRepository
                            .lockByIdAndBankId(
                                    foreignCompanyId,
                                    bankId
                            )
                            .isEmpty()
            );

            /*
             * A nonexistent company must produce the
             * same empty scoped lookup result.
             */
            assertTrue(
                    companyRepository
                            .lockByIdAndBankId(
                                    UUID.randomUUID(),
                                    bankId
                            )
                            .isEmpty()
            );
        });
    }

    /**
     * A pessimistic lock must be held within an existing
     * business transaction.
     *
     * Prevent callers from acquiring a short-lived lock
     * that would be released before ownership validation
     * and link insertion are complete.
     */
    @Test
    void shouldRejectCompanyLockWithoutExistingTransaction() {

        assertThrows(

                IllegalTransactionStateException.class,

                () -> companyRepository.lockByIdAndBankId(
                        companyId,
                        bankId
                )
        );
    }

    /**
     * Verifies that the repository acquires an actual
     * PostgreSQL row lock rather than performing only
     * a normal scoped lookup.
     *
     * A separate database connection attempts to acquire
     * a conflicting lock using NOWAIT.
     *
     * PostgreSQL must reject that competing lock while
     * the application transaction holds the company row.
     */
    @Test
    void shouldPreventConflictingCompanyRowLock() {

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {

            /*
             * Acquire the company lock through the
             * banking_app application transaction.
             */
            companyRepository
                    .lockByIdAndBankId(
                            companyId,
                            bankId
                    )
                    .orElseThrow();

            /*
             * ownerJdbc uses the separate banking_owner
             * DataSource established during fixture setup.
             *
             * NOWAIT prevents the competing connection
             * from blocking indefinitely.
             *
             * No company data is modified by this query.
             */
            DataAccessException exception = assertThrows(

                    DataAccessException.class,

                    () -> ownerJdbc.queryForObject(
                            """
                            SELECT id
                            FROM public.company
                            WHERE id = ?
                              AND bank_id = ?
                            FOR UPDATE NOWAIT
                            """,
                            UUID.class,
                            companyId,
                            bankId
                    )
            );

            /*
             * PostgreSQL SQLSTATE 55P03:
             * lock_not_available.
             *
             * Verify the actual database failure reason,
             * rather than accepting an unrelated SQL error.
             */
            SQLException cause = assertInstanceOf(

                    SQLException.class,

                    exception.getMostSpecificCause()
            );

            assertEquals(
                    "55P03",
                    cause.getSQLState()
            );
        });

        /*
         * After the application transaction completes,
         * the company row must become lockable again.
         */
        UUID unlockedCompanyId = ownerJdbc.queryForObject(
                """
                SELECT id
                FROM public.company
                WHERE id = ?
                  AND bank_id = ?
                FOR UPDATE NOWAIT
                """,
                UUID.class,
                companyId,
                bankId
        );

        assertEquals(
                companyId,
                unlockedCompanyId
        );
    }

    @Test
    void shouldLockOnlyProductWithinAuthorizedBank() {

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {

            var product = productRepository
                    .lockForLinkByIdAndBankId(
                            productId,
                            bankId
                    )
                    .orElseThrow();

            assertEquals(productId, product.getId());

            assertEquals(bankId, product.getBankId());

            assertEquals(
                    AccountTypeStatus.ACTIVE,
                    product.getStatus()
            );

            // Foreign products must not be returned or locked.
            assertTrue(
                    productRepository
                            .lockForLinkByIdAndBankId(
                                    foreignProductId,
                                    bankId
                            )
                            .isEmpty()
            );

            assertTrue(
                    productRepository
                            .lockForLinkByIdAndBankId(
                                    UUID.randomUUID(),
                                    bankId
                            )
                            .isEmpty()
            );
        });
    }

    @Test
    void shouldRejectProductLockWithoutTransaction() {

        assertThrows(

                IllegalTransactionStateException.class,

                () -> productRepository
                        .lockForLinkByIdAndBankId(
                                productId,
                                bankId
                        )
        );
    }

    @Test
    void shouldPreventConflictingProductRowLock() {

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {

            productRepository
                    .lockForLinkByIdAndBankId(
                            productId,
                            bankId
                    )
                    .orElseThrow();

            /*
             * The separate owner connection must not acquire
             * a conflicting product lock while the business
             * transaction protects product eligibility.
             */
            DataAccessException exception = assertThrows(

                    DataAccessException.class,

                    () -> ownerJdbc.queryForObject(
                            """
                            SELECT id
                            FROM public.account_type
                            WHERE id = ?
                              AND bank_id = ?
                            FOR UPDATE NOWAIT
                            """,
                            UUID.class,
                            productId,
                            bankId
                    )
            );

            SQLException cause = assertInstanceOf(

                    SQLException.class,

                    exception.getMostSpecificCause()
            );

            assertEquals("55P03", cause.getSQLState());
        });

        // The product must become lockable after commit.
        UUID unlockedProduct = ownerJdbc.queryForObject(
                """
                SELECT id
                FROM public.account_type
                WHERE id = ?
                  AND bank_id = ?
                FOR UPDATE NOWAIT
                """,
                UUID.class,
                productId,
                bankId
        );

        assertEquals(productId, unlockedProduct);
    }

    /**
     * Creates an isolated source account with no live link.
     *
     * Uses the guarded integration fixture transaction.
     * Existing bank-scoped cleanup removes this account.
     */
    private UUID createUnlinkedAccount(String customerRef) {

        UUID accountId = UUID.randomUUID();

        ownerTransaction.executeWithoutResult(status ->

                insertAccount(

                        accountId,
                        bankId,
                        productId,
                        customerRef,
                        "Unlinked Integration Account",
                        "1234",
                        "OPERATING",
                        "ACTIVE"
                )
        );

        return accountId;
    }

    private CompanyAccountLinkEndCommand endCommand(
            UUID linkId,
            long version
    ) {

        return new CompanyAccountLinkEndCommand(
                companyId,
                linkId,
                version,
                "Verified digital account withdrawal"
        );
    }

    /**
     * Counts only successful withdrawal audit events
     * belonging to the isolated synthetic company.
     */
    /**
     * Counts successful digital account link withdrawals
     * without including independently committed denials.
     */
    private long countWithdrawalAudits() {

        return ownerJdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.audit_log
                WHERE bank_id = ?
                  AND company_id = ?
                  AND action = 'COMPANY_ACCOUNT_LINK.END'
                  AND outcome = 'SUCCESS'
                """,
                Long.class,
                bankId,
                companyId
        );
    }
    private java.util.Map<String, Object> readLinkState(UUID linkId) {

        return jdbcTemplate.queryForMap(
                """
                SELECT status, version, ended_at, reason
                FROM public.company_account_link
                WHERE id = ?
                  AND bank_id = ?
                  AND company_id = ?
                """,
                linkId,
                bankId,
                companyId
        );
    }

    private java.util.Map<String, Object> readSourceState(UUID accountId) {

        return jdbcTemplate.queryForMap(
                """
                SELECT status, version, epoch, updated_at
                FROM public.bank_account
                WHERE id = ?
                  AND bank_id = ?
                """,
                accountId,
                bankId
        );
    }
    @Test
    void shouldAcceptEligibleUnlinkedAccount() {

        UUID accountId = createUnlinkedAccount("IT-ABC");

        var command = new CompanyAccountLinkCreateCommand(
                companyId,
                accountId,
                "Verified integration account ownership"
        );

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {

            var actor = bankScopePolicy.resolveActor();

            assertDoesNotThrow(() ->
                    eligibility.requireLinkable(
                            actor,
                            command
                    )
            );
        });

        /*
         * Eligibility validation alone must never create
         * a digital association or modify source inventory.
         */
        assertEquals(
                0L,
                jdbcTemplate.queryForObject(
                        """
                        SELECT count(*)
                        FROM public.company_account_link
                        WHERE account_id = ?
                          AND bank_id = ?
                        """,
                        Long.class,
                        accountId,
                        bankId
                ).longValue()
        );

        assertEquals(
                1L,
                jdbcTemplate.queryForObject(
                        """
                        SELECT version
                        FROM public.bank_account
                        WHERE id = ?
                          AND bank_id = ?
                        """,
                        Long.class,
                        accountId,
                        bankId
                ).longValue()
        );
    }

    @Test
    void shouldRejectLinkingAccountWithRetiredProduct() {

        UUID accountId = createUnlinkedAccount("IT-ABC");

        /*
         * Simulate a product retirement that committed
         * before the link creation transaction started.
         *
         * This modifies only the synthetic integration fixture.
         */
        ownerTransaction.executeWithoutResult(status -> {

            assertEquals(
                    1,
                    ownerJdbc.update(
                            """
                            UPDATE public.account_type
                            SET status = 'RETIRED',
                                version = version + 1,
                                updated_at = CURRENT_TIMESTAMP
                            WHERE id = ?
                              AND bank_id = ?
                            """,
                            productId,
                            bankId
                    )
            );
        });

        var command = new CompanyAccountLinkCreateCommand(
                companyId,
                accountId,
                "Verify retired product rejection"
        );

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        var exception = assertThrows(

                AccountLinkPolicyException.class,

                () -> transaction.executeWithoutResult(status ->

                        eligibility.requireLinkable(

                                bankScopePolicy.resolveActor(),

                                command
                        )
                )
        );

        assertEquals(
                AccountLinkPolicyException.Failure.PRODUCT_NOT_ACTIVE,
                exception.getFailure()
        );
    }

    @Test
    void shouldRejectAccountWithExistingLiveLink() {

        /*
         * The payroll fixture already has one historical
         * ENDED link and one current LINKED association.
         */
        var command = new CompanyAccountLinkCreateCommand(

                companyId,

                payrollAccountId,

                "Verify duplicate account link rejection"
        );

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        var exception = assertThrows(

                AccountLinkPolicyException.class,

                () -> transaction.executeWithoutResult(status ->

                        eligibility.requireLinkable(

                                bankScopePolicy.resolveActor(),

                                command
                        )
                )
        );

        assertEquals(
                AccountLinkPolicyException.Failure.LIVE_LINK_EXISTS,
                exception.getFailure()
        );
    }

    @Test
    void shouldRejectAccountOwnedByDifferentCustomer() {

        /*
         * Both resources belong to the same bank,
         * but the account belongs to another customer.
         */
        UUID accountId = createUnlinkedAccount("IT-XYZ");

        var command = new CompanyAccountLinkCreateCommand(

                companyId,

                accountId,

                "Verify customer ownership isolation"
        );

        TransactionTemplate transaction =
                new TransactionTemplate(transactionManager);

        assertThrows(

                BankAccountNotFoundException.class,

                () -> transaction.executeWithoutResult(status ->

                        eligibility.requireLinkable(

                                bankScopePolicy.resolveActor(),

                                command
                        )
                )
        );
    }

    /**
     * Creates a validated command for an eligible synthetic account.
     */
    private CompanyAccountLinkCreateCommand createLinkCommand(
            UUID accountId
    ) {
        return new CompanyAccountLinkCreateCommand(
                companyId,
                accountId,
                "Verified integration account ownership"
        );
    }

    /**
     * Counts digital associations for the selected source account.
     */
    private long countAccountLinks(UUID accountId) {

        return jdbcTemplate.queryForObject(
                """
                SELECT count(*)
                FROM public.company_account_link
                WHERE bank_id = ?
                  AND company_id = ?
                  AND account_id = ?
                """,
                Long.class,
                bankId,
                companyId,
                accountId
        );
    }

    /**
     * Counts successful creation audit records for this test bank.
     */
    /**
     * Counts successful account link creations within
     * the synthetic bank and company scope.
     *
     * Independent denial records must not be counted
     * as successful business mutations.
     */
    private long countCreationAudits() {

        return ownerJdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.audit_log
                WHERE bank_id = ?
                  AND company_id = ?
                  AND action = 'COMPANY_ACCOUNT_LINK.CREATE'
                  AND outcome = 'SUCCESS'
                """,
                Long.class,
                bankId,
                companyId
        );
    }
    /**
     * Counts retained successful command receipts.
     */
    private long countCreationReceipts() {

        return jdbcTemplate.queryForObject(
                """
                SELECT count(*)
                FROM public.command_receipt
                WHERE bank_id = ?
                  AND company_id = ?
                  AND route =
                      'POST /api/v1/bank/companies/{companyId}/links'
                """,
                Long.class,
                bankId,
                companyId
        );
    }

    private long countSourceInventory() {

        return jdbcTemplate.queryForObject(
                """
                SELECT count(*)
                FROM public.bank_account
                WHERE bank_id = ?
                """,
                Long.class,
                bankId
        );
    }

    /**
     * Verifies that no partial successful mutation remains.
     */
    private void assertNoCreationCommitted(UUID accountId) {

        assertEquals(0L, countAccountLinks(accountId));

        assertEquals(0L, countCreationAudits());

        assertEquals(0L, countCreationReceipts());
    }
    @Test
    void shouldCreateLinkAndReplayOriginalResult() {

        UUID accountId = createUnlinkedAccount("IT-ABC");

        var command = createLinkCommand(accountId);

        String key = UUID.randomUUID().toString();

        UUID correlationId = UUID.randomUUID();

        long inventoryBefore = countSourceInventory();

        // First execution must create the link, audit and receipt.
        var first = creationService.create(
                command,
                key,
                correlationId
        );

        UUID linkId = UUID.fromString(first.resultRef());

        assertEquals(201, first.responseStatus());

        assertEquals(1L, countAccountLinks(accountId));
        assertEquals(1L, countCreationAudits());
        assertEquals(1L, countCreationReceipts());

        // Verify actual persisted link state.
        var link = jdbcTemplate.queryForMap(
                """
                SELECT status, version, account_id, company_id
                FROM public.company_account_link
                WHERE id = ?
                  AND bank_id = ?
                """,
                linkId,
                bankId
        );

        assertEquals("LINKED", link.get("status"));
        assertEquals(1L, link.get("version"));
        assertEquals(accountId, link.get("account_id"));
        assertEquals(companyId, link.get("company_id"));

        // Verify persisted audit evidence and correlation.
        var audit = jdbcTemplate.queryForMap(
                """
                SELECT target_ref,
                       correlation_id,
                       before_state,
                       after_state ->> 'accountId' AS account_id,
                       after_state ->> 'status' AS link_status,
                       after_state ->> 'version' AS link_version
                FROM public.audit_log
                WHERE bank_id = ?
                  AND company_id = ?
                  AND action = 'COMPANY_ACCOUNT_LINK.CREATE'
                  AND outcome = 'SUCCESS'
                """,
                bankId,
                companyId
        );

        assertEquals(linkId.toString(), audit.get("target_ref"));
        assertEquals(correlationId, audit.get("correlation_id"));
        assertNull(audit.get("before_state"));
        assertEquals(accountId.toString(), audit.get("account_id"));
        assertEquals("LINKED", audit.get("link_status"));
        assertEquals("1", audit.get("link_version"));

        // Verify the receipt stores digests, not raw keys.
        var receipt = jdbcTemplate.queryForMap(
                """
                SELECT key_digest,
                       body_digest,
                       result_ref,
                       response_status
                FROM public.command_receipt
                WHERE bank_id = ?
                  AND company_id = ?
                  AND route =
                      'POST /api/v1/bank/companies/{companyId}/links'
                """,
                bankId,
                companyId
        );

        assertArrayEquals(
                CommandDigests.keyDigest(key),
                (byte[]) receipt.get("key_digest")
        );

        assertArrayEquals(
                CompanyAccountLinkDigest.compute(command),
                (byte[]) receipt.get("body_digest")
        );

        assertEquals(first.resultRef(), receipt.get("result_ref"));
        assertEquals(201, receipt.get("response_status"));

        // Identical retry must return the original result.
        var replay = creationService.create(
                command,
                key,
                UUID.randomUUID()
        );

        assertEquals(first, replay);

        // Replay must not repeat any successful database write.
        assertEquals(1L, countAccountLinks(accountId));
        assertEquals(1L, countCreationAudits());
        assertEquals(1L, countCreationReceipts());

        // Digital linking must never create source inventory.
        assertEquals(inventoryBefore, countSourceInventory());
    }
    @Test
    void shouldRejectChangedCommandWithSameKey() {

        UUID accountId = createUnlinkedAccount("IT-ABC");

        String key = UUID.randomUUID().toString();

        creationService.create(
                createLinkCommand(accountId),
                key,
                UUID.randomUUID()
        );

        var changedCommand = new CompanyAccountLinkCreateCommand(
                companyId,
                accountId,
                "Different ownership justification"
        );

        assertThrows(
                IdempotencyConflictException.class,
                () -> creationService.create(
                        changedCommand,
                        key,
                        UUID.randomUUID()
                )
        );

        // The original successful operation remains unchanged.
        assertEquals(1L, countAccountLinks(accountId));
        assertEquals(1L, countCreationAudits());
        assertEquals(1L, countCreationReceipts());
    }
    @Test
    void shouldRejectDuplicateLinkWithDifferentKey() {

        UUID accountId = createUnlinkedAccount("IT-ABC");

        var command = createLinkCommand(accountId);

        creationService.create(
                command,
                UUID.randomUUID().toString(),
                UUID.randomUUID()
        );

        // A different key represents a new creation attempt,
        // not an authorized replay of the original command.
        var exception = assertThrows(
                AccountLinkPolicyException.class,
                () -> creationService.create(
                        command,
                        UUID.randomUUID().toString(),
                        UUID.randomUUID()
                )
        );

        assertEquals(
                AccountLinkPolicyException.Failure.LIVE_LINK_EXISTS,
                exception.getFailure()
        );

        assertEquals(1L, countAccountLinks(accountId));
        assertEquals(1L, countCreationAudits());
        assertEquals(1L, countCreationReceipts());
    }
    @Test
    void shouldRejectExpiredCreationReceipt() {

        UUID accountId = createUnlinkedAccount("IT-ABC");

        var command = createLinkCommand(accountId);

        String key = UUID.randomUUID().toString();

        creationService.create(
                command,
                key,
                UUID.randomUUID()
        );

        /*
         * Fixture-only modification simulates an expired receipt.
         * Ordinary application operations cannot update receipts.
         */
        ownerTransaction.executeWithoutResult(status -> {

            assertEquals(
                    1,
                    ownerJdbc.update(
                            """
                            UPDATE public.command_receipt
                            SET created_at =
                                clock_timestamp() - INTERVAL '25 hours'
                            WHERE bank_id = ?
                              AND company_id = ?
                              AND key_digest = ?
                            """,
                            bankId,
                            companyId,
                            CommandDigests.keyDigest(key)
                    )
            );
        });

        assertThrows(
                IdempotencyConflictException.class,
                () -> creationService.create(
                        command,
                        key,
                        UUID.randomUUID()
                )
        );

        assertEquals(1L, countAccountLinks(accountId));
        assertEquals(1L, countCreationAudits());
        assertEquals(1L, countCreationReceipts());
    }
    @Test
    void shouldRejectReplayAfterAdministratorDisabled() {

        UUID accountId = createUnlinkedAccount("IT-ABC");

        var command = createLinkCommand(accountId);

        String key = UUID.randomUUID().toString();

        creationService.create(
                command,
                key,
                UUID.randomUUID()
        );

        // Withdraw local Bank Admin authority.
        ownerTransaction.executeWithoutResult(status -> {

            assertEquals(
                    1,
                    ownerJdbc.update(
                            """
                            UPDATE public.bank_admin
                            SET status = 'DISABLED',
                                version = version + 1,
                                updated_at = CURRENT_TIMESTAMP
                            WHERE bank_id = ?
                              AND subject_ref = ?
                            """,
                            bankId,
                            subjectRef
                    )
            );
        });

        /*
         * A retained successful receipt must never bypass
         * current administrator authorization.
         */
        assertThrows(
                UnauthorizedBankAdminException.class,
                () -> creationService.create(
                        command,
                        key,
                        UUID.randomUUID()
                )
        );

        assertEquals(1L, countAccountLinks(accountId));
        assertEquals(1L, countCreationAudits());
        assertEquals(1L, countCreationReceipts());
    }
    @Test
    void shouldRollbackLinkWhenAuditInsertionFails() {

        UUID accountId = createUnlinkedAccount("IT-ABC");

        var command = createLinkCommand(accountId);

        String key = UUID.randomUUID().toString();

        long inventoryBefore = countSourceInventory();

        /*
         * Execute the real audit INSERT twice using the
         * same audit UUID.
         *
         * The second insertion violates PostgreSQL's
         * primary key constraint.
         *
         * Only the first service attempt is fault-injected.
         */
        doAnswer(invocation -> {

            invocation.callRealMethod();

            invocation.callRealMethod();

            return null;

        }).doCallRealMethod()
                .when(auditLogRepository)
                .insertCompanyAccountLinkCreated(
                        any(UUID.class),
                        any(CompanyAccountLinkCreatedAudit.class)
                );

        assertThrows(
                DataIntegrityViolationException.class,
                () -> creationService.create(
                        command,
                        key,
                        UUID.randomUUID()
                )
        );

        // Both the flushed link and first audit INSERT must roll back.
        assertNoCreationCommitted(accountId);

        assertEquals(inventoryBefore, countSourceInventory());

        /*
         * After audit recovery, retrying the same key
         * must execute successfully because no successful
         * receipt survived the failed transaction.
         */
        var retry = creationService.create(
                command,
                key,
                UUID.randomUUID()
        );

        assertEquals(201, retry.responseStatus());

        assertEquals(1L, countAccountLinks(accountId));
        assertEquals(1L, countCreationAudits());
        assertEquals(1L, countCreationReceipts());

        assertEquals(inventoryBefore, countSourceInventory());
    }
    /**
     * Verifies that link creation, success auditing and
     * command receipt persistence share one transaction.
     *
     * All three records must exist inside the transaction
     * and disappear together after rollback.
     */
    @Test
    void shouldRollbackLinkAuditAndReceiptTogether() {

        UUID accountId = prepareConcurrentCreationAccount();

        UUID correlationId = UUID.randomUUID();

        String key = "ROLLBACK-" + UUID.randomUUID();

        var command = new CompanyAccountLinkCreateCommand(
                companyId,
                accountId,
                "Verified account linking rollback test"
        );

        var transaction = new TransactionTemplate(
                denialTestTransactionManager
        );

        transaction.setIsolationLevel(
                TransactionDefinition.ISOLATION_READ_COMMITTED
        );

        String resultRef = transaction.execute(status -> {

            var result = creationService.create(
                    command,
                    key,
                    correlationId
            );

            assertEquals(201, result.responseStatus());

            UUID linkId = UUID.fromString(result.resultRef());

            /*
             * Use the application JdbcTemplate inside the
             * transaction to observe uncommitted records.
             */
            assertEquals(
                    1L,
                    rollbackTestJdbc.queryForObject(
                            """
                            SELECT COUNT(*)
                            FROM public.company_account_link
                            WHERE bank_id = ?
                              AND company_id = ?
                              AND id = ?
                            """,
                            Long.class,
                            bankId,
                            companyId,
                            linkId
                    )
            );

            // The mandatory success audit must already exist.
            assertEquals(
                    1L,
                    rollbackTestJdbc.queryForObject(
                            """
                            SELECT COUNT(*)
                            FROM public.audit_log
                            WHERE bank_id = ?
                              AND company_id = ?
                              AND correlation_id = ?
                              AND action = 'COMPANY_ACCOUNT_LINK.CREATE'
                              AND outcome = 'SUCCESS'
                            """,
                            Long.class,
                            bankId,
                            companyId,
                            correlationId
                    )
            );

            // The successful command receipt must also exist.
            assertEquals(
                    1L,
                    rollbackTestJdbc.queryForObject(
                            """
                            SELECT COUNT(*)
                            FROM public.command_receipt
                            WHERE bank_id = ?
                              AND company_id = ?
                              AND result_ref = ?
                            """,
                            Long.class,
                            bankId,
                            companyId,
                            result.resultRef()
                    )
            );

            // Deliberately roll back the complete business operation.
            status.setRollbackOnly();

            return result.resultRef();
        });

        assertNotNull(resultRef);

        /*
         * The transaction has completed.
         *
         * Use the independent fixture-owner connection
         * to verify that none of the three records committed.
         */
        assertEquals(
                0L,
                ownerJdbc.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM public.company_account_link
                        WHERE bank_id = ?
                          AND company_id = ?
                          AND id = ?
                        """,
                        Long.class,
                        bankId,
                        companyId,
                        UUID.fromString(resultRef)
                )
        );

        assertEquals(
                0L,
                ownerJdbc.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM public.audit_log
                        WHERE bank_id = ?
                          AND correlation_id = ?
                        """,
                        Long.class,
                        bankId,
                        correlationId
                )
        );

        assertEquals(
                0L,
                ownerJdbc.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM public.command_receipt
                        WHERE bank_id = ?
                          AND company_id = ?
                          AND result_ref = ?
                        """,
                        Long.class,
                        bankId,
                        companyId,
                        resultRef
                )
        );
    }
    @Test
    void shouldWithdrawLinkWithoutChangingSourceAccount() {

        var sourceBefore = readSourceState(payrollAccountId);

        UUID correlationId = UUID.randomUUID();

        var result = withdrawalService.end(
                endCommand(currentPayrollLinkId, 1L),
                correlationId
        );

        assertEquals(currentPayrollLinkId, result.id());
        assertEquals(CompanyAccountLinkStatus.ENDED, result.status());
        assertEquals(2L, result.version());
        assertNotNull(result.endedAt());

        // Verify committed PostgreSQL state.
        var link = readLinkState(currentPayrollLinkId);

        assertEquals("ENDED", link.get("status"));
        assertEquals(2L, link.get("version"));
        assertNotNull(link.get("ended_at"));

        // Digital withdrawal must not modify source inventory.
        assertEquals(
                sourceBefore,
                readSourceState(payrollAccountId)
        );

        assertEquals(1L, countWithdrawalAudits());

        var audit = jdbcTemplate.queryForMap(
                """
                SELECT a.target_ref,
                       a.correlation_id,
                       a.before_state ->> 'status' AS old_status,
                       a.after_state ->> 'status' AS new_status,
                       a.before_state ->> 'version' AS old_version,
                       a.after_state ->> 'version' AS new_version,
                       (a.after_state ->> 'endedAt')::timestamptz
                           = l.ended_at AS timestamp_matches,
                       a.event_at = l.ended_at AS event_time_matches
                FROM public.audit_log a
                JOIN public.company_account_link l
                  ON a.target_ref = l.id::text
                 AND a.bank_id = l.bank_id
                 AND a.company_id = l.company_id
                WHERE a.bank_id = ?
                  AND a.company_id = ?
                  AND a.action = 'COMPANY_ACCOUNT_LINK.END'
                  AND a.outcome = 'SUCCESS'
                """,
                bankId,
                companyId
        );

        assertEquals(
                currentPayrollLinkId.toString(),
                audit.get("target_ref")
        );

        assertEquals(correlationId, audit.get("correlation_id"));
        assertEquals("LINKED", audit.get("old_status"));
        assertEquals("ENDED", audit.get("new_status"));
        assertEquals("1", audit.get("old_version"));
        assertEquals("2", audit.get("new_version"));

        // Audit timestamps must match the persisted withdrawal.
        assertEquals(true, audit.get("timestamp_matches"));
        assertEquals(true, audit.get("event_time_matches"));
    }
    @Test
    void shouldRejectStaleVersionAndRepeatedWithdrawal() {

        var originalState = readLinkState(currentPayrollLinkId);

        // Incorrect expected version must prevent mutation.
        assertThrows(
                OptimisticLockException.class,
                () -> withdrawalService.end(
                        endCommand(currentPayrollLinkId, 2L),
                        UUID.randomUUID()
                )
        );

        assertEquals(
                originalState,
                readLinkState(currentPayrollLinkId)
        );

        assertEquals(0L, countWithdrawalAudits());

        // Correct version permits the first withdrawal.
        withdrawalService.end(
                endCommand(currentPayrollLinkId, 1L),
                UUID.randomUUID()
        );

        var endedState = readLinkState(currentPayrollLinkId);

        // Old version is now stale.
        assertThrows(
                OptimisticLockException.class,
                () -> withdrawalService.end(
                        endCommand(currentPayrollLinkId, 1L),
                        UUID.randomUUID()
                )
        );

        // Even the correct version cannot reopen or end a terminal link.
        assertThrows(
                CompanyAccountLinkLifecycleConflictException.class,
                () -> withdrawalService.end(
                        endCommand(currentPayrollLinkId, 2L),
                        UUID.randomUUID()
                )
        );

        assertEquals(
                endedState,
                readLinkState(currentPayrollLinkId)
        );

        assertEquals(1L, countWithdrawalAudits());
    }
    @Test
    void shouldAllowWithdrawalForSuspendedSourceAccount() {

        var sourceBefore = readSourceState(reserveAccountId);

        assertEquals("SUSPENDED", sourceBefore.get("status"));

        /*
         * Creation requires an ACTIVE account.
         * Withdrawal must not require restoring the account first.
         */
        var result = withdrawalService.end(
                endCommand(reserveLinkId, 1L),
                UUID.randomUUID()
        );

        assertEquals(CompanyAccountLinkStatus.ENDED, result.status());
        assertEquals(2L, result.version());

        assertEquals(
                sourceBefore,
                readSourceState(reserveAccountId)
        );

        assertEquals(1L, countWithdrawalAudits());
    }
    @Test
    void shouldRejectForeignAndWrongCompanyLinks() {

        // Another bank's company must remain invisible.
        assertThrows(
                CompanyNotFoundException.class,
                () -> withdrawalService.end(
                        new CompanyAccountLinkEndCommand(
                                foreignCompanyId,
                                foreignLinkId,
                                1L,
                                "Verify foreign bank isolation"
                        ),
                        UUID.randomUUID()
                )
        );

        // A link belonging to another company cannot be withdrawn
        // through the currently selected company's endpoint.
        assertThrows(
                CompanyAccountLinkNotFoundException.class,
                () -> withdrawalService.end(
                        endCommand(otherCompanyLinkId, 1L),
                        UUID.randomUUID()
                )
        );

        // Unknown links use the same resource-not-found behavior.
        assertThrows(
                CompanyAccountLinkNotFoundException.class,
                () -> withdrawalService.end(
                        endCommand(UUID.randomUUID(), 1L),
                        UUID.randomUUID()
                )
        );

        assertEquals(0L, countWithdrawalAudits());

        assertEquals(
                "LINKED",
                readLinkState(currentPayrollLinkId).get("status")
        );

        // Confirm both unrelated records remain unchanged.
        for (UUID linkId : List.of(otherCompanyLinkId, foreignLinkId)) {

            assertEquals(
                    "LINKED",
                    ownerJdbc.queryForObject(
                            """
                            SELECT status
                            FROM public.company_account_link
                            WHERE id = ?
                            """,
                            String.class,
                            linkId
                    )
            );
        }
    }
    /**
     * Creates a historical assignment fixture.
     *
     * This tests link identity isolation, not the complete
     * Developer 2 entitlement authorization workflow.
     */
    private UUID createAssignmentFixture(UUID linkId) {

        UUID userId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();

        ownerTransaction.executeWithoutResult(status -> {

            ownerJdbc.update(
                    """
                    INSERT INTO public.company_user (
                        id, company_id,
                        first_name, last_name,
                        username, email,
                        identity_issuer, subject_ref,
                        mfa_status, status, activated_at,
                        created_by, created_at, updated_at,
                        version, epoch
                    )
                    VALUES (
                        ?, ?,
                        'Integration', 'User',
                        ?, ?,
                        'https://identity.example/company', ?,
                        'ENROLLED', 'ACTIVE', CURRENT_TIMESTAMP,
                        'integration-test',
                        CURRENT_TIMESTAMP, CURRENT_TIMESTAMP,
                        1, 1
                    )
                    """,
                    userId,
                    companyId,
                    "it-" + userId,
                    userId + "@example.com",
                    userId.toString()
            );

            ownerJdbc.update(
                    """
                    INSERT INTO public.user_account_access (
                        id, company_id, user_id, link_id,
                        status,
                        review_company_epoch,
                        review_user_epoch,
                        review_account_epoch,
                        reviewed_by, reviewed_at,
                        created_by, created_at, updated_at,
                        version
                    )
                    VALUES (
                        ?, ?, ?, ?,
                        'GRANTED',
                        1, 1, 1,
                        'integration-test', CURRENT_TIMESTAMP,
                        'integration-test',
                        CURRENT_TIMESTAMP, CURRENT_TIMESTAMP,
                        1
                    )
                    """,
                    assignmentId,
                    companyId,
                    userId,
                    linkId
            );
        });

        return assignmentId;
    }
    @Test
    void shouldRelinkWithoutInheritingHistoricalAssignments() {

        UUID oldLinkId = currentPayrollLinkId;

        UUID assignmentId = createAssignmentFixture(oldLinkId);

        var sourceBefore = readSourceState(payrollAccountId);

        // Permanently withdraw the original digital association.
        withdrawalService.end(
                endCommand(oldLinkId, 1L),
                UUID.randomUUID()
        );

        // Relinking uses a new creation command and retry key.
        var result = creationService.create(
                createLinkCommand(payrollAccountId),
                UUID.randomUUID().toString(),
                UUID.randomUUID()
        );

        UUID newLinkId = UUID.fromString(result.resultRef());

        assertEquals(201, result.responseStatus());

        assertNotEquals(oldLinkId, newLinkId);

        assertEquals("ENDED", readLinkState(oldLinkId).get("status"));
        assertEquals("LINKED", readLinkState(newLinkId).get("status"));
        assertEquals(1L, readLinkState(newLinkId).get("version"));

        // Historical assignment must remain tied to the old link.
        assertEquals(
                oldLinkId,
                ownerJdbc.queryForObject(
                        """
                        SELECT link_id
                        FROM public.user_account_access
                        WHERE id = ?
                          AND company_id = ?
                        """,
                        UUID.class,
                        assignmentId,
                        companyId
                )
        );

        // The new link must not inherit the old assignment.
        assertEquals(
                0L,
                ownerJdbc.queryForObject(
                        """
                        SELECT count(*)
                        FROM public.user_account_access
                        WHERE company_id = ?
                          AND link_id = ?
                        """,
                        Long.class,
                        companyId,
                        newLinkId
                ).longValue()
        );

        assertEquals(
                sourceBefore,
                readSourceState(payrollAccountId)
        );

        assertEquals(1L, countWithdrawalAudits());
        assertEquals(1L, countCreationAudits());
        assertEquals(1L, countCreationReceipts());
    }
    @Test
    void shouldRollbackWithdrawalWhenAuditInsertionFails() {

        var linkBefore = readLinkState(currentPayrollLinkId);

        var sourceBefore = readSourceState(payrollAccountId);

        /*
         * Execute the actual audit INSERT twice with the same UUID.
         * PostgreSQL rejects the duplicate primary key.
         *
         * The next invocation executes normally.
         */
        doAnswer(invocation -> {

            invocation.callRealMethod();

            invocation.callRealMethod();

            return null;

        }).doCallRealMethod()
                .when(auditLogRepository)
                .insertCompanyAccountLinkEnded(
                        any(UUID.class),
                        any(CompanyAccountLinkEndedAudit.class)
                );

        assertThrows(
                DataIntegrityViolationException.class,
                () -> withdrawalService.end(
                        endCommand(currentPayrollLinkId, 1L),
                        UUID.randomUUID()
                )
        );

        // The flushed lifecycle change and audit must both roll back.
        assertEquals(
                linkBefore,
                readLinkState(currentPayrollLinkId)
        );

        assertEquals(
                sourceBefore,
                readSourceState(payrollAccountId)
        );

        assertEquals(0L, countWithdrawalAudits());

        /*
         * After audit recovery, retry with the original version.
         * The failed transaction must not have advanced it.
         */
        var retry = withdrawalService.end(
                endCommand(currentPayrollLinkId, 1L),
                UUID.randomUUID()
        );

        assertEquals(CompanyAccountLinkStatus.ENDED, retry.status());

        assertEquals(2L, retry.version());

        assertEquals(1L, countWithdrawalAudits());

        assertEquals(
                sourceBefore,
                readSourceState(payrollAccountId)
        );
    }
    /**
     * Counts all audit records associated with one request.
     * Correlation IDs isolate evidence for individual test commands.
     */
    private long countLinkDenialAuditRows(UUID correlationId) {

        return ownerJdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.audit_log
                WHERE bank_id = ?
                AND correlation_id = ?
                """,
                Long.class,
                bankId,
                correlationId
        );
    }

    /**
     * Verifies independently committed, tenant-safe denial evidence.
     */
    private void assertLinkDenialAudit(
            UUID correlationId,
            String expectedAction,
            String expectedReason
    ) {

        assertEquals(
                1L,
                countLinkDenialAuditRows(correlationId)
        );

        var audit = ownerJdbc.queryForMap(
                """
                SELECT bank_id,
                       company_id,
                       actor_ref,
                       action,
                       target_type,
                       target_ref,
                       outcome,
                       reason,
                       correlation_id,
                       hold_ref,
                       before_state,
                       after_state,
                       event_at
                FROM public.audit_log
                WHERE bank_id = ?
                AND correlation_id = ?
                """,
                bankId,
                correlationId
        );

        assertEquals(bankId, audit.get("bank_id"));

        assertEquals(expectedAction, audit.get("action"));

        assertEquals(
                "COMPANY_ACCOUNT_LINK",
                audit.get("target_type")
        );

        assertEquals("DENIED", audit.get("outcome"));

        assertEquals(expectedReason, audit.get("reason"));

        assertEquals(
                correlationId,
                audit.get("correlation_id")
        );

        assertNotNull(audit.get("actor_ref"));
        assertNotNull(audit.get("event_at"));

        // The actor reference must belong to the trusted bank.
        assertEquals(
                1L,
                ownerJdbc.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM public.bank_admin
                        WHERE bank_id = ?
                        AND 'bank-admin:' || CAST(id AS text) = ?
                        """,
                        Long.class,
                        bankId,
                        audit.get("actor_ref")
                )
        );

        /*
         * Denials must not disclose unverified company IDs,
         * foreign account references or resource snapshots.
         */
        assertNull(audit.get("company_id"));
        assertNull(audit.get("target_ref"));
        assertNull(audit.get("hold_ref"));
        assertNull(audit.get("before_state"));
        assertNull(audit.get("after_state"));
    }
    /**
     * A missing or invisible account must not produce
     * a link or command receipt, but must retain safe
     * denial evidence.
     */
    @Test
    void shouldPersistCreationDenialAfterRollback() {

        UUID correlationId = UUID.randomUUID();

        UUID missingAccountId = UUID.randomUUID();

        var command = new CompanyAccountLinkCreateCommand(
                companyId,
                missingAccountId,
                "Verified company account ownership"
        );

        long linksBefore = ownerJdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.company_account_link
                WHERE bank_id = ?
                """,
                Long.class,
                bankId
        );

        long receiptsBefore = ownerJdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.command_receipt
                WHERE bank_id = ?
                """,
                Long.class,
                bankId
        );

        assertThrows(
                BankAccountNotFoundException.class,
                () -> creationService.create(
                        command,
                        "DENIAL-" + UUID.randomUUID(),
                        correlationId
                )
        );

        // No business mutation may survive the rejection.
        assertEquals(
                linksBefore,
                ownerJdbc.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM public.company_account_link
                        WHERE bank_id = ?
                        """,
                        Long.class,
                        bankId
                )
        );

        // Denied commands must not produce successful receipts.
        assertEquals(
                receiptsBefore,
                ownerJdbc.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM public.command_receipt
                        WHERE bank_id = ?
                        """,
                        Long.class,
                        bankId
                )
        );

        assertLinkDenialAudit(
                correlationId,
                "COMPANY_ACCOUNT_LINK.CREATE",
                "RESOURCE_NOT_FOUND"
        );
    }
    /**
     * Attempting to withdraw an unknown link must retain
     * denial evidence without modifying existing links.
     */
    @Test
    void shouldPersistWithdrawalDenialAfterRollback() {

        UUID correlationId = UUID.randomUUID();

        var command = new CompanyAccountLinkEndCommand(
                companyId,
                UUID.randomUUID(),
                1L,
                "Verified digital account withdrawal"
        );

        var linksBefore = ownerJdbc.queryForList(
                """
                SELECT id,
                       status,
                       version,
                       ended_at,
                       updated_at
                FROM public.company_account_link
                WHERE bank_id = ?
                ORDER BY id
                """,
                bankId
        );

        assertThrows(
                CompanyAccountLinkNotFoundException.class,
                () -> withdrawalService.end(
                        command,
                        correlationId
                )
        );

        var linksAfter = ownerJdbc.queryForList(
                """
                SELECT id,
                       status,
                       version,
                       ended_at,
                       updated_at
                FROM public.company_account_link
                WHERE bank_id = ?
                ORDER BY id
                """,
                bankId
        );

        // All existing link states and versions must be preserved.
        assertEquals(linksBefore, linksAfter);

        assertLinkDenialAudit(
                correlationId,
                "COMPANY_ACCOUNT_LINK.END",
                "RESOURCE_NOT_FOUND"
        );
    }
    /**
     * Proves that denial evidence is not written before
     * business rollback and survives after rollback completes.
     */
    @Test
    void shouldCommitDenialAuditOnlyAfterBusinessRollback() {

        UUID correlationId = UUID.randomUUID();

        var command = new CompanyAccountLinkEndCommand(
                companyId,
                UUID.randomUUID(),
                1L,
                "Verified digital account withdrawal"
        );

        var transaction = new TransactionTemplate(
                denialTestTransactionManager
        );

        transaction.setIsolationLevel(
                TransactionDefinition.ISOLATION_READ_COMMITTED
        );

        transaction.executeWithoutResult(status -> {

            assertThrows(
                    CompanyAccountLinkNotFoundException.class,
                    () -> withdrawalService.end(
                            command,
                            correlationId
                    )
            );

            /*
             * The outer business transaction is still active.
             * The independent denial audit must not have
             * been committed yet.
             */
            assertEquals(
                    0L,
                    countLinkDenialAuditRows(correlationId)
            );

            status.setRollbackOnly();
        });

        /*
         * Business rollback has completed.
         *
         * The afterCompletion callback must have invoked
         * the REQUIRES_NEW denial audit writer.
         */
        assertLinkDenialAudit(
                correlationId,
                "COMPANY_ACCOUNT_LINK.END",
                "RESOURCE_NOT_FOUND"
        );
    }
    /**
     * Executes two commands in separate authenticated threads.
     *
     * Spring transactions and SecurityContext are thread-bound.
     * Each worker therefore needs its own security context.
     */
    private <T> List<T> executeConcurrently(
            Callable<T> first,
            Callable<T> second
    ) throws Exception {

        var authentication = SecurityContextHolder
                .getContext()
                .getAuthentication();

        assertNotNull(authentication);

        var barrier = new CyclicBarrier(2);

        var executor = Executors.newFixedThreadPool(2);

        try {

            Callable<T> firstWorker = () -> {

                var context = SecurityContextHolder
                        .createEmptyContext();

                context.setAuthentication(authentication);

                SecurityContextHolder.setContext(context);

                try {

                    barrier.await(10, TimeUnit.SECONDS);

                    return first.call();

                } finally {

                    SecurityContextHolder.clearContext();
                }
            };

            Callable<T> secondWorker = () -> {

                var context = SecurityContextHolder
                        .createEmptyContext();

                context.setAuthentication(authentication);

                SecurityContextHolder.setContext(context);

                try {

                    barrier.await(10, TimeUnit.SECONDS);

                    return second.call();

                } finally {

                    SecurityContextHolder.clearContext();
                }
            };

            var firstResult = executor.submit(firstWorker);

            var secondResult = executor.submit(secondWorker);

            // Bounded execution detects unexpected blocking.
            return List.of(
                    firstResult.get(30, TimeUnit.SECONDS),
                    secondResult.get(30, TimeUnit.SECONDS)
            );

        } finally {

            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(
                            30,
                            TimeUnit.SECONDS
                    ),
                    "Concurrent test workers did not terminate"
            );
        }
    }
    private record ConcurrentLinkFixture(
            UUID linkId,
            UUID accountId,
            long version
    ) {
    }

    /**
     * Select an existing active digital link belonging
     * to the current synthetic company and bank.
     */
    private ConcurrentLinkFixture findConcurrentLinkFixture() {

        return ownerJdbc.queryForObject(
                """
                SELECT l.id,
                       l.account_id,
                       l.version
                FROM public.company_account_link l
                JOIN public.bank_account a
                  ON a.id = l.account_id
                 AND a.bank_id = l.bank_id
                JOIN public.account_type p
                  ON p.id = a.account_type_id
                 AND p.bank_id = a.bank_id
                JOIN public.company c
                  ON c.id = l.company_id
                 AND c.bank_id = l.bank_id
                WHERE l.bank_id = ?
                  AND l.company_id = ?
                  AND l.status = 'LINKED'
                  AND a.status = 'ACTIVE'
                  AND p.status = 'ACTIVE'
                  AND c.relationship_status = 'APPROVED'
                  AND c.digital_status IN ('PENDING', 'ACTIVE')
                  AND a.owner_customer_ref = c.customer_ref
                ORDER BY l.id
                LIMIT 1
                """,
                (rs, rowNum) -> new ConcurrentLinkFixture(
                        rs.getObject("id", UUID.class),
                        rs.getObject("account_id", UUID.class),
                        rs.getLong("version")
                ),
                bankId,
                companyId
        );
    }

    /**
     * Prepare an eligible source account without a live link.
     *
     * Withdraw through the actual business service so that
     * existing lifecycle rules and audit requirements apply.
     */
    private UUID prepareConcurrentCreationAccount() {

        var fixture = findConcurrentLinkFixture();

        withdrawalService.end(
                new CompanyAccountLinkEndCommand(
                        companyId,
                        fixture.linkId(),
                        fixture.version(),
                        "Prepare concurrent integration test"
                ),
                UUID.randomUUID()
        );

        return fixture.accountId();
    }
    private record ConcurrentCreationCounts(
            long links,
            long receipts,
            long successAudits,
            long inventory
    ) {
    }

    /**
     * Capture committed business and audit record counts.
     * All queries are restricted to the synthetic bank.
     */
    private ConcurrentCreationCounts readConcurrentCreationCounts() {

        return ownerJdbc.queryForObject(
                """
                SELECT
                    (
                        SELECT COUNT(*)
                        FROM public.company_account_link
                        WHERE bank_id = ?
                    ) AS links,
                    (
                        SELECT COUNT(*)
                        FROM public.command_receipt
                        WHERE bank_id = ?
                    ) AS receipts,
                    (
                        SELECT COUNT(*)
                        FROM public.audit_log
                        WHERE bank_id = ?
                          AND action = 'COMPANY_ACCOUNT_LINK.CREATE'
                          AND outcome = 'SUCCESS'
                    ) AS success_audits,
                    (
                        SELECT COUNT(*)
                        FROM public.bank_account
                        WHERE bank_id = ?
                    ) AS inventory
                """,
                (rs, rowNum) -> new ConcurrentCreationCounts(
                        rs.getLong("links"),
                        rs.getLong("receipts"),
                        rs.getLong("success_audits"),
                        rs.getLong("inventory")
                ),
                bankId,
                bankId,
                bankId,
                bankId
        );
    }

    /**
     * Regardless of concurrent requests, only one new link,
     * receipt and success audit may commit.
     */
    private void assertSingleConcurrentCreation(
            UUID accountId,
            ConcurrentCreationCounts before
    ) {

        var after = readConcurrentCreationCounts();

        assertEquals(before.links() + 1, after.links());

        assertEquals(before.receipts() + 1, after.receipts());

        assertEquals(
                before.successAudits() + 1,
                after.successAudits()
        );

        assertEquals(before.inventory(), after.inventory());

        assertEquals(
                1L,
                ownerJdbc.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM public.company_account_link
                        WHERE bank_id = ?
                          AND company_id = ?
                          AND account_id = ?
                          AND status = 'LINKED'
                        """,
                        Long.class,
                        bankId,
                        companyId,
                        accountId
                )
        );
    }
    /**
     * AT-005: Concurrent identical retries must return
     * the same result and commit only one creation.
     */
    @Test
    void shouldCreateOnlyOneLinkForConcurrentIdenticalRequests()
            throws Exception {

        UUID accountId = prepareConcurrentCreationAccount();

        var before = readConcurrentCreationCounts();

        var command = new CompanyAccountLinkCreateCommand(
                companyId,
                accountId,
                "Verified concurrent account linking"
        );

        String key = "CONCURRENT-SAME-" + UUID.randomUUID();

        var results = executeConcurrently(
                () -> creationService.create(
                        command,
                        key,
                        UUID.randomUUID()
                ),
                () -> creationService.create(
                        command,
                        key,
                        UUID.randomUUID()
                )
        );

        CommandResult first = results.get(0);

        CommandResult second = results.get(1);

        assertEquals(201, first.responseStatus());

        assertEquals(201, second.responseStatus());

        // Both callers receive the original successful identity.
        assertEquals(first.resultRef(), second.resultRef());

        assertEquals(
                UUID.fromString(first.resultRef()),
                ownerJdbc.queryForObject(
                        """
                        SELECT id
                        FROM public.company_account_link
                        WHERE bank_id = ?
                          AND company_id = ?
                          AND account_id = ?
                          AND status = 'LINKED'
                        """,
                        UUID.class,
                        bankId,
                        companyId,
                        accountId
                )
        );

        assertSingleConcurrentCreation(accountId, before);
    }
    /**
     * Different idempotency keys must not bypass
     * the one-live-link-per-source-account rule.
     */
    @Test
    void shouldRejectConcurrentDuplicateLinkWithDifferentKeys()
            throws Exception {

        UUID accountId = prepareConcurrentCreationAccount();

        var before = readConcurrentCreationCounts();

        var command = new CompanyAccountLinkCreateCommand(
                companyId,
                accountId,
                "Verified concurrent account linking"
        );

        Callable<Object> first = () -> {

            try {

                return creationService.create(
                        command,
                        "CONCURRENT-A-" + UUID.randomUUID(),
                        UUID.randomUUID()
                );

            } catch (AccountLinkPolicyException failure) {

                return failure;
            }
        };

        Callable<Object> second = () -> {

            try {

                return creationService.create(
                        command,
                        "CONCURRENT-B-" + UUID.randomUUID(),
                        UUID.randomUUID()
                );

            } catch (AccountLinkPolicyException failure) {

                return failure;
            }
        };

        var results = executeConcurrently(first, second);

        var successes = results.stream()
                .filter(CommandResult.class::isInstance)
                .map(CommandResult.class::cast)
                .toList();

        var failures = results.stream()
                .filter(AccountLinkPolicyException.class::isInstance)
                .map(AccountLinkPolicyException.class::cast)
                .toList();

        assertEquals(1, successes.size());

        assertEquals(1, failures.size());

        assertEquals(
                201,
                successes.getFirst().responseStatus()
        );

        assertEquals(
                AccountLinkPolicyException.Failure.LIVE_LINK_EXISTS,
                failures.getFirst().getFailure()
        );

        assertSingleConcurrentCreation(accountId, before);
    }
    /**
     * FR-037: Two concurrent withdrawals using the same
     * expected version must not both succeed.
     */
    @Test
    void shouldRejectConcurrentWithdrawalWithStaleVersion()
            throws Exception {

        var fixture = findConcurrentLinkFixture();

        var sourceBefore = ownerJdbc.queryForMap(
                """
                SELECT status, version, epoch, updated_at
                FROM public.bank_account
                WHERE id = ?
                  AND bank_id = ?
                """,
                fixture.accountId(),
                bankId
        );

        long auditsBefore = ownerJdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.audit_log
                WHERE bank_id = ?
                  AND action = 'COMPANY_ACCOUNT_LINK.END'
                  AND outcome = 'SUCCESS'
                """,
                Long.class,
                bankId
        );

        var command = new CompanyAccountLinkEndCommand(
                companyId,
                fixture.linkId(),
                fixture.version(),
                "Verified concurrent link withdrawal"
        );

        Callable<Object> withdraw = () -> {

            try {

                return withdrawalService.end(
                        command,
                        UUID.randomUUID()
                );

            } catch (OptimisticLockException failure) {

                return failure;
            }
        };

        var results = executeConcurrently(
                withdraw,
                withdraw
        );

        var successes = results.stream()
                .filter(
                        CompanyAccountLinkWithdrawalResult.class::isInstance
                )
                .map(
                        CompanyAccountLinkWithdrawalResult.class::cast
                )
                .toList();

        long staleFailures = results.stream()
                .filter(OptimisticLockException.class::isInstance)
                .count();

        assertEquals(1, successes.size());

        assertEquals(1L, staleFailures);

        // Version increases exactly once.
        assertEquals(
                fixture.version() + 1,
                successes.getFirst().version()
        );

        var persistedLink = ownerJdbc.queryForMap(
                """
                SELECT status, version, ended_at
                FROM public.company_account_link
                WHERE id = ?
                  AND company_id = ?
                  AND bank_id = ?
                """,
                fixture.linkId(),
                companyId,
                bankId
        );

        assertEquals("ENDED", persistedLink.get("status"));

        assertEquals(
                fixture.version() + 1,
                ((Number) persistedLink.get("version")).longValue()
        );

        assertNotNull(persistedLink.get("ended_at"));

        // Withdrawal must not modify the source bank account.
        var sourceAfter = ownerJdbc.queryForMap(
                """
                SELECT status, version, epoch, updated_at
                FROM public.bank_account
                WHERE id = ?
                  AND bank_id = ?
                """,
                fixture.accountId(),
                bankId
        );

        assertEquals(sourceBefore, sourceAfter);

        long auditsAfter = ownerJdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM public.audit_log
                WHERE bank_id = ?
                  AND action = 'COMPANY_ACCOUNT_LINK.END'
                  AND outcome = 'SUCCESS'
                """,
                Long.class,
                bankId
        );

        assertEquals(auditsBefore + 1, auditsAfter);
    }

}