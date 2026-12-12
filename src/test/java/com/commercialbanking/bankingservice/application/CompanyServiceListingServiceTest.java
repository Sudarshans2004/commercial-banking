package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.CompanyProvisioningFacade;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;
import com.commercialbanking.bankingservice.domain.CompanyService;
import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;

import com.commercialbanking.bankingservice.domain.policy.CompanyServicePolicyException;

import com.commercialbanking.bankingservice.infrastructure.persistence.BankServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.CompanyServiceRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CompanyServiceListingServiceTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID PROVISIONING_ID =
            UUID.fromString(
                    "10000000-0000-0000-0000-000000000001"
            );

    private static final UUID NEXT_ID =
            UUID.fromString(
                    "10000000-0000-0000-0000-000000000002"
            );

    private static final Instant CREATED =
            Instant.parse("2026-12-11T07:00:00Z");

    private BankScopePolicy bankScopePolicy;

    private CompanyProvisioningFacade companyFacade;

    private CompanyServiceRepository repository;

    private BankServiceRepository bankServiceRepository;

    private CompanyServiceListingService listingService;

    private BankService bankService;

    @BeforeEach
    void setUp() {

        bankScopePolicy = mock(BankScopePolicy.class);

        companyFacade =
                mock(CompanyProvisioningFacade.class);

        repository =
                mock(CompanyServiceRepository.class);

        bankServiceRepository =
                mock(BankServiceRepository.class);

        bankService = mock(BankService.class);

        listingService = new CompanyServiceListingService(
                bankScopePolicy,
                companyFacade,
                repository,
                bankServiceRepository
        );

        when(bankScopePolicy.resolveBankId())
                .thenReturn(BANK_ID);

        when(companyFacade.existsCompany(
                BANK_ID,
                COMPANY_ID
        )).thenReturn(true);

        when(bankService.getId())
                .thenReturn(SERVICE_ID);

        when(bankService.getBankId())
                .thenReturn(BANK_ID);

        when(bankService.getServiceCode())
                .thenReturn(BankServiceCode.STATEMENTS);

        when(bankService.getDisplayName())
                .thenReturn("Account Statements");

        when(bankService.getScope())
                .thenReturn(BankServiceScope.ACCOUNT);

        when(bankService.getStatus())
                .thenReturn(BankServiceStatus.ACTIVE);

        when(bankServiceRepository.findByIdAndBankId(
                SERVICE_ID,
                BANK_ID
        )).thenReturn(Optional.of(bankService));
    }

    /**
     * Build a real domain entity outside Mockito stubbing.
     *
     * Hibernate normally initializes the persisted version.
     */
    private CompanyService provisioning(
            UUID id,
            UUID bankId,
            UUID companyId,
            UUID serviceId
    ) {

        CompanyService record = CompanyService.create(
                id,
                bankId,
                companyId,
                serviceId,
                "bank-admin:test",
                "Approved test provisioning",
                CREATED
        );

        ReflectionTestUtils.setField(
                record,
                "version",
                1L
        );

        return record;
    }

    private CompanyService provisioning(UUID id) {

        return provisioning(
                id,
                BANK_ID,
                COMPANY_ID,
                SERVICE_ID
        );
    }

    /**
     * Verify scoped retrieval and safe response mapping.
     */
    @Test
    void shouldListCompanyServices() {

        CompanyService record =
                provisioning(PROVISIONING_ID);

        when(repository
                .findAllByBankIdAndCompanyIdOrderByIdAsc(
                        BANK_ID,
                        COMPANY_ID,
                        PageRequest.of(0, 26)
                )).thenReturn(List.of(record));

        CompanyServicePage page =
                listingService.listServices(
                        COMPANY_ID,
                        null,
                        null,
                        null
                );

        assertEquals(25, page.pageSize());

        assertEquals(1, page.data().size());

        assertNull(page.nextCursor());

        var response = page.data().getFirst();

        assertEquals(
                PROVISIONING_ID,
                response.id()
        );

        assertEquals(COMPANY_ID, response.companyId());

        assertEquals(SERVICE_ID, response.serviceId());

        assertEquals(
                BankServiceCode.STATEMENTS,
                response.serviceCode()
        );

        assertEquals(
                CompanyServiceStatus.ENABLED,
                response.status()
        );

        assertEquals(
                BankServiceStatus.ACTIVE,
                response.bankServiceStatus()
        );

        assertEquals(1L, response.version());

        assertEquals(1L, response.epoch());

        verify(companyFacade)
                .existsCompany(BANK_ID, COMPANY_ID);

        verifyNoInteractionsWithWrites();
    }

    /**
     * An existing company without provisioned services
     * should receive an empty successful page.
     */
    @Test
    void shouldReturnEmptyPage() {

        when(repository
                .findAllByBankIdAndCompanyIdOrderByIdAsc(
                        BANK_ID,
                        COMPANY_ID,
                        PageRequest.of(0, 26)
                )).thenReturn(List.of());

        CompanyServicePage page =
                listingService.listServices(
                        COMPANY_ID,
                        null,
                        null,
                        null
                );

        assertTrue(page.data().isEmpty());

        assertNull(page.nextCursor());

        verifyNoInteractions(bankServiceRepository);
    }

    @Test
    void shouldApplyStatusFilter() {

        CompanyService record =
                provisioning(PROVISIONING_ID);

        record.suspend(
                "Approved test suspension",
                CREATED.plusSeconds(60)
        );

        when(repository
                .findAllByBankIdAndCompanyIdAndStatusOrderByIdAsc(
                        BANK_ID,
                        COMPANY_ID,
                        CompanyServiceStatus.SUSPENDED,
                        PageRequest.of(0, 11)
                )).thenReturn(List.of(record));

        var page = listingService.listServices(
                COMPANY_ID,
                CompanyServiceStatus.SUSPENDED,
                10,
                null
        );

        assertEquals(1, page.data().size());

        assertEquals(
                CompanyServiceStatus.SUSPENDED,
                page.data().getFirst().status()
        );

        assertEquals(
                2L,
                page.data().getFirst().epoch()
        );
    }

    /**
     * Administrative history remains visible even
     * when the parent bank service is retired.
     */
    @Test
    void shouldIncludeRetiredBankServiceHistory() {

        CompanyService record =
                provisioning(PROVISIONING_ID);

        when(bankService.getStatus())
                .thenReturn(BankServiceStatus.RETIRED);

        when(repository
                .findAllByBankIdAndCompanyIdOrderByIdAsc(
                        BANK_ID,
                        COMPANY_ID,
                        PageRequest.of(0, 26)
                )).thenReturn(List.of(record));

        var response = listingService.listServices(
                COMPANY_ID,
                null,
                null,
                null
        ).data().getFirst();

        assertEquals(
                CompanyServiceStatus.ENABLED,
                response.status()
        );

        assertEquals(
                BankServiceStatus.RETIRED,
                response.bankServiceStatus()
        );
    }

    /**
     * Fetch pageSize + 1 but return only pageSize.
     *
     * The cursor must reference the last visible record,
     * not the extra look-ahead record.
     */
    @Test
    void shouldGenerateNextCursor() {

        CompanyService first =
                provisioning(PROVISIONING_ID);

        CompanyService next = provisioning(
                NEXT_ID,
                BANK_ID,
                COMPANY_ID,
                UUID.randomUUID()
        );

        when(repository
                .findAllByBankIdAndCompanyIdOrderByIdAsc(
                        BANK_ID,
                        COMPANY_ID,
                        PageRequest.of(0, 2)
                )).thenReturn(List.of(first, next));

        var page = listingService.listServices(
                COMPANY_ID,
                null,
                1,
                null
        );

        assertEquals(1, page.data().size());

        assertNotNull(page.nextCursor());

        assertEquals(
                PROVISIONING_ID,
                CompanyServiceCursor.decode(
                        page.nextCursor(),
                        BANK_ID,
                        COMPANY_ID,
                        null
                )
        );

        // The look-ahead record must not be mapped.
        verify(bankServiceRepository, times(1))
                .findByIdAndBankId(
                        any(UUID.class),
                        eq(BANK_ID)
                );
    }

    @Test
    void shouldRetrieveNextUnfilteredPage() {

        String cursor = CompanyServiceCursor.encode(
                BANK_ID,
                COMPANY_ID,
                null,
                PROVISIONING_ID
        );

        CompanyService record = provisioning(NEXT_ID);

        when(repository
                .findAllByBankIdAndCompanyIdAndIdGreaterThanOrderByIdAsc(
                        BANK_ID,
                        COMPANY_ID,
                        PROVISIONING_ID,
                        PageRequest.of(0, 2)
                )).thenReturn(List.of(record));

        var page = listingService.listServices(
                COMPANY_ID,
                null,
                1,
                cursor
        );

        assertEquals(
                NEXT_ID,
                page.data().getFirst().id()
        );

        assertNull(page.nextCursor());
    }

    @Test
    void shouldRetrieveNextStatusFilteredPage() {

        String cursor = CompanyServiceCursor.encode(
                BANK_ID,
                COMPANY_ID,
                CompanyServiceStatus.ENABLED,
                PROVISIONING_ID
        );

        CompanyService record = provisioning(NEXT_ID);

        when(repository
                .findAllByBankIdAndCompanyIdAndStatusAndIdGreaterThanOrderByIdAsc(
                        BANK_ID,
                        COMPANY_ID,
                        CompanyServiceStatus.ENABLED,
                        PROVISIONING_ID,
                        PageRequest.of(0, 2)
                )).thenReturn(List.of(record));

        var page = listingService.listServices(
                COMPANY_ID,
                CompanyServiceStatus.ENABLED,
                1,
                cursor
        );

        assertEquals(
                NEXT_ID,
                page.data().getFirst().id()
        );

        assertNull(page.nextCursor());
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 101})
    void shouldRejectInvalidPageSize(int pageSize) {

        assertThrowsExactly(
                CompanyServiceQueryException.class,
                () -> listingService.listServices(
                        COMPANY_ID,
                        null,
                        pageSize,
                        null
                )
        );

        verifyNoInteractions(
                repository,
                bankServiceRepository
        );
    }

    @Test
    void shouldRejectForeignCompanyCursor() {

        String cursor = CompanyServiceCursor.encode(
                BANK_ID,
                UUID.randomUUID(),
                null,
                PROVISIONING_ID
        );

        assertThrowsExactly(
                CompanyServiceQueryException.class,
                () -> listingService.listServices(
                        COMPANY_ID,
                        null,
                        10,
                        cursor
                )
        );

        verifyNoInteractions(
                repository,
                bankServiceRepository
        );
    }

    /**
     * Missing or foreign-bank company: no listing
     * data may be accessed.
     */
    @Test
    void shouldRejectUnavailableCompany() {

        when(companyFacade.existsCompany(
                BANK_ID,
                COMPANY_ID
        )).thenReturn(false);

        var failure = assertThrowsExactly(
                CompanyServicePolicyException.class,
                () -> listingService.listServices(
                        COMPANY_ID,
                        null,
                        null,
                        null
                )
        );

        assertEquals(
                CompanyServicePolicyException
                        .Reason.RESOURCE_NOT_FOUND,
                failure.getReason()
        );

        verifyNoInteractions(
                repository,
                bankServiceRepository
        );
    }

    @Test
    void shouldRejectUnauthorizedAdministratorFirst() {

        when(bankScopePolicy.resolveBankId())
                .thenThrow(
                        new UnauthorizedBankAdminException(
                                "Bank Admin access required"
                        )
                );

        assertThrowsExactly(
                UnauthorizedBankAdminException.class,
                () -> listingService.listServices(
                        COMPANY_ID,
                        null,
                        null,
                        null
                )
        );

        verifyNoInteractions(
                companyFacade,
                repository,
                bankServiceRepository
        );
    }

    /**
     * A missing referenced catalog definition is
     * an internal configuration failure.
     */
    @Test
    void shouldRejectMissingBankServiceConfiguration() {

        CompanyService record =
                provisioning(PROVISIONING_ID);

        when(repository
                .findAllByBankIdAndCompanyIdOrderByIdAsc(
                        BANK_ID,
                        COMPANY_ID,
                        PageRequest.of(0, 26)
                )).thenReturn(List.of(record));

        when(bankServiceRepository.findByIdAndBankId(
                SERVICE_ID,
                BANK_ID
        )).thenReturn(Optional.empty());

        assertThrowsExactly(
                CompanyServiceListingUnavailableException.class,
                () -> listingService.listServices(
                        COMPANY_ID,
                        null,
                        null,
                        null
                )
        );
    }

    @Test
    void shouldRejectIncorrectlyScopedRepositoryResult() {

        CompanyService record = provisioning(
                PROVISIONING_ID,
                BANK_ID,
                UUID.randomUUID(),
                SERVICE_ID
        );

        when(repository
                .findAllByBankIdAndCompanyIdOrderByIdAsc(
                        BANK_ID,
                        COMPANY_ID,
                        PageRequest.of(0, 26)
                )).thenReturn(List.of(record));

        assertThrowsExactly(
                CompanyServiceListingUnavailableException.class,
                () -> listingService.listServices(
                        COMPANY_ID,
                        null,
                        null,
                        null
                )
        );

        verifyNoInteractions(bankServiceRepository);
    }

    private void verifyNoInteractionsWithWrites() {

        verify(repository, never())
                .saveAndFlush(any(CompanyService.class));

        verify(repository, never())
                .lockByIdAndBankIdAndCompanyId(
                        any(UUID.class),
                        any(UUID.class),
                        any(UUID.class)
                );

        verify(companyFacade, never())
                .lockCompany(
                        any(UUID.class),
                        any(UUID.class)
                );
    }
}