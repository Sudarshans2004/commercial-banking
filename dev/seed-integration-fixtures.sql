\set ON_ERROR_STOP on

BEGIN;

-- =========================================================
-- Unified Integration Testing - PostgreSQL Fixtures
--
-- Developer 1 PostgreSQL integration test fixtures.
--
-- Execute only after Flyway V1 and V2 have completed.
--
-- Responsibilities:
--   1. Protect non-test environments.
--   2. Prevent concurrent fixture initialization.
--   3. Insert fixtures into an empty database.
--   4. Preserve existing integration records.
--   5. Validate required fixture identities and state.
--
-- Never execute against development or production databases.
-- =========================================================


-- =========================================================
-- 1. Environment safety guard
-- =========================================================

DO $$
BEGIN
    IF current_database() <> 'banking_test'
       OR current_user <> 'banking_owner' THEN

        RAISE EXCEPTION
            'Fixture initialization requires banking_test and banking_owner';

    END IF;
END $$;


-- Prevent concurrent initialization and writes while
-- checking and preparing the controlled integration fixtures.
-- Fail rather than waiting indefinitely for another transaction.

SET LOCAL lock_timeout = '5s';

LOCK TABLE
    public.bank,
    public.bank_admin,
    public.account_type,
    public.company,
    public.bank_account,
    public.company_account_link
IN SHARE ROW EXCLUSIVE MODE;


-- Determine whether all fixture tables are empty.
-- Existing records must never be overwritten.

SELECT NOT (
    EXISTS (SELECT 1 FROM public.bank)
    OR EXISTS (SELECT 1 FROM public.bank_admin)
    OR EXISTS (SELECT 1 FROM public.account_type)
    OR EXISTS (SELECT 1 FROM public.company)
    OR EXISTS (SELECT 1 FROM public.bank_account)
    OR EXISTS (SELECT 1 FROM public.company_account_link)
) AS fixture_tables_empty
\gset


-- Insert fixtures only into a fresh integration database.

\if :fixture_tables_empty

\echo Fresh integration database detected. Inserting fixtures.


-- =========================================================
-- 2. Bank fixtures
-- =========================================================

INSERT INTO public.bank (
    id,
    bank_code,
    legal_name,
    support_email,
    created_by,
    created_at,
    updated_at,
    version
)
VALUES
(
    '10000000-0000-0000-0000-000000000001',
    'IT_SHARED',
    'Integration Shared Bank',
    'shared@example.invalid',
    'integration-fixture',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP,
    1
),
(
    '30000000-0000-0000-0000-000000000001',
    'IT_PRODUCT_A',
    'Integration Product Bank A',
    'bank-a@example.invalid',
    'integration-fixture',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP,
    1
),
(
    '30000000-0000-0000-0000-000000000002',
    'IT_PRODUCT_B',
    'Integration Product Bank B',
    'bank-b@example.invalid',
    'integration-fixture',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP,
    1
);


-- =========================================================
-- 3. Bank administrator fixtures
-- =========================================================

-- The issuer must match the issuer configured in Spring Boot.
-- Subjects and statuses must match the existing Java tests.

INSERT INTO public.bank_admin (
    id,
    bank_id,
    issuer,
    subject_ref,
    display_name,
    status,
    created_at,
    updated_at,
    version
)
VALUES
(
    '40000000-0000-0000-0000-000000000001',
    '30000000-0000-0000-0000-000000000001',
    :'bank_staff_issuer',
    'it-product-admin-a',
    'Integration Administrator A',
    'ACTIVE',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP,
    1
),
(
    '40000000-0000-0000-0000-000000000002',
    '30000000-0000-0000-0000-000000000002',
    :'bank_staff_issuer',
    'it-product-admin-b',
    'Integration Administrator B',
    'ACTIVE',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP,
    1
),
(
    '40000000-0000-0000-0000-000000000003',
    '30000000-0000-0000-0000-000000000001',
    :'bank_staff_issuer',
    'it-product-disabled',
    'Integration Disabled Administrator',
    'DISABLED',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP,
    1
);


-- =========================================================
-- 4. Account product fixture
-- =========================================================

-- Reusable product for rename, retirement,
-- optimistic locking and relationship preservation tests.

INSERT INTO public.account_type (
    id,
    bank_id,
    product_code,
    family,
    display_name,
    interest_bearing,
    status,
    created_by,
    created_at,
    updated_at,
    version
)
VALUES (
    '50000000-0000-0000-0000-000000000001',
    '30000000-0000-0000-0000-000000000001',
    'IT_MNT_DDA',
    'DDA',
    'Integration Maintenance Checking',
    false,
    'ACTIVE',
    'bank-admin:40000000-0000-0000-0000-000000000001',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP,
    1
);


-- =========================================================
-- 5. Company fixture
-- =========================================================

-- Active company belonging to Integration Product Bank A.
-- Used by account ownership and relationship tests.

INSERT INTO public.company (
    id,
    bank_id,
    customer_ref,
    legal_name,
    entity_type,
    contact_name,
    contact_email,
    representative_ref,
    relationship_status,
    digital_status,
    activated_at,
    created_by,
    created_at,
    updated_at,
    version,
    epoch
)
VALUES (
    '60000000-0000-0000-0000-000000000001',
    '30000000-0000-0000-0000-000000000001',
    'IT-MNT-CUSTOMER',
    'Integration Maintenance Company LLC',
    'LLC',
    'Integration Contact',
    'company@example.invalid',
    'IT-MNT-REPRESENTATIVE',
    'APPROVED',
    'ACTIVE',
    CURRENT_TIMESTAMP,
    'bank-admin:40000000-0000-0000-0000-000000000001',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP,
    1,
    1
);


-- =========================================================
-- 6. Bank account fixtures
-- =========================================================

-- Both accounts belong to the same bank and customer.
-- Both reference the reusable maintenance account product.

INSERT INTO public.bank_account (
    id,
    bank_id,
    source_account_ref,
    owner_customer_ref,
    account_type_id,
    title,
    last_four,
    purpose,
    currency,
    status,
    created_at,
    updated_at,
    version,
    epoch
)
VALUES
(
    '70000000-0000-0000-0000-000000000001',
    '30000000-0000-0000-0000-000000000001',
    'IT-MNT-ACCOUNT-A',
    'IT-MNT-CUSTOMER',
    '50000000-0000-0000-0000-000000000001',
    'Integration Operating Account',
    '1001',
    'OPERATING',
    'USD',
    'ACTIVE',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP,
    1,
    1
),
(
    '70000000-0000-0000-0000-000000000002',
    '30000000-0000-0000-0000-000000000001',
    'IT-MNT-ACCOUNT-B',
    'IT-MNT-CUSTOMER',
    '50000000-0000-0000-0000-000000000001',
    'Integration Payroll Account',
    '1002',
    'PAYROLL',
    'USD',
    'ACTIVE',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP,
    1,
    1
);


-- =========================================================
-- 7. Company account link fixtures
-- =========================================================

-- Active links must have ended_at = NULL.
-- Product retirement tests verify that these links
-- remain unchanged after account product maintenance.

INSERT INTO public.company_account_link (
    id,
    bank_id,
    company_id,
    account_id,
    status,
    ended_at,
    created_by,
    created_at,
    updated_at,
    version
)
VALUES
(
    '80000000-0000-0000-0000-000000000001',
    '30000000-0000-0000-0000-000000000001',
    '60000000-0000-0000-0000-000000000001',
    '70000000-0000-0000-0000-000000000001',
    'LINKED',
    NULL,
    'bank-admin:40000000-0000-0000-0000-000000000001',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP,
    1
),
(
    '80000000-0000-0000-0000-000000000002',
    '30000000-0000-0000-0000-000000000001',
    '60000000-0000-0000-0000-000000000001',
    '70000000-0000-0000-0000-000000000002',
    'LINKED',
    NULL,
    'bank-admin:40000000-0000-0000-0000-000000000001',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP,
    1
);


-- =========================================================
-- Existing database handling
-- =========================================================

\else

-- Existing integration records must not be deleted,
-- overwritten or duplicated.
-- Continue to fixture validation instead.

\echo Existing integration data detected. Preserving records.

\endif


-- =========================================================
-- 8. Validate required fixture identities and baseline state
--
-- Validate specific fixture records instead of counting
-- every record in each table.
--
-- Integration tests may create additional synthetic
-- business records, which must remain unaffected.
-- =========================================================

SELECT (

    -- -----------------------------------------------------
    -- 8.1 Validate the three required bank identities
    -- -----------------------------------------------------

    (
        SELECT count(*)
        FROM public.bank
        WHERE (id::text, bank_code) IN (
            (
                '10000000-0000-0000-0000-000000000001',
                'IT_SHARED'
            ),
            (
                '30000000-0000-0000-0000-000000000001',
                'IT_PRODUCT_A'
            ),
            (
                '30000000-0000-0000-0000-000000000002',
                'IT_PRODUCT_B'
            )
        )
    ) = 3

    AND

    -- -----------------------------------------------------
    -- 8.2 Validate bank administrator identities
    -- -----------------------------------------------------

    -- Verify identity issuer, bank scope,
    -- subject reference and administrator status.

    (
        SELECT count(*)
        FROM public.bank_admin
        WHERE issuer = :'bank_staff_issuer'
          AND (
              id::text,
              bank_id::text,
              subject_ref,
              status::text
          ) IN (
              (
                  '40000000-0000-0000-0000-000000000001',
                  '30000000-0000-0000-0000-000000000001',
                  'it-product-admin-a',
                  'ACTIVE'
              ),
              (
                  '40000000-0000-0000-0000-000000000002',
                  '30000000-0000-0000-0000-000000000002',
                  'it-product-admin-b',
                  'ACTIVE'
              ),
              (
                  '40000000-0000-0000-0000-000000000003',
                  '30000000-0000-0000-0000-000000000001',
                  'it-product-disabled',
                  'DISABLED'
              )
          )
    ) = 3

    AND

    -- -----------------------------------------------------
    -- 8.3 Validate account product baseline state
    -- -----------------------------------------------------

    -- Maintenance tests require the original product
    -- configuration and optimistic-lock version.

    EXISTS (
        SELECT 1
        FROM public.account_type
        WHERE id = '50000000-0000-0000-0000-000000000001'
          AND bank_id = '30000000-0000-0000-0000-000000000001'
          AND product_code = 'IT_MNT_DDA'
          AND family = 'DDA'
          AND display_name = 'Integration Maintenance Checking'
          AND interest_bearing = false
          AND status = 'ACTIVE'
          AND version = 1
    )

    AND

    -- -----------------------------------------------------
    -- 8.4 Validate company ownership and activation state
    -- -----------------------------------------------------

    EXISTS (
        SELECT 1
        FROM public.company
        WHERE id = '60000000-0000-0000-0000-000000000001'
          AND bank_id = '30000000-0000-0000-0000-000000000001'
          AND customer_ref = 'IT-MNT-CUSTOMER'
          AND relationship_status = 'APPROVED'
          AND digital_status = 'ACTIVE'
    )

    AND

    -- -----------------------------------------------------
    -- 8.5 Validate both bank account fixtures
    -- -----------------------------------------------------

    -- Both accounts must belong to the expected bank,
    -- customer and reusable account product.

    (
        SELECT count(*)
        FROM public.bank_account
        WHERE bank_id = '30000000-0000-0000-0000-000000000001'
          AND account_type_id =
              '50000000-0000-0000-0000-000000000001'
          AND owner_customer_ref = 'IT-MNT-CUSTOMER'
          AND currency = 'USD'
          AND status = 'ACTIVE'
          AND (
              id::text,
              source_account_ref,
              purpose::text
          ) IN (
              (
                  '70000000-0000-0000-0000-000000000001',
                  'IT-MNT-ACCOUNT-A',
                  'OPERATING'
              ),
              (
                  '70000000-0000-0000-0000-000000000002',
                  'IT-MNT-ACCOUNT-B',
                  'PAYROLL'
              )
          )
    ) = 2

    AND

    -- -----------------------------------------------------
    -- 8.6 Validate company-account relationships
    -- -----------------------------------------------------

    -- Both links must remain active and reference
    -- their original company and bank accounts.

    (
        SELECT count(*)
        FROM public.company_account_link
        WHERE bank_id = '30000000-0000-0000-0000-000000000001'
          AND company_id =
              '60000000-0000-0000-0000-000000000001'
          AND status = 'LINKED'
          AND ended_at IS NULL
          AND (id::text, account_id::text) IN (
              (
                  '80000000-0000-0000-0000-000000000001',
                  '70000000-0000-0000-0000-000000000001'
              ),
              (
                  '80000000-0000-0000-0000-000000000002',
                  '70000000-0000-0000-0000-000000000002'
              )
          )
    ) = 2

) AS fixtures_valid
\gset


-- =========================================================
-- 9. Final fixture validation
-- =========================================================

\if :fixtures_valid

\echo Required integration fixtures validated successfully.

\else

-- Never silently repair inconsistent or incomplete fixtures.
-- Fail explicitly so the developer can investigate.
--
-- ON_ERROR_STOP terminates psql execution.
-- The uncommitted transaction will be rolled back when
-- the database connection closes.

DO $$
BEGIN
    RAISE EXCEPTION
        'Required integration fixtures are missing or inconsistent';
END $$;

\endif


-- =========================================================
-- 10. Commit
-- =========================================================

-- Commit only when all required fixtures have been
-- successfully inserted or validated.
--
-- Table locks are released when the transaction completes.

COMMIT;