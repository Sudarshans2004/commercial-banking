package com.commercialbanking.bankingservice.application;

import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.CompanyProvisioningFacade;

import com.commercialbanking.bankingservice.domain.BankService;
import com.commercialbanking.bankingservice.domain.CompanyService;
import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;

import com.commercialbanking.bankingservice.domain.policy.CompanyServicePolicyException;

import com.commercialbanking.bankingservice.infrastructure.persistence.BankServiceRepository;
import com.commercialbanking.bankingservice.infrastructure.persistence.CompanyServiceRepository;

import com.commercialbanking.bankingservice.web.dto.CompanyServiceResponse;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.commercialbanking.bankingservice.domain.policy
        .CompanyServicePolicyException.Reason.RESOURCE_NOT_FOUND;

/**
 * Bank Admin administrative listing of company services.
 *
 * Requirements:
 * FR-008 - Bank-controlled provisioning.
 * FR-027 - Service suspension.
 * FR-036 - Bank and company isolation.
 *
 * API contract: A05.
 */
@Service
public class CompanyServiceListingService {

    private static final int DEFAULT_PAGE_SIZE = 25;

    private static final int MAX_PAGE_SIZE = 100;

    private final BankScopePolicy bankScopePolicy;

    private final CompanyProvisioningFacade companyFacade;

    private final CompanyServiceRepository repository;

    private final BankServiceRepository bankServiceRepository;

    public CompanyServiceListingService(
            BankScopePolicy bankScopePolicy,
            CompanyProvisioningFacade companyFacade,
            CompanyServiceRepository repository,
            BankServiceRepository bankServiceRepository
    ) {

        this.bankScopePolicy = bankScopePolicy;
        this.companyFacade = companyFacade;
        this.repository = repository;
        this.bankServiceRepository = bankServiceRepository;
    }

    /**
     * Uses a consistent PostgreSQL snapshot for company
     * ownership, provisioning records and catalog metadata.
     *
     * No write locks or lifecycle mutations are performed.
     */
    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ
    )
    public CompanyServicePage listServices(
            UUID companyId,
            CompanyServiceStatus status,
            Integer requestedPageSize,
            String cursor
    ) {

        /*
         * Never accept bank identity from the client.
         *
         * Resolve active local Bank Admin authority
         * through our existing security policy.
         */
        UUID bankId = bankScopePolicy.resolveBankId();

        Objects.requireNonNull(
                companyId,
                "Company ID is required"
        );

        /*
         * A foreign-bank company must not be
         * distinguishable from a nonexistent company.
         */
        if (!companyFacade.existsCompany(
                bankId,
                companyId
        )) {

            throw new CompanyServicePolicyException(
                    RESOURCE_NOT_FOUND
            );
        }

        int pageSize = resolvePageSize(
                requestedPageSize
        );

        UUID afterId = CompanyServiceCursor.decode(
                cursor,
                bankId,
                companyId,
                status
        );

        /*
         * Retrieve one extra record to determine
         * whether another page is available.
         */
        PageRequest pageable = PageRequest.of(
                0,
                pageSize + 1
        );

        List<CompanyService> records = findRecords(
                bankId,
                companyId,
                status,
                afterId,
                pageable
        );

        boolean hasNext = records.size() > pageSize;

        List<CompanyService> visibleRecords = hasNext
                ? records.subList(0, pageSize)
                : records;

        List<CompanyServiceResponse> data =
                visibleRecords.stream()
                        .map(record -> toResponse(
                                bankId,
                                companyId,
                                status,
                                record
                        ))
                        .toList();

        String nextCursor = null;

        if (hasNext) {

            UUID lastId =
                    visibleRecords.getLast().getId();

            nextCursor = CompanyServiceCursor.encode(
                    bankId,
                    companyId,
                    status,
                    lastId
            );
        }

        return new CompanyServicePage(
                data,
                nextCursor,
                pageSize
        );
    }

    private int resolvePageSize(
            Integer requestedPageSize
    ) {

        if (requestedPageSize == null) {
            return DEFAULT_PAGE_SIZE;
        }

        if (requestedPageSize < 1
                || requestedPageSize > MAX_PAGE_SIZE) {

            throw new CompanyServiceQueryException(
                    "Page size must be between 1 and 100"
            );
        }

        return requestedPageSize;
    }

    /**
     * Selects the appropriate bounded database query.
     *
     * Tenant and status filtering occur before pagination.
     */
    private List<CompanyService> findRecords(
            UUID bankId,
            UUID companyId,
            CompanyServiceStatus status,
            UUID afterId,
            PageRequest pageable
    ) {

        if (afterId == null) {

            if (status == null) {

                return repository
                        .findAllByBankIdAndCompanyIdOrderByIdAsc(
                                bankId,
                                companyId,
                                pageable
                        );
            }

            return repository
                    .findAllByBankIdAndCompanyIdAndStatusOrderByIdAsc(
                            bankId,
                            companyId,
                            status,
                            pageable
                    );
        }

        if (status == null) {

            return repository
                    .findAllByBankIdAndCompanyIdAndIdGreaterThanOrderByIdAsc(
                            bankId,
                            companyId,
                            afterId,
                            pageable
                    );
        }

        return repository
                .findAllByBankIdAndCompanyIdAndStatusAndIdGreaterThanOrderByIdAsc(
                        bankId,
                        companyId,
                        status,
                        afterId,
                        pageable
                );
    }

    /**
     * Maps persistence entities to an explicit safe
     * response without exposing managed JPA objects.
     */
    private CompanyServiceResponse toResponse(
            UUID bankId,
            UUID companyId,
            CompanyServiceStatus requestedStatus,
            CompanyService provisioning
    ) {

        /*
         * Defense in depth: repository results must
         * match the authorized request scope.
         */
        if (!bankId.equals(provisioning.getBankId())
                || !companyId.equals(
                provisioning.getCompanyId()
        )
                || (requestedStatus != null
                && requestedStatus
                != provisioning.getStatus())) {

            throw new CompanyServiceListingUnavailableException(
                    "Invalid stored company service scope"
            );
        }

        BankService service = bankServiceRepository
                .findByIdAndBankId(
                        provisioning.getServiceId(),
                        bankId
                )
                .orElseThrow(
                        () -> new CompanyServiceListingUnavailableException(
                                "Missing bank service configuration"
                        )
                );

        if (!bankId.equals(service.getBankId())
                || !provisioning.getServiceId()
                .equals(service.getId())) {

            throw new CompanyServiceListingUnavailableException(
                    "Invalid stored bank service scope"
            );
        }

        /*
         * Retired bank definitions remain visible
         * as administrative history.
         *
         * Their visibility does not restore effective
         * account eligibility or user permissions.
         */
        return new CompanyServiceResponse(
                provisioning.getId(),
                provisioning.getCompanyId(),
                service.getId(),
                service.getServiceCode(),
                service.getDisplayName(),
                service.getScope(),
                provisioning.getStatus(),
                service.getStatus(),
                provisioning.getCreatedAt(),
                provisioning.getUpdatedAt(),
                provisioning.getVersion(),
                provisioning.getEpoch()
        );
    }
}