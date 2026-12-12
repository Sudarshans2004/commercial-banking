package com.commercialbanking.bank.application;

import com.commercialbanking.bank.domain.Company;
import com.commercialbanking.bank.infrastructure.persistence.CompanyRepository;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CompanyProvisioningFacadeTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private final CompanyRepository repository =
            mock(CompanyRepository.class);

    private final CompanyProvisioningFacade facade =
            new CompanyProvisioningFacade(repository);

    /**
     * The facade reports authoritative company state.
     *
     * It does not independently change or filter
     * the company's lifecycle status.
     */
    @ParameterizedTest
    @EnumSource(Company.DigitalStatus.class)
    void shouldReturnLockedCompanySnapshot(
            Company.DigitalStatus status
    ) {

        Company company = mock(Company.class);

        when(company.getId())
                .thenReturn(COMPANY_ID);

        when(company.getBankId())
                .thenReturn(BANK_ID);

        when(company.getDigitalStatus())
                .thenReturn(status);

        when(repository.lockByIdAndBankId(
                COMPANY_ID,
                BANK_ID
        )).thenReturn(Optional.of(company));

        var snapshot = facade
                .lockCompany(BANK_ID, COMPANY_ID)
                .orElseThrow();

        assertEquals(COMPANY_ID, snapshot.id());

        assertEquals(BANK_ID, snapshot.bankId());

        assertEquals(
                status.name(),
                snapshot.digitalStatus()
        );

        verify(repository).lockByIdAndBankId(
                COMPANY_ID,
                BANK_ID
        );

        verifyNoMoreInteractions(repository);
    }

    /**
     * Foreign and missing companies must remain
     * indistinguishable at this boundary.
     */
    @Test
    void shouldReturnEmptyForUnavailableCompany() {

        when(repository.lockByIdAndBankId(
                COMPANY_ID,
                BANK_ID
        )).thenReturn(Optional.empty());

        assertTrue(
                facade.lockCompany(
                        BANK_ID,
                        COMPANY_ID
                ).isEmpty()
        );

        verify(repository).lockByIdAndBankId(
                COMPANY_ID,
                BANK_ID
        );
    }

    @Test
    void shouldRejectMissingBankId() {

        assertThrowsExactly(
                NullPointerException.class,
                () -> facade.lockCompany(
                        null,
                        COMPANY_ID
                )
        );

        verifyNoInteractions(repository);
    }

    @Test
    void shouldRejectMissingCompanyId() {

        assertThrowsExactly(
                NullPointerException.class,
                () -> facade.lockCompany(
                        BANK_ID,
                        null
                )
        );

        verifyNoInteractions(repository);
    }
    /**
     * Verify tenant-scoped company existence without
     * acquiring a pessimistic write lock.
     */
    @Test
    void shouldVerifyExistingCompanyWithoutLocking() {

        when(repository.existsByIdAndBankId(
                COMPANY_ID,
                BANK_ID
        )).thenReturn(true);

        assertTrue(
                facade.existsCompany(
                        BANK_ID,
                        COMPANY_ID
                )
        );

        verify(repository).existsByIdAndBankId(
                COMPANY_ID,
                BANK_ID
        );

        verifyNoMoreInteractions(repository);
    }

    @Test
    void shouldConcealUnavailableCompanyDuringRead() {

        when(repository.existsByIdAndBankId(
                COMPANY_ID,
                BANK_ID
        )).thenReturn(false);

        assertFalse(
                facade.existsCompany(
                        BANK_ID,
                        COMPANY_ID
                )
        );

        verify(repository).existsByIdAndBankId(
                COMPANY_ID,
                BANK_ID
        );

        verifyNoMoreInteractions(repository);
    }
}