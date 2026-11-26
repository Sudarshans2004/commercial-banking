-- US Commercial Banking Administration and Entitlement Management System
-- Release 1.0 | V2: Fixed role and permission catalog
-- Source: CB-ADM-SRS 1.0 section 3.3 (non-payment services and role ceilings),
-- FR-018/019, BR-018/019; Architecture Part III and Part IV section 4.3.
-- Reconstructed candidate for the approved V1 schema; original SQL companion unavailable.
-- Execute through Flyway as the migration principal, after V1, in its migration transaction.
-- No bank/customer fixtures, user role assignments, service mappings, entitlements,
-- login credentials, or ACH/Wire permissions are created by this migration.
-- UUIDs are fixed literal values (generated offline); reference codes are the business identifiers.
-- Do not use ON CONFLICT DO NOTHING: unexpected catalog data must fail visibly.

SET LOCAL search_path = pg_catalog, public;

-- 1. Fixed roles: one protected primary and three ordinary business roles.
INSERT INTO public.role (id, role_code, display_name, role_kind, version)
VALUES
    ('a816e98c-72f8-527a-baf7-4a921919f8bf', 'COMPANY_ADMIN', 'Company Admin', 'PRIMARY', 1),
    ('a0c31988-b59c-5332-8de4-03e904eef63f', 'TREASURY_MANAGER', 'Treasury Manager', 'BUSINESS', 1),
    ('2ccbf3ab-0662-59a2-bcb4-951698891771', 'ACCOUNTANT', 'Accountant', 'BUSINESS', 1),
    ('7d107c17-146d-5f8d-b84e-9f2256a2a172', 'READ_ONLY', 'Read-Only', 'BUSINESS', 1);

-- 2. Atomic permissions: seven account-scoped actions and eight company administrative capabilities.
INSERT INTO public.permission (id, permission_code, scope, version)
VALUES
    ('5bda590e-486c-5f9f-b95a-c4291ac27a13', 'BALANCE.VIEW', 'ACCOUNT', 1),
    ('ca3a5f00-93b0-5b34-b3e4-39b04ebe623e', 'STATEMENTS.VIEW', 'ACCOUNT', 1),
    ('93046851-a481-5466-a39e-793a79360db6', 'STATEMENTS.DOWNLOAD', 'ACCOUNT', 1),
    ('27165e9a-0af1-5bc4-9fa1-c413cd508f61', 'REPORTING.VIEW', 'ACCOUNT', 1),
    ('5432a3af-b82f-5eba-9cb0-1ba61d885f59', 'REPORTING.DOWNLOAD', 'ACCOUNT', 1),
    ('e9406865-330b-592d-8af3-bc9428817273', 'HISTORY.VIEW', 'ACCOUNT', 1),
    ('87600240-d58b-5847-b63c-bf49f471a575', 'ALERTS.VIEW', 'ACCOUNT', 1),
    ('4c18430b-d15a-55ba-a741-798f96f68a37', 'USER.MANAGE', 'COMPANY', 1),
    ('420c953c-5b30-5908-8d89-c71b5e6541c6', 'ROLE.ASSIGN', 'COMPANY', 1),
    ('785f804c-220e-566d-a1fe-34483f550738', 'ACCOUNT.ASSIGN', 'COMPANY', 1),
    ('da139da2-0c9a-57b8-95c0-41b4b5a30b6a', 'GRANT.MANAGE', 'COMPANY', 1),
    ('faed56fc-1479-5ba3-b8c0-b9b0d19df42e', 'LIMIT.MANAGE', 'COMPANY', 1),
    ('ae8e2699-48cb-56eb-9227-009c4c3d807e', 'REVIEW.MANAGE', 'COMPANY', 1),
    ('2b9b409c-0575-5a03-baea-cd4843c8fa32', 'AUDIT.VIEW', 'COMPANY', 1),
    ('6acbf1a3-15a8-5386-bad1-16e481a1486e', 'COMPANY.VIEW', 'COMPANY', 1);

-- 3. Exact role ceilings. Scalar lookups intentionally fail NOT NULL/FK constraints
-- if a referenced role or permission is missing. No wildcard or implicit grant.
INSERT INTO public.role_permission (id, role_id, permission_id, version)
SELECT seed.id::uuid,
       (SELECT r.id FROM public.role r WHERE r.role_code = seed.role_code),
       (SELECT p.id FROM public.permission p WHERE p.permission_code = seed.permission_code),
       1
FROM (VALUES
    ('3029f6cd-9f2a-59ea-a55a-2371db9e38e1', 'COMPANY_ADMIN', 'USER.MANAGE'),
    ('ae6a75ec-09a4-5bb1-a1dc-1ef345ca9ec6', 'COMPANY_ADMIN', 'ROLE.ASSIGN'),
    ('69e542d0-0a5f-5c79-a558-03cbb319d699', 'COMPANY_ADMIN', 'ACCOUNT.ASSIGN'),
    ('1cb76bab-1ecd-5497-a607-5776be0307d4', 'COMPANY_ADMIN', 'GRANT.MANAGE'),
    ('96feefd3-3868-540c-98ab-86eea517f3f3', 'COMPANY_ADMIN', 'LIMIT.MANAGE'),
    ('af2f0fe6-7993-575d-a407-301bbfb1335e', 'COMPANY_ADMIN', 'REVIEW.MANAGE'),
    ('0732f782-387e-57fe-a3f8-46ee85444da9', 'COMPANY_ADMIN', 'AUDIT.VIEW'),
    ('2de50030-d65e-579b-a943-a4d4df51e638', 'COMPANY_ADMIN', 'COMPANY.VIEW'),
    ('24a68392-4731-54bd-8035-b7978fd8f4af', 'TREASURY_MANAGER', 'BALANCE.VIEW'),
    ('f6921e03-3d2a-5069-8f27-cea2a93a1ed6', 'TREASURY_MANAGER', 'STATEMENTS.VIEW'),
    ('c48e985d-d375-5db6-ae2f-0612a3cc6ee6', 'TREASURY_MANAGER', 'STATEMENTS.DOWNLOAD'),
    ('1308fb36-33c3-5c41-b7d5-25af5e66482b', 'TREASURY_MANAGER', 'REPORTING.VIEW'),
    ('72b9d642-c2cc-5c17-97b9-1dcbeace98e3', 'TREASURY_MANAGER', 'REPORTING.DOWNLOAD'),
    ('35efdf6d-d753-5668-b27b-9d530086f3cc', 'TREASURY_MANAGER', 'HISTORY.VIEW'),
    ('ed5f98f2-2b1e-5c02-8aa6-09b42523d222', 'TREASURY_MANAGER', 'ALERTS.VIEW'),
    ('47f9cf8f-b87e-534a-8729-1080faef3c6b', 'ACCOUNTANT', 'BALANCE.VIEW'),
    ('1718e06f-f1ba-588e-afe3-41e19248f9de', 'ACCOUNTANT', 'STATEMENTS.VIEW'),
    ('7b89bced-78e0-5c9e-9eea-3b4ed9a438e8', 'ACCOUNTANT', 'STATEMENTS.DOWNLOAD'),
    ('cfd59c59-121b-5755-850c-589b073c42d6', 'ACCOUNTANT', 'REPORTING.VIEW'),
    ('3668c6d5-78ce-5891-81fc-ef7c59530b77', 'ACCOUNTANT', 'REPORTING.DOWNLOAD'),
    ('67530d73-eb34-5afa-bb63-5197b598c8b7', 'ACCOUNTANT', 'HISTORY.VIEW'),
    ('c5a55c3f-bdf7-5f24-b2d2-97b5c910a914', 'ACCOUNTANT', 'ALERTS.VIEW'),
    ('5d37989e-c63d-5805-b0cc-95a7f2b7e00d', 'READ_ONLY', 'BALANCE.VIEW'),
    ('f5708de1-3aad-5657-895f-7b101726169d', 'READ_ONLY', 'STATEMENTS.VIEW'),
    ('550d9900-9d4d-58ae-b565-b1ead4a51560', 'READ_ONLY', 'REPORTING.VIEW'),
    ('cbac5d6e-77d0-58c0-9ffa-c58a1e47f9e3', 'READ_ONLY', 'HISTORY.VIEW'),
    ('d143405e-77b8-5a48-a850-de204ac28a17', 'READ_ONLY', 'ALERTS.VIEW')
) AS seed(id, role_code, permission_code);

-- 4. Fail the migration if catalog shape or separation is not as expected.
-- Flyway's transaction rolls back these inserts on failure.
DO $verify$
BEGIN
    IF (SELECT count(*) FROM public.role) <> 4
       OR (SELECT count(*) FROM public.permission) <> 15
       OR (SELECT count(*) FROM public.role_permission) <> 27 THEN
        RAISE EXCEPTION 'V2 catalog count mismatch: expected 4 roles, 15 permissions, 27 mappings';
    END IF;

    IF (SELECT count(*) FROM public.permission WHERE scope = 'ACCOUNT') <> 7
       OR (SELECT count(*) FROM public.permission WHERE scope = 'COMPANY') <> 8 THEN
        RAISE EXCEPTION 'V2 permission scope mismatch';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.role r
        LEFT JOIN public.role_permission rp ON rp.role_id = r.id
        GROUP BY r.id, r.role_code
        HAVING count(rp.id) <> CASE r.role_code
            WHEN 'COMPANY_ADMIN' THEN 8
            WHEN 'TREASURY_MANAGER' THEN 7
            WHEN 'ACCOUNTANT' THEN 7
            WHEN 'READ_ONLY' THEN 5
            ELSE -1
        END
    ) THEN
        RAISE EXCEPTION 'V2 per-role mapping count mismatch';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM public.role_permission rp
        JOIN public.role r ON r.id = rp.role_id
        JOIN public.permission p ON p.id = rp.permission_id
        WHERE (r.role_kind = 'PRIMARY' AND p.scope <> 'COMPANY')
           OR (r.role_kind = 'BUSINESS' AND p.scope <> 'ACCOUNT')
           OR (r.role_code = 'READ_ONLY' AND p.permission_code NOT LIKE '%.VIEW')
    ) THEN
        RAISE EXCEPTION 'V2 prohibited primary/business or read-only permission mapping';
    END IF;

    IF EXISTS (SELECT 1 FROM public.role WHERE version <> 1)
       OR EXISTS (SELECT 1 FROM public.permission WHERE version <> 1)
       OR EXISTS (SELECT 1 FROM public.role_permission WHERE version <> 1) THEN
        RAISE EXCEPTION 'V2 catalog version mismatch: initial version must be 1';
    END IF;
END;
$verify$;

-- V1 grants banking_app SELECT only on these three catalogs; no new runtime privileges here.
-- Role ceilings are not user entitlements. Bank service/action provisioning and exact grants
-- are separate, authorized application workflows. Future catalog revisions require reviewed
-- forward-only migrations; never edit this file after persistent application.
