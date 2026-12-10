package com.commercialbanking.account.infrastructure.persistence;

import com.commercialbanking.account.domain.AccountType;
import com.commercialbanking.account.domain.AccountTypeStatus;
import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.UUID;
import java.util.List;
import java.util.Optional;


/**
 * Persistence repository for the AccountType aggregate root.
 *
 * Provides bank-scoped product retrieval, duplicate detection,
 * status filtering and cursor-based listing operations.
 *
 * All bank identifiers supplied to this repository must be
 * resolved from the authenticated Bank Admin by the
 * application service.
 *
 * Unrestricted read and delete operations are intentionally
 * not exposed to protect tenant isolation and product history.
 *
 * Related requirements: FR-002, BR-002 and AT-002.
 */
public interface AccountTypeRepository
        extends Repository<AccountType, UUID> {

    /**
     * Persists a new or modified account product and flushes
     * pending changes to the database.
     *
     * Flushing allows database constraint violations and
     * optimistic locking conflicts to be detected before
     * the application service completes its operation.
     *
     * @param accountType product to persist
     * @param <S> account type entity subtype
     * @return persisted account product
     */
    <S extends AccountType> S saveAndFlush(S accountType);

    /**
     * Retrieves an account product within the supplied bank scope.
     *
     * Returns an empty result for both nonexistent products
     * and products belonging to another bank.
     *
     * @param id account product identity
     * @param bankId authenticated bank scope
     * @return matching product, if present
     */
    Optional<AccountType> findByIdAndBankId(
            UUID id,
            UUID bankId
    );

    /**
     * Retrieves a product using its stable product code
     * within the specified bank.
     *
     * @param bankId authenticated bank scope
     * @param productCode stable product identifier
     * @return matching product, if present
     */
    Optional<AccountType> findByBankIdAndProductCode(
            UUID bankId,
            String productCode
    );

    /**
     * Checks whether a product code already exists
     * within the specified bank.
     *
     * Used during account product creation.
     *
     * The database uniqueness constraint remains the final
     * protection against concurrent duplicate requests.
     *
     * @param bankId authenticated bank scope
     * @param productCode product code to verify
     * @return true if the product code already exists
     */
    boolean existsByBankIdAndProductCode(
            UUID bankId,
            String productCode
    );

    /**
     * Checks whether a normalized product display name
     * already exists within the bank.
     *
     * Uses PostgreSQL lower(btrim(...)) normalization to
     * match the existing unique display-name index exactly.
     *
     * @param bankId authenticated bank scope
     * @param displayName product display name to verify
     * @return true if the normalized name already exists
     */
    @Query(value = """
            SELECT EXISTS (
                SELECT 1
                FROM public.account_type
                WHERE bank_id = :bankId
                  AND lower(btrim(display_name))
                      = lower(btrim(:displayName))
            )
            """, nativeQuery = true)
    boolean existsByNormalizedDisplayName(
            @Param("bankId") UUID bankId,
            @Param("displayName") String displayName
    );

    /**
     * Checks whether another product within the same bank
     * already uses the requested normalized display name.
     *
     * Excludes the product being maintained so that its
     * existing display name does not conflict with itself.
     *
     * @param bankId authenticated bank scope
     * @param displayName requested product display name
     * @param excludedId identity of the product being maintained
     * @return true if another product uses the name
     */
    @Query(value = """
            SELECT EXISTS (
                SELECT 1
                FROM public.account_type
                WHERE bank_id = :bankId
                  AND id <> :excludedId
                  AND lower(btrim(display_name))
                      = lower(btrim(:displayName))
            )
            """, nativeQuery = true)
    boolean existsByNormalizedDisplayNameExcludingId(
            @Param("bankId") UUID bankId,
            @Param("displayName") String displayName,
            @Param("excludedId") UUID excludedId
    );

    /**
     * Retrieves the initial page of account products
     * belonging to the specified bank.
     *
     * Orders products using their immutable product codes
     * to provide deterministic pagination.
     *
     * @param bankId authenticated bank scope
     * @param pageable zero-offset query size
     * @return ordered account products
     */
    List<AccountType> findByBankIdOrderByProductCodeAsc(
            UUID bankId,
            Pageable pageable
    );

    /**
     * Retrieves the initial page of products matching
     * the requested lifecycle status.
     *
     * Applies bank and status filters before pagination.
     *
     * @param bankId authenticated bank scope
     * @param status requested product lifecycle status
     * @param pageable zero-offset query size
     * @return ordered products matching the status
     */
    List<AccountType>
    findByBankIdAndStatusOrderByProductCodeAsc(
            UUID bankId,
            AccountTypeStatus status,
            Pageable pageable
    );

    /**
     * Retrieves the next page of bank-owned products
     * after the supplied product-code cursor position.
     *
     * Uses keyset pagination rather than increasing
     * the database offset.
     *
     * @param bankId authenticated bank scope
     * @param productCode last product code from the previous page
     * @param pageable zero-offset query size
     * @return ordered products after the cursor position
     */
    List<AccountType>
    findByBankIdAndProductCodeGreaterThanOrderByProductCodeAsc(
            UUID bankId,
            String productCode,
            Pageable pageable
    );

    /**
     * Retrieves the next page of products matching
     * both bank ownership and lifecycle status.
     *
     * Preserves the original status filter when advancing
     * through cursor-based pages.
     *
     * @param bankId authenticated bank scope
     * @param status requested lifecycle status
     * @param productCode last product code from the previous page
     * @param pageable zero-offset query size
     * @return ordered products after the cursor position
     */
    List<AccountType>
    findByBankIdAndStatusAndProductCodeGreaterThanOrderByProductCodeAsc(
            UUID bankId,
            AccountTypeStatus status,
            String productCode,
            Pageable pageable
    );

    /**
     * Counts account products within the supplied bank scope.
     *
     * @param bankId authenticated bank scope
     * @return total number of products belonging to the bank
     */
    long countByBankId(UUID bankId);

    /**
     * Counts products matching the requested bank
     * and lifecycle status.
     *
     * @param bankId authenticated bank scope
     * @param status requested product lifecycle status
     * @return number of products matching both filters
     */
    long countByBankIdAndStatus(
            UUID bankId,
            AccountTypeStatus status
    );


    /**
     * Retrieves and locks the source account's product
     * within the authorized bank.
     *
     * Prevents concurrent product retirement from
     * invalidating account-link eligibility before
     * the enclosing creation transaction commits.
     *
     * The product identifier must originate from
     * the locked BankAccount, not the client.
     *
     * Requirements: FR-005, FR-006, FR-036, FR-037.
     * Architecture: Sections 3.2 and 10.2.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Transactional(propagation = Propagation.MANDATORY)
    @Query("""
        SELECT p
        FROM AccountType p
        WHERE p.id = :productId
          AND p.bankId = :bankId
        """)
    Optional<AccountType> lockForLinkByIdAndBankId(

            @Param("productId") UUID productId,

            @Param("bankId") UUID bankId
    );


}