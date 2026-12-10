package com.commercialbanking.account.application;

import com.commercialbanking.account.infrastructure.persistence.CompanyAccountLinkRepository;

import com.commercialbanking.bank.application.BankScopePolicy;
import com.commercialbanking.bank.application.CompanyNotFoundException;

import com.commercialbanking.bank.infrastructure.persistence.CompanyRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Bank Admin application service for listing digital
 * account associations belonging to a registered company.
 *
 * Applies authorization before retrieving account
 * link records or processing continuation positions.
 *
 * Related requirements:
 * FR-005 - Existing account linking.
 * FR-026 - Historical link preservation.
 * FR-036 - Tenant isolation.
 * NFR-005 - Bounded listing performance.
 *
 * Architecture: A04 and Section 2.3.
 */
@Service
public class CompanyAccountLinkListService {

    private final BankScopePolicy bankScopePolicy;

    private final CompanyRepository companyRepository;

    private final CompanyAccountLinkRepository linkRepository;

    public CompanyAccountLinkListService(

            BankScopePolicy bankScopePolicy,

            CompanyRepository companyRepository,

            CompanyAccountLinkRepository linkRepository

    ) {

        this.bankScopePolicy = bankScopePolicy;

        this.companyRepository = companyRepository;

        this.linkRepository = linkRepository;
    }

    /**
     * Lists current and historical account links
     * for an authorized company.
     *
     * Read-only operation: no entity mutation,
     * version increment or success mutation audit.
     */
    @Transactional(readOnly = true)
    public CompanyAccountLinkPage list(

            CompanyAccountLinkQuery query

    ) {

        /*
         * Establish trusted administrator scope.
         *
         * Never accept the bank identifier from
         * query parameters, request headers or cursors.
         */
        UUID bankId = bankScopePolicy.resolveBankId();

        Objects.requireNonNull(query, "Listing query is required");

        /*
         * Verify company visibility before listing.
         *
         * This distinguishes an authorized company
         * with no account links from an unknown
         * or foreign-bank company.
         *
         * Both unknown and foreign companies use
         * the same resource-not-found exception.
         */
        companyRepository.findByIdAndBankId(

                query.companyId(),

                bankId

        ).orElseThrow(() ->

                new CompanyNotFoundException(
                        query.companyId()
                )
        );

        /*
         * Validate the continuation only after
         * company scope has been established.
         *
         * Cursor contents never grant authorization.
         */
        UUID afterId = CompanyAccountLinkCursor.decode(

                bankId,

                query
        );

        /*
         * The repository applies bank and company
         * filters before sorting and pagination.
         */
        List<CompanyAccountLinkItem> window =
                linkRepository.findCompanyLinkWindow(

                        bankId,

                        query.companyId(),

                        query.status(),

                        afterId,

                        query.pageSize()
                );

        /*
         * The repository retrieves one extra row
         * to determine whether more results exist.
         */
        boolean hasNextPage =
                window.size() > query.pageSize();

        List<CompanyAccountLinkItem> items =
                hasNextPage

                        ? window.subList(0, query.pageSize())

                        : window;

        String nextCursor = null;

        if (hasNextPage) {

            /*
             * Use the last returned link rather
             * than the extra look-ahead record.
             *
             * Otherwise the next page would skip
             * one legitimate result.
             */
            UUID lastReturnedLinkId =
                    items.getLast().id();

            nextCursor = CompanyAccountLinkCursor.encode(

                    bankId,

                    query,

                    lastReturnedLinkId
            );
        }

        return new CompanyAccountLinkPage(

                items,

                nextCursor,

                query.pageSize()
        );
    }
}