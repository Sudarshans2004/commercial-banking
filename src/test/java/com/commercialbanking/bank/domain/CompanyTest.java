package com.commercialbanking.bank.domain;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CompanyTest {

    private UUID bankId;
    private UUID companyId;
    private CompanyAddress businessAddress;
    private Instant now;

    @BeforeEach
    void setUp() {
        bankId = UUID.randomUUID();
        companyId = UUID.randomUUID();
        now = Instant.now();
        businessAddress = CompanyAddress.createBusiness(
                UUID.randomUUID(), null,
                "123 Industrial Blvd", "Suite 400", "New York", "NY", "10001", now);
    }

    @Test
    void register_success_createsPendingApprovedCompany() {
        Company company = registerCompany();

        assertNotNull(company);
        assertEquals(companyId, company.getId());
        assertEquals(bankId, company.getBankId());
        assertEquals("CUST-12345", company.getCustomerRef());
        assertEquals("ABC Manufacturing LLC", company.getLegalName());
        assertEquals(Company.EntityType.LLC, company.getEntityType());
        assertEquals(Company.RelationshipStatus.APPROVED, company.getRelationshipStatus());
        assertEquals(Company.DigitalStatus.PENDING, company.getDigitalStatus());
        assertNull(company.getVersion());
        assertEquals(1L, company.getEpoch());
        assertEquals(now, company.getCreatedAt());
        assertEquals(now, company.getUpdatedAt());
    }

    @Test
    void register_validCompany_storesAllFields() {
        Company company = registerCompany();

        assertEquals("CUST-12345", company.getCustomerRef());
        assertEquals("ABC Manufacturing LLC", company.getLegalName());
        assertEquals("ABC Mfg", company.getDbaName());
        assertEquals("12-3456789", company.getTaxIdRef());
        assertEquals(Company.EntityType.LLC, company.getEntityType());
        assertEquals("REP-001", company.getRepresentativeRef());
        assertEquals("John Smith", company.getContactName());
        assertEquals("john@abc.com", company.getContactEmail());
        assertEquals("+12125550123", company.getContactPhone());
        assertEquals(businessAddress, company.getBusinessAddress());
        assertNull(company.getMailingAddress());
        assertEquals("admin", company.getCreatedBy());
    }

    @Test
    void activate_pendingCompany_transitionsToActive() {
        Company company = registerCompany();

        company.activate(now.plusSeconds(60));

        assertEquals(Company.DigitalStatus.ACTIVE, company.getDigitalStatus());
        assertEquals(now.plusSeconds(60), company.getActivatedAt());
        assertEquals(now.plusSeconds(60), company.getUpdatedAt());
        assertNull(company.getVersion());
        assertEquals(2L, company.getEpoch());
    }

    @Test
    void suspend_activeCompany_transitionsToSuspended() {
        Company company = registerCompany();
        company.activate(now.plusSeconds(60));

        company.suspend("admin", now.plusSeconds(120));

        assertEquals(Company.DigitalStatus.SUSPENDED, company.getDigitalStatus());
        assertNull(company.getVersion());
        assertEquals(3L, company.getEpoch());
        assertEquals(now.plusSeconds(120), company.getUpdatedAt());
    }

    @Test
    void suspend_alreadySuspended_throwsException() {
        Company company = registerCompany();
        company.activate(now.plusSeconds(60));
        company.suspend("admin", now.plusSeconds(120));

        assertThrows(IllegalStateException.class, () ->
                company.suspend("admin", now.plusSeconds(180)));
    }

    @Test
    void restore_suspendedCompany_transitionsToActive() {
        Company company = registerCompany();
        company.activate(now.plusSeconds(60));
        company.suspend("admin", now.plusSeconds(120));

        company.restore("admin", now.plusSeconds(180));

        assertEquals(Company.DigitalStatus.ACTIVE, company.getDigitalStatus());
        assertNull(company.getVersion());
    }

    @Test
    void restore_nonSuspendedCompany_throwsException() {
        Company company = registerCompany();
        company.activate(now.plusSeconds(60));

        assertThrows(IllegalStateException.class, () ->
                company.restore("admin", now.plusSeconds(120)));
    }

    @Test
    void close_suspendedCompany_transitionsToClosed() {
        Company company = registerCompany();
        company.activate(now.plusSeconds(60));
        company.suspend("admin", now.plusSeconds(120));

        company.close("admin", now.plusSeconds(180));

        assertEquals(Company.DigitalStatus.CLOSED, company.getDigitalStatus());
    }

    @Test
    void updateProfile_updatesContactFields() {
        Company company = registerCompany();

        company.updateProfile("New DBA", "Jane Doe", "jane@abc.com",
                "+12125550999",
                company.getBusinessAddress(),
                company.getMailingAddress(),
                "admin", now.plusSeconds(60),
                company.getVersion());

        assertEquals("New DBA", company.getDbaName());
        assertEquals("Jane Doe", company.getContactName());
        assertEquals("jane@abc.com", company.getContactEmail());
        assertEquals("+12125550999", company.getContactPhone());
        assertNull(company.getVersion());
        assertEquals(1L, company.getEpoch());
    }

    @Test
    void updateProfile_wrongVersion_throwsOptimisticLockException() {
        Company company = registerCompany();

        assertThrows(RuntimeException.class, () ->
                company.updateProfile("New DBA", "Jane Doe", "jane@abc.com",
                        "+12125550999",
                        company.getBusinessAddress(),
                        company.getMailingAddress(),
                        "admin", now.plusSeconds(60),
                        99L));
    }

    private Company registerCompany() {
        return Company.register(
                companyId, bankId, "CUST-12345", "ABC Manufacturing LLC",
                "ABC Mfg", "12-3456789", Company.EntityType.LLC,
                "REP-001", "John Smith", "john@abc.com", "+12125550123",
                businessAddress, null, "admin", now);
    }
}