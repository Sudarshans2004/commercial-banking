package com.commercialbanking.bank.infrastructure.persistence;

import com.commercialbanking.bank.domain.Company;
import com.commercialbanking.bank.domain.CompanyAddress;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.ActiveProfiles;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"
})
class CompanyRepositoryTest {

    @Autowired
    private CompanyRepository companyRepository;

    @Autowired
    private EntityManager entityManager;

    private UUID bankId;
    private UUID companyId;

    @BeforeEach
    void setUp() {
        bankId = UUID.randomUUID();
        companyId = UUID.randomUUID();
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