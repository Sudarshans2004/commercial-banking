-- ============================================================
-- P5.5: Simulated Core Banking Source Inventory
--
-- Requirements: FR-005, FR-006
-- Business rules: BR-005, BR-006
-- Architecture: A04, BANK_ACCOUNT
--
-- Development fixtures only.
-- Does not open real bank accounts or create digital links.
-- ============================================================

\set ON_ERROR_STOP on
\pset pager off

BEGIN;

DO $$
DECLARE

    -- Existing development bank identified from the P4 product.
    v_bank_id UUID :=
        '836db601-7a93-4b7c-a75f-06afe9b6ec75';

    v_product_id UUID;

    v_now TIMESTAMPTZ := CURRENT_TIMESTAMP;

    v_inserted_count INTEGER;

BEGIN

    -- Prevent accidental execution against the integration
    -- or production database.
    IF current_database() <> 'banking_dev' THEN
        RAISE EXCEPTION
            'Source inventory script requires banking_dev';
    END IF;

    -- Source inventory insertion is a privileged setup operation.
    -- Never grant INSERT permission to banking_app.
    IF current_user <> 'banking_owner' THEN
        RAISE EXCEPTION
            'Source inventory script requires banking_owner';
    END IF;

    -- The referenced bank must already exist.
    IF NOT EXISTS (
        SELECT 1
        FROM public.bank
        WHERE id = v_bank_id
    ) THEN
        RAISE EXCEPTION
            'Development bank does not exist';
    END IF;

    -- Resolve the active product from the existing bank catalog.
    -- Do not use or reactivate the retired P4 product.
    SELECT id
    INTO v_product_id
    FROM public.account_type
    WHERE bank_id = v_bank_id
      AND product_code = 'P5_COMM_DDA_001'
      AND family = 'DDA'
      AND status = 'ACTIVE'
    FOR SHARE;

    IF v_product_id IS NULL THEN
        RAISE EXCEPTION
            'Required active P5 account product does not exist';
    END IF;

    -- Populate synthetic source inventory.
    --
    -- Company registration is deliberately separate.
    -- These accounts represent existing legal-customer accounts,
    -- not digital banking associations.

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
        epoch,
        reason
    )
    VALUES

    -- ABC: Active operating account.
    (
        gen_random_uuid(),
        v_bank_id,
        'P5-SOURCE-ABC-001',
        'CUST-P5-ABC',
        v_product_id,
        'ABC Business Operating',
        '4521',
        'OPERATING',
        'USD',
        'ACTIVE',
        v_now,
        v_now,
        1,
        1,
        'Synthetic development inventory'
    ),

    -- ABC: Same product, different business purpose.
    (
        gen_random_uuid(),
        v_bank_id,
        'P5-SOURCE-ABC-002',
        'CUST-P5-ABC',
        v_product_id,
        'ABC Employee Payroll',
        '7812',
        'PAYROLL',
        'USD',
        'ACTIVE',
        v_now,
        v_now,
        1,
        1,
        'Synthetic development inventory'
    ),

    -- ABC: Reserve account.
    (
        gen_random_uuid(),
        v_bank_id,
        'P5-SOURCE-ABC-003',
        'CUST-P5-ABC',
        v_product_id,
        'ABC Business Reserve',
        '9632',
        'RESERVE',
        'USD',
        'ACTIVE',
        v_now,
        v_now,
        1,
        1,
        'Synthetic development inventory'
    ),

    -- ABC: Suspended account for negative linking tests.
    (
        gen_random_uuid(),
        v_bank_id,
        'P5-SOURCE-ABC-004',
        'CUST-P5-ABC',
        v_product_id,
        'ABC Suspended Account',
        '6824',
        'OPERATING',
        'USD',
        'SUSPENDED',
        v_now,
        v_now,
        1,
        1,
        'Synthetic suspended source account'
    ),

    -- ABC: Closed account for terminal lifecycle tests.
    (
        gen_random_uuid(),
        v_bank_id,
        'P5-SOURCE-ABC-005',
        'CUST-P5-ABC',
        v_product_id,
        'ABC Closed Account',
        '3471',
        'OTHER',
        'USD',
        'CLOSED',
        v_now,
        v_now,
        1,
        1,
        'Synthetic closed source account'
    ),

    -- XYZ: Same bank, different legal customer.
    -- Used to verify customer ownership isolation.
    (
        gen_random_uuid(),
        v_bank_id,
        'P5-SOURCE-XYZ-001',
        'CUST-P5-XYZ',
        v_product_id,
        'XYZ Business Operating',
        '8912',
        'OPERATING',
        'USD',
        'ACTIVE',
        v_now,
        v_now,
        1,
        1,
        'Synthetic development inventory'
    )

    -- Repeated execution must never overwrite existing
    -- account metadata, lifecycle status, version or epoch.
    ON CONFLICT (bank_id, source_account_ref)
    DO NOTHING;

    GET DIAGNOSTICS v_inserted_count = ROW_COUNT;

    RAISE NOTICE
        'New source inventory records inserted: %',
        v_inserted_count;

END $$;

COMMIT;

-- Display only nonrestricted inventory fields.
SELECT
    id,
    title,
    last_four,
    purpose,
    currency,
    status,
    version,
    epoch
FROM public.bank_account
WHERE bank_id = '836db601-7a93-4b7c-a75f-06afe9b6ec75'
  AND source_account_ref IN (
      'P5-SOURCE-ABC-001',
      'P5-SOURCE-ABC-002',
      'P5-SOURCE-ABC-003',
      'P5-SOURCE-ABC-004',
      'P5-SOURCE-ABC-005',
      'P5-SOURCE-XYZ-001'
  )
ORDER BY title;