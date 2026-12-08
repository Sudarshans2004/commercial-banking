\set ON_ERROR_STOP on

BEGIN;

-- =========================================================
-- Developer 1 PostgreSQL integration test fixtures.
--
-- Execute only after Flyway V1 and V2 have completed.
-- Never execute against development or production databases.
-- =========================================================

-- 1. Environment safety guard.
DO $$
BEGIN
    IF current_database() <> 'banking_test'
       OR current_user <> 'banking_owner' THEN

        RAISE EXCEPTION
            'Fixture initialization requires banking_test and banking_owner';

    END IF;

    -- Only initialize a fresh integration environment.
    -- Do not overwrite existing test data or business records.
    IF EXISTS (SELECT 1 FROM public.bank)
       OR EXISTS (SELECT 1 FROM public.bank_admin)
       OR EXISTS (SELECT 1 FROM public.account_type)
       OR EXISTS (SELECT 1 FROM public.company)
       OR EXISTS (SELECT 1 FROM public.bank_account)
       OR EXISTS (SELECT 1 FROM public.company_account_link) THEN

        RAISE EXCEPTION
            'Integration fixture tables must be empty';

    END IF;
END $$;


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

-- Commit only after all fixture insertions succeed.
COMMIT;