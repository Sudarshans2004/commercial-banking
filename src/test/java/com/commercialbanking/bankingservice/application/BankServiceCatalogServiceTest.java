package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.UnauthorizedBankAdminException;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceScope;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import com.commercialbanking.bankingservice.infrastructure.persistence.BankServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.ServicePermissionRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BankServiceCatalogServiceTest {

    private final UUID bankId = UUID.randomUUID();

    private final BankServiceRepository services =
            mock(BankServiceRepository.class);

    private final ServicePermissionRepository permissions =
            mock(ServicePermissionRepository.class);

    private final BankScopePolicy bankScopePolicy =
            mock(BankScopePolicy.class);

    private final BankServiceCatalogService service =
            new BankServiceCatalogService(
                    services,
                    permissions,
                    bankScopePolicy
            );

    @BeforeEach
    void setUp() {

        when(bankScopePolicy.resolveBankId())
                .thenReturn(bankId);
    }

    @Test
    void shouldReturnEmptyCatalog() {

        when(services
                .findAllByBankIdOrderByServiceCodeAsc(bankId))
                .thenReturn(List.of());

        var result =
                service.listServices(null, null, null);

        assertTrue(result.data().isEmpty());

        assertEquals(25, result.pageSize());

        assertNull(result.nextCursor());

        verifyNoInteractions(permissions);
    }

    @Test
    void shouldReturnActualMappedPermissions() {

        BankService statements = mockService(
                BankServiceCode.STATEMENTS,
                BankServiceStatus.ACTIVE
        );

        when(services
                .findAllByBankIdOrderByServiceCodeAsc(bankId))
                .thenReturn(List.of(statements));

        when(permissions.findPermissionViews(
                statements.getId(),
                bankId
        )).thenReturn(List.of(

                permission("STATEMENTS.VIEW", "ACCOUNT"),

                permission("STATEMENTS.DOWNLOAD", "ACCOUNT")
        ));

        var result =
                service.listServices(null, null, null);

        assertEquals(1, result.data().size());

        var response = result.data().getFirst();

        assertEquals(
                BankServiceCode.STATEMENTS,
                response.serviceCode()
        );

        assertEquals(
                List.of(
                        "STATEMENTS.DOWNLOAD",
                        "STATEMENTS.VIEW"
                ),
                response.permissions()
        );

        assertEquals(1L, response.version());

        assertNull(result.nextCursor());
    }

    @Test
    void shouldApplyActiveStatusFilter() {

        when(services
                .findAllByBankIdAndStatusOrderByServiceCodeAsc(
                        bankId,
                        BankServiceStatus.ACTIVE
                )).thenReturn(List.of());

        service.listServices(
                BankServiceStatus.ACTIVE,
                null,
                null
        );

        verify(services)
                .findAllByBankIdAndStatusOrderByServiceCodeAsc(
                        bankId,
                        BankServiceStatus.ACTIVE
                );

        verify(services, never())
                .findAllByBankIdOrderByServiceCodeAsc(
                        any()
                );
    }

    @Test
    void shouldReturnRetiredAdministrativeMetadata() {

        BankService retired = mockService(
                BankServiceCode.BALANCE,
                BankServiceStatus.RETIRED
        );

        when(services
                .findAllByBankIdAndStatusOrderByServiceCodeAsc(
                        bankId,
                        BankServiceStatus.RETIRED
                )).thenReturn(List.of(retired));

        when(permissions.findPermissionViews(
                retired.getId(),
                bankId
        )).thenReturn(List.of(
                permission("BALANCE.VIEW", "ACCOUNT")
        ));

        var result = service.listServices(
                BankServiceStatus.RETIRED,
                null,
                null
        );

        assertEquals(
                BankServiceStatus.RETIRED,
                result.data().getFirst().status()
        );
    }

    @Test
    void shouldPaginateUsingStableServiceCode() {

        BankService balance = mockService(
                BankServiceCode.BALANCE,
                BankServiceStatus.ACTIVE
        );

        BankService alerts = mockService(
                BankServiceCode.ALERTS,
                BankServiceStatus.ACTIVE
        );

        // Deliberately unordered input verifies
        // deterministic lexical ordering.
        when(services
                .findAllByBankIdOrderByServiceCodeAsc(bankId))
                .thenReturn(List.of(balance, alerts));

        when(permissions.findPermissionViews(
                balance.getId(),
                bankId
        )).thenReturn(List.of(
                permission("BALANCE.VIEW", "ACCOUNT")
        ));

        when(permissions.findPermissionViews(
                alerts.getId(),
                bankId
        )).thenReturn(List.of(
                permission("ALERTS.VIEW", "ACCOUNT")
        ));

        var first =
                service.listServices(null, 1, null);

        assertEquals(
                BankServiceCode.ALERTS,
                first.data().getFirst().serviceCode()
        );

        assertNotNull(first.nextCursor());

        // Only selected page items require permission queries.
        verify(permissions, never()).findPermissionViews(
                balance.getId(),
                bankId
        );

        var second =
                service.listServices(
                        null,
                        1,
                        first.nextCursor()
                );

        assertEquals(
                BankServiceCode.BALANCE,
                second.data().getFirst().serviceCode()
        );

        assertNull(second.nextCursor());
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 101})
    void shouldRejectInvalidPageSize(int pageSize) {

        assertThrows(
                InvalidBankServiceQueryException.class,
                () -> service.listServices(
                        null,
                        pageSize,
                        null
                )
        );

        verifyNoInteractions(services, permissions);
    }

    @Test
    void shouldRejectMalformedCursor() {

        assertThrows(
                InvalidBankServiceQueryException.class,
                () -> service.listServices(
                        null,
                        25,
                        "%%%"
                )
        );

        verifyNoInteractions(services, permissions);
    }

    @Test
    void shouldRejectForeignBankCursor() {

        String cursor = BankServiceCursor.encode(
                UUID.randomUUID(),
                null,
                BankServiceCode.BALANCE
        );

        assertThrows(
                InvalidBankServiceQueryException.class,
                () -> service.listServices(
                        null,
                        25,
                        cursor
                )
        );

        verifyNoInteractions(services, permissions);
    }

    @Test
    void shouldRejectCursorWithDifferentFilter() {

        String cursor = BankServiceCursor.encode(
                bankId,
                BankServiceStatus.ACTIVE,
                BankServiceCode.BALANCE
        );

        assertThrows(
                InvalidBankServiceQueryException.class,
                () -> service.listServices(
                        BankServiceStatus.RETIRED,
                        25,
                        cursor
                )
        );

        verifyNoInteractions(services, permissions);
    }

    @Test
    void shouldRejectUnauthorizedBankAdmin() {

        when(bankScopePolicy.resolveBankId())

                .thenThrow(
                        new UnauthorizedBankAdminException(
                                "Bank Admin access required"
                        )
                );

        assertThrows(
                UnauthorizedBankAdminException.class,
                () -> service.listServices(
                        null,
                        25,
                        null
                )
        );

        verifyNoInteractions(services, permissions);
    }

    @Test
    void shouldRejectInvalidPersistedPermission() {

        BankService balance = mockService(
                BankServiceCode.BALANCE,
                BankServiceStatus.ACTIVE
        );

        when(services
                .findAllByBankIdOrderByServiceCodeAsc(bankId))
                .thenReturn(List.of(balance));

        // Simulates a database association that exists
        // but violates the approved service/action matrix.
        when(permissions.findPermissionViews(
                balance.getId(),
                bankId
        )).thenReturn(List.of(
                permission("STATEMENTS.VIEW", "ACCOUNT")
        ));

        assertThrows(
                BankServiceCatalogUnavailableException.class,
                () -> service.listServices(
                        null,
                        null,
                        null
                )
        );
    }

    @Test
    void shouldRejectMissingPermissionMappings() {

        BankService statements = mockService(
                BankServiceCode.STATEMENTS,
                BankServiceStatus.ACTIVE
        );

        when(services
                .findAllByBankIdOrderByServiceCodeAsc(bankId))
                .thenReturn(List.of(statements));

        when(permissions.findPermissionViews(
                statements.getId(),
                bankId
        )).thenReturn(List.of());

        assertThrows(
                BankServiceCatalogUnavailableException.class,
                () -> service.listServices(
                        null,
                        null,
                        null
                )
        );
    }

    @Test
    void shouldRejectUnexpectedForeignServiceResult() {

        BankService foreign = mockService(
                BankServiceCode.BALANCE,
                BankServiceStatus.ACTIVE
        );

        when(foreign.getBankId())
                .thenReturn(UUID.randomUUID());

        when(services
                .findAllByBankIdOrderByServiceCodeAsc(bankId))
                .thenReturn(List.of(foreign));

        // Defensive protection if an incorrect repository
        // implementation ever returns a foreign resource.
        assertThrows(
                BankServiceCatalogUnavailableException.class,
                () -> service.listServices(
                        null,
                        null,
                        null
                )
        );

        verifyNoInteractions(permissions);
    }

    private BankService mockService(
            BankServiceCode code,
            BankServiceStatus status
    ) {

        BankService service = mock(BankService.class);

        when(service.getId())
                .thenReturn(UUID.randomUUID());

        when(service.getBankId())
                .thenReturn(bankId);

        when(service.getServiceCode())
                .thenReturn(code);

        when(service.getDisplayName())
                .thenReturn(code.name());

        when(service.getStatus())
                .thenReturn(status);

        when(service.getScope())
                .thenReturn(BankServiceScope.ACCOUNT);

        when(service.getVersion())
                .thenReturn(1L);

        return service;
    }

    /**
     * Creates a deterministic permission projection for unit tests.
     *
     * Use a concrete implementation instead of nested Mockito
     * stubbing because this helper is called inside thenReturn().
     */
    private ServicePermissionRepository.PermissionView
    permission(String code, String scope) {

        return new ServicePermissionRepository.PermissionView() {

            @Override
            public String getPermissionCode() {
                return code;
            }

            @Override
            public String getPermissionScope() {
                return scope;
            }
        };
    }}