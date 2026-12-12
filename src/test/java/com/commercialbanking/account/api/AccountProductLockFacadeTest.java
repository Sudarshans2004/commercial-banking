package com.commercialbanking.account.api;

import com.commercialbanking.account.domain.AccountType;
import com.commercialbanking.account.domain.AccountTypeStatus;
import com.commercialbanking.account.infrastructure.persistence.AccountTypeRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Verifies the account module's bank-scoped
 * product locking contract.
 */
class AccountProductLockFacadeTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID PRODUCT_ID =
            UUID.randomUUID();

    private final AccountTypeRepository repository =
            mock(AccountTypeRepository.class);

    private final AccountType product =
            mock(AccountType.class);

    private final AccountProductLockFacade facade =
            new AccountProductLockFacade(repository);

    @BeforeEach
    void setUp() {

        when(product.getId())
                .thenReturn(PRODUCT_ID);

        when(product.getBankId())
                .thenReturn(BANK_ID);
    }

    /**
     * The facade must expose accurate lifecycle
     * information without returning the JPA entity.
     */
    @ParameterizedTest
    @EnumSource(
            value = AccountTypeStatus.class,
            names = {"ACTIVE", "RETIRED"}
    )
    void shouldReturnTrustedProductSnapshot(
            AccountTypeStatus status
    ) {

        when(product.getStatus())
                .thenReturn(status);

        when(repository.lockForLinkByIdAndBankId(
                PRODUCT_ID,
                BANK_ID
        )).thenReturn(Optional.of(product));

        var result = facade.lockProduct(
                BANK_ID,
                PRODUCT_ID
        ).orElseThrow();

        assertEquals(PRODUCT_ID, result.id());

        assertEquals(BANK_ID, result.bankId());

        assertEquals(
                status == AccountTypeStatus.ACTIVE,
                result.active()
        );

        verify(repository).lockForLinkByIdAndBankId(
                PRODUCT_ID,
                BANK_ID
        );
    }

    /**
     * Missing products must not produce an invented
     * or default-active snapshot.
     */
    @Test
    void shouldReturnEmptyForMissingProduct() {

        when(repository.lockForLinkByIdAndBankId(
                PRODUCT_ID,
                BANK_ID
        )).thenReturn(Optional.empty());

        assertTrue(
                facade.lockProduct(
                        BANK_ID,
                        PRODUCT_ID
                ).isEmpty()
        );
    }

    /**
     * Defence in depth against an unexpected
     * foreign-bank repository result.
     */
    @Test
    void shouldRejectForeignBankProduct() {

        when(product.getBankId())
                .thenReturn(UUID.randomUUID());

        when(repository.lockForLinkByIdAndBankId(
                PRODUCT_ID,
                BANK_ID
        )).thenReturn(Optional.of(product));

        assertTrue(
                facade.lockProduct(
                        BANK_ID,
                        PRODUCT_ID
                ).isEmpty()
        );

        verify(product, never()).getStatus();
    }

    @Test
    void shouldRejectUnexpectedProductIdentity() {

        when(product.getId())
                .thenReturn(UUID.randomUUID());

        when(repository.lockForLinkByIdAndBankId(
                PRODUCT_ID,
                BANK_ID
        )).thenReturn(Optional.of(product));

        assertTrue(
                facade.lockProduct(
                        BANK_ID,
                        PRODUCT_ID
                ).isEmpty()
        );

        verify(product, never()).getStatus();
    }

    /**
     * Missing bank scope must fail before any
     * repository access.
     */
    @Test
    void shouldRejectMissingBankScope() {

        assertThrowsExactly(
                NullPointerException.class,
                () -> facade.lockProduct(
                        null,
                        PRODUCT_ID
                )
        );

        verifyNoInteractions(repository);
    }
}