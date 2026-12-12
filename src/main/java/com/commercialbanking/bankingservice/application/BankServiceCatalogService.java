package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bank.application.BankScopePolicy;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.BankServiceCode;
import com.commercialbanking.bankingservice.domain.BankServiceStatus;

import com.commercialbanking.bankingservice.domain.policy.ServiceActionPolicy;

import com.commercialbanking.bankingservice.infrastructure.persistence.BankServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.ServicePermissionRepository;

import com.commercialbanking.bankingservice.web.dto.BankServiceResponse;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Retrieves bank-owned non-payment service definitions.
 *
 * Requirements:
 * FR-007 - Non-payment catalog.
 * FR-036 - Bank-level data isolation.
 *
 * Application service responsibilities:
 * - Resolve authenticated Bank Admin authority.
 * - Validate filters and continuation cursors.
 * - Retrieve only the authorized bank's catalog.
 * - Resolve actual persisted service permissions.
 * - Return safe paginated DTOs.
 */
@Service
public class BankServiceCatalogService {

    private static final int DEFAULT_PAGE_SIZE = 25;

    private static final int MAX_PAGE_SIZE = 100;

    private final BankServiceRepository serviceRepository;

    private final ServicePermissionRepository permissionRepository;

    private final BankScopePolicy bankScopePolicy;

    public BankServiceCatalogService(
            BankServiceRepository serviceRepository,
            ServicePermissionRepository permissionRepository,
            BankScopePolicy bankScopePolicy
    ) {

        this.serviceRepository = serviceRepository;

        this.permissionRepository = permissionRepository;

        this.bankScopePolicy = bankScopePolicy;
    }

    /**
     * Lists service definitions within the authenticated
     * Bank Admin's bank scope.
     *
     * Repeatable-read isolation provides a consistent
     * database snapshot for service and permission queries
     * when this method opens its transaction.
     */
    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public BankServiceCatalogPage listServices(
            BankServiceStatus status,
            Integer requestedPageSize,
            String cursor
    ) {

        // Authorization must precede catalog data access.
        // Never derive bank scope from client input.
        UUID bankId = bankScopePolicy.resolveBankId();

        int pageSize = validatePageSize(
                requestedPageSize
        );

        BankServiceCode lastCode =
                BankServiceCursor.decode(
                        cursor,
                        bankId,
                        status
                );

        // Apply bank scope and lifecycle filtering
        // in the repository before pagination.
        List<BankService> catalog =
                status == null

                        ? serviceRepository
                        .findAllByBankIdOrderByServiceCodeAsc(
                                bankId
                        )

                        : serviceRepository
                        .findAllByBankIdAndStatusOrderByServiceCodeAsc(
                                bankId,
                                status
                        );

        // Release 1.0 supports only five unique service
        // definitions per bank.
        if (catalog.size()
                > BankServiceCode.values().length) {

            throw new BankServiceCatalogUnavailableException();
        }

        // Ensure stable lexical ordering by service code,
        // independent of enum declaration order.
        List<BankService> remaining = catalog.stream()

                .filter(service ->
                        lastCode == null
                                || service.getServiceCode()
                                .name()
                                .compareTo(lastCode.name()) > 0
                )

                .sorted(
                        Comparator.comparing(
                                service ->
                                        service.getServiceCode()
                                                .name()
                        )
                )

                // Retrieve one additional item to determine
                // whether another page exists.
                .limit(pageSize + 1L)

                .toList();

        boolean hasMore =
                remaining.size() > pageSize;

        List<BankService> selected = hasMore

                ? remaining.subList(0, pageSize)

                : remaining;

        // Convert actual persisted definitions into
        // safe administrative response DTOs.
        List<BankServiceResponse> data =
                selected.stream()

                        .map(service ->
                                toResponse(service, bankId)
                        )

                        .toList();

        String nextCursor = null;

        if (hasMore) {

            nextCursor = BankServiceCursor.encode(
                    bankId,
                    status,
                    selected.getLast().getServiceCode()
            );
        }

        return new BankServiceCatalogPage(
                data,
                nextCursor,
                pageSize
        );
    }

    /**
     * Loads the actual persisted permission mappings
     * for one bank-owned service.
     *
     * Never expose an invalid association or silently
     * replace database mappings with the allowlist.
     */
    private BankServiceResponse toResponse(
            BankService service,
            UUID authorizedBankId
    ) {

        // Defensive tenant check in addition to the
        // repository's bank-scoped query.
        if (!authorizedBankId.equals(
                service.getBankId()
        )) {

            throw new BankServiceCatalogUnavailableException();
        }

        var mappings = permissionRepository
                .findPermissionViews(
                        service.getId(),
                        authorizedBankId
                );

        List<String> permissionCodes =
                new ArrayList<>();

        try {

            for (var mapping : mappings) {

                // Validate both the atomic permission code
                // and its authoritative database scope.
                ServiceActionPolicy.validatePermission(
                        service.getServiceCode(),
                        service.getScope(),
                        mapping.getPermissionCode(),
                        mapping.getPermissionScope()
                );

                permissionCodes.add(
                        mapping.getPermissionCode()
                );
            }

            // Under the proposed fixed-action-set policy,
            // missing or duplicate mappings are invalid.
            ServiceActionPolicy.validateActionSet(
                    service.getServiceCode(),
                    service.getScope(),
                    permissionCodes
            );

        } catch (IllegalArgumentException exception) {

            // Invalid persisted configuration must fail closed.
            throw new BankServiceCatalogUnavailableException(
                    exception
            );
        }

        return BankServiceResponse.from(
                service,
                permissionCodes.stream()
                        .sorted()
                        .toList()
        );
    }

    /**
     * Applies the existing shared pagination limits.
     */
    private int validatePageSize(
            Integer requestedPageSize
    ) {

        int pageSize = requestedPageSize == null

                ? DEFAULT_PAGE_SIZE

                : requestedPageSize;

        if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {

            throw new InvalidBankServiceQueryException(
                    "Invalid service catalog page size"
            );
        }

        return pageSize;
    }
}