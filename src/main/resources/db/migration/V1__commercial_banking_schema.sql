-- US Commercial Banking Administration and Entitlement Management System
-- Release 1.0 | Shared initial Flyway migration | PostgreSQL
-- Basis: CB-ADM-SRS 1.0 Chapter 6; Architecture Part III; DATABASE_REFERENCE.md.
-- Reconstructed implementation candidate, not a copy of the unavailable original SQL companion.
-- 25 business tables; no payment execution or provider credential tables.
-- Run through Flyway in a transaction as the migration principal (banking_owner locally).
-- Prerequisites: empty application schema apart from Flyway metadata; banking_app role exists.
-- V2 is responsible for fixed role/permission seeds. No business fixture data in V1.

SET LOCAL search_path = pg_catalog, public;

DO $preflight$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'banking_app') THEN
        RAISE EXCEPTION 'Required runtime role banking_app is missing; run reviewed database bootstrap first';
    END IF;
END;
$preflight$;

CREATE EXTENSION IF NOT EXISTS btree_gist WITH SCHEMA public;

-- 01. Bank root (Developer 1)
CREATE TABLE public.bank (
    id uuid PRIMARY KEY,
    bank_code varchar(20) NOT NULL,
    legal_name varchar(140) NOT NULL,
    support_email varchar(254) NOT NULL,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    CONSTRAINT uq_bank_code UNIQUE (bank_code),
    CONSTRAINT ck_bank_code CHECK (btrim(bank_code) <> '' AND bank_code = upper(btrim(bank_code))),
    CONSTRAINT ck_bank_fields CHECK (btrim(legal_name) <> '' AND btrim(support_email) <> '' AND btrim(created_by) <> ''),
    CONSTRAINT ck_bank_version CHECK (version >= 1),
    CONSTRAINT ck_bank_times CHECK (updated_at >= created_at)
);

-- 02. Local trusted bank staff registry (Developer 1)
CREATE TABLE public.bank_admin (
    id uuid PRIMARY KEY,
    bank_id uuid NOT NULL REFERENCES public.bank(id),
    issuer varchar(200) NOT NULL,
    subject_ref varchar(160) NOT NULL,
    display_name varchar(100) NOT NULL,
    status varchar(16) NOT NULL,
    last_login_at timestamptz,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    CONSTRAINT uq_bank_admin_id_bank UNIQUE (id, bank_id),
    CONSTRAINT uq_bank_admin_identity UNIQUE (issuer, subject_ref),
    CONSTRAINT ck_bank_admin_status CHECK (status IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT ck_bank_admin_fields CHECK (btrim(issuer) <> '' AND btrim(subject_ref) <> '' AND btrim(display_name) <> ''),
    CONSTRAINT ck_bank_admin_version CHECK (version >= 1),
    CONSTRAINT ck_bank_admin_times CHECK (updated_at >= created_at)
);
CREATE INDEX ix_bank_admin_bank_status ON public.bank_admin (bank_id, status);

-- 03. Company digital tenant (Developer 1)
CREATE TABLE public.company (
    id uuid PRIMARY KEY,
    bank_id uuid NOT NULL REFERENCES public.bank(id),
    customer_ref varchar(80) NOT NULL,
    legal_name varchar(160) NOT NULL,
    dba_name varchar(160),
    tax_id_ref varchar(80),
    entity_type varchar(24) NOT NULL,
    contact_name varchar(100) NOT NULL,
    contact_email varchar(254) NOT NULL,
    contact_phone varchar(20),
    representative_ref varchar(80) NOT NULL,
    relationship_status varchar(16) NOT NULL,
    digital_status varchar(16) NOT NULL,
    activated_at timestamptz,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    epoch bigint NOT NULL DEFAULT 1,
    reason varchar(240),
    CONSTRAINT uq_company_id_bank UNIQUE (id, bank_id),
    CONSTRAINT uq_company_bank_customer UNIQUE (bank_id, customer_ref),
    CONSTRAINT ck_company_entity_type CHECK (entity_type IN ('LLC', 'CORPORATION', 'PARTNERSHIP', 'SOLE_PROPRIETOR')),
    CONSTRAINT ck_company_relationship_status CHECK (relationship_status IN ('APPROVED', 'ENDED')),
    CONSTRAINT ck_company_digital_status CHECK (digital_status IN ('PENDING', 'ACTIVE', 'SUSPENDED', 'DEACTIVATED', 'CLOSED')),
    CONSTRAINT ck_company_fields CHECK (
        btrim(customer_ref) <> '' AND btrim(legal_name) <> '' AND btrim(contact_name) <> ''
        AND btrim(contact_email) <> '' AND btrim(representative_ref) <> '' AND btrim(created_by) <> ''
        AND (dba_name IS NULL OR btrim(dba_name) <> '')
        AND (tax_id_ref IS NULL OR btrim(tax_id_ref) <> '')
    ),
    CONSTRAINT ck_company_phone CHECK (contact_phone IS NULL OR contact_phone ~ '^\+[1-9][0-9]{1,14}$'),
    CONSTRAINT ck_company_activation CHECK (
        (digital_status <> 'PENDING' OR activated_at IS NULL)
        AND (digital_status NOT IN ('ACTIVE', 'SUSPENDED') OR activated_at IS NOT NULL)
        AND (activated_at IS NULL OR activated_at >= created_at)
    ),
    CONSTRAINT ck_company_generation CHECK (version >= 1 AND epoch >= 1),
    CONSTRAINT ck_company_times CHECK (updated_at >= created_at),
    CONSTRAINT ck_company_reason CHECK (reason IS NULL OR char_length(btrim(reason)) >= 5)
);
CREATE INDEX ix_company_bank_status ON public.company (bank_id, digital_status, relationship_status);

-- 04. Company business and optional mailing address (Developer 1)
CREATE TABLE public.company_address (
    id uuid PRIMARY KEY,
    company_id uuid NOT NULL REFERENCES public.company(id),
    kind varchar(12) NOT NULL,
    street_1 varchar(120) NOT NULL,
    street_2 varchar(100),
    city varchar(80) NOT NULL,
    state_code char(2) NOT NULL,
    postal_code varchar(10) NOT NULL,
    country_code char(2) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    CONSTRAINT uq_company_address_kind UNIQUE (company_id, kind),
    CONSTRAINT ck_company_address_kind CHECK (kind IN ('BUSINESS', 'MAILING')),
    CONSTRAINT ck_company_address_fields CHECK (btrim(street_1) <> '' AND btrim(city) <> '' AND (street_2 IS NULL OR btrim(street_2) <> '')),
    CONSTRAINT ck_company_address_country CHECK (country_code = 'US'),
    CONSTRAINT ck_company_address_state CHECK (state_code IN (
        'AL','AK','AZ','AR','CA','CO','CT','DE','DC','FL','GA','HI','ID','IL','IN','IA','KS','KY','LA','ME','MD',
        'MA','MI','MN','MS','MO','MT','NE','NV','NH','NJ','NM','NY','NC','ND','OH','OK','OR','PA','RI','SC','SD',
        'TN','TX','UT','VT','VA','WA','WV','WI','WY'
    )),
    CONSTRAINT ck_company_address_zip CHECK (postal_code ~ '^[0-9]{5}(-[0-9]{4})?$'),
    CONSTRAINT ck_company_address_version CHECK (version >= 1),
    CONSTRAINT ck_company_address_times CHECK (updated_at >= created_at)
);
-- Exactly one BUSINESS address must be created with its company in the application transaction.

-- 05. Bank-owned deposit product catalog (Developer 1)
CREATE TABLE public.account_type (
    id uuid PRIMARY KEY,
    bank_id uuid NOT NULL REFERENCES public.bank(id),
    product_code varchar(32) NOT NULL,
    family varchar(12) NOT NULL,
    display_name varchar(90) NOT NULL,
    interest_bearing boolean NOT NULL,
    status varchar(12) NOT NULL,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    CONSTRAINT uq_account_type_id_bank UNIQUE (id, bank_id),
    CONSTRAINT uq_account_type_code UNIQUE (bank_id, product_code),
    CONSTRAINT ck_account_type_family CHECK (family IN ('DDA', 'SAVINGS', 'MMDA')),
    CONSTRAINT ck_account_type_status CHECK (status IN ('ACTIVE', 'RETIRED')),
    CONSTRAINT ck_account_type_fields CHECK (btrim(product_code) <> '' AND btrim(display_name) <> '' AND btrim(created_by) <> ''),
    CONSTRAINT ck_account_type_version CHECK (version >= 1),
    CONSTRAINT ck_account_type_times CHECK (updated_at >= created_at)
);
CREATE UNIQUE INDEX uq_account_type_display_name ON public.account_type (bank_id, lower(btrim(display_name)));
CREATE INDEX ix_account_type_bank_status ON public.account_type (bank_id, status);

-- 06. Existing simulated source inventory; not an account opening workflow (Developer 1)
CREATE TABLE public.bank_account (
    id uuid PRIMARY KEY,
    bank_id uuid NOT NULL REFERENCES public.bank(id),
    source_account_ref varchar(90) NOT NULL,
    owner_customer_ref varchar(80) NOT NULL,
    account_type_id uuid NOT NULL,
    title varchar(100) NOT NULL,
    last_four char(4) NOT NULL,
    purpose varchar(12) NOT NULL,
    currency char(3) NOT NULL,
    status varchar(12) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    epoch bigint NOT NULL DEFAULT 1,
    reason varchar(240),
    CONSTRAINT uq_bank_account_id_bank UNIQUE (id, bank_id),
    CONSTRAINT uq_bank_account_source UNIQUE (bank_id, source_account_ref),
    CONSTRAINT fk_bank_account_product FOREIGN KEY (account_type_id, bank_id) REFERENCES public.account_type(id, bank_id),
    CONSTRAINT ck_bank_account_purpose CHECK (purpose IN ('OPERATING', 'PAYROLL', 'RESERVE', 'OTHER')),
    CONSTRAINT ck_bank_account_status CHECK (status IN ('ACTIVE', 'SUSPENDED', 'CLOSED')),
    CONSTRAINT ck_bank_account_currency CHECK (currency = 'USD'),
    CONSTRAINT ck_bank_account_last_four CHECK (last_four ~ '^[0-9]{4}$'),
    CONSTRAINT ck_bank_account_fields CHECK (btrim(source_account_ref) <> '' AND btrim(owner_customer_ref) <> '' AND btrim(title) <> ''),
    CONSTRAINT ck_bank_account_generation CHECK (version >= 1 AND epoch >= 1),
    CONSTRAINT ck_bank_account_times CHECK (updated_at >= created_at),
    CONSTRAINT ck_bank_account_reason CHECK (reason IS NULL OR char_length(btrim(reason)) >= 5)
);
CREATE INDEX ix_bank_account_owner ON public.bank_account (bank_id, owner_customer_ref);
CREATE INDEX ix_bank_account_type_status ON public.bank_account (account_type_id, status);

-- 07. Historical digital account associations (Developer 1)
CREATE TABLE public.company_account_link (
    id uuid PRIMARY KEY,
    bank_id uuid NOT NULL,
    company_id uuid NOT NULL,
    account_id uuid NOT NULL,
    status varchar(8) NOT NULL,
    ended_at timestamptz,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    reason varchar(240),
    CONSTRAINT uq_company_link_id_company UNIQUE (id, company_id),
    CONSTRAINT uq_company_link_id_bank UNIQUE (id, bank_id),
    CONSTRAINT fk_company_link_company FOREIGN KEY (company_id, bank_id) REFERENCES public.company(id, bank_id),
    CONSTRAINT fk_company_link_account FOREIGN KEY (account_id, bank_id) REFERENCES public.bank_account(id, bank_id),
    -- All-zero UUID is reserved for the NULL-link scope of interval exclusion keys below.
    CONSTRAINT ck_company_link_nonzero_id CHECK (id <> '00000000-0000-0000-0000-000000000000'::uuid),
    CONSTRAINT ck_company_link_status CHECK (status IN ('LINKED', 'ENDED')),
    CONSTRAINT ck_company_link_ended CHECK ((status = 'ENDED') = (ended_at IS NOT NULL) AND (ended_at IS NULL OR ended_at >= created_at)),
    CONSTRAINT ck_company_link_actor CHECK (btrim(created_by) <> ''),
    CONSTRAINT ck_company_link_version CHECK (version >= 1),
    CONSTRAINT ck_company_link_times CHECK (updated_at >= created_at),
    CONSTRAINT ck_company_link_reason CHECK (reason IS NULL OR char_length(btrim(reason)) >= 5)
);
CREATE UNIQUE INDEX uq_company_account_link_one_live_account ON public.company_account_link (account_id) WHERE status = 'LINKED';
CREATE INDEX ix_company_link_company_status ON public.company_account_link (company_id, status);
CREATE INDEX ix_company_link_account_history ON public.company_account_link (account_id);
-- Source owner/customer equality and link eligibility are transactional policies.

-- 08. Bank-owned information service catalog (Developer 1)
CREATE TABLE public.bank_service (
    id uuid PRIMARY KEY,
    bank_id uuid NOT NULL REFERENCES public.bank(id),
    service_code varchar(32) NOT NULL,
    display_name varchar(90) NOT NULL,
    scope varchar(10) NOT NULL,
    status varchar(8) NOT NULL,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    epoch bigint NOT NULL DEFAULT 1,
    CONSTRAINT uq_bank_service_id_bank UNIQUE (id, bank_id),
    CONSTRAINT uq_bank_service_code UNIQUE (bank_id, service_code),
    CONSTRAINT ck_bank_service_scope CHECK (scope IN ('ACCOUNT', 'COMPANY')),
    CONSTRAINT ck_bank_service_status CHECK (status IN ('ACTIVE', 'RETIRED')),
    CONSTRAINT ck_bank_service_fields CHECK (btrim(service_code) <> '' AND btrim(display_name) <> '' AND btrim(created_by) <> ''),
    CONSTRAINT ck_bank_service_generation CHECK (version >= 1 AND epoch >= 1),
    CONSTRAINT ck_bank_service_times CHECK (updated_at >= created_at)
);
CREATE INDEX ix_bank_service_bank_status ON public.bank_service (bank_id, status);
-- Approved service codes/action sets are enforced by the service-catalog policy.
-- COMPANY scope is reserved for the documented extension/test path, not a launch service.

-- 09. Explicit product/service compatibility (Developer 1)
CREATE TABLE public.product_service (
    id uuid PRIMARY KEY,
    bank_id uuid NOT NULL,
    account_type_id uuid NOT NULL,
    service_id uuid NOT NULL,
    supported boolean NOT NULL,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    CONSTRAINT fk_product_service_product FOREIGN KEY (account_type_id, bank_id) REFERENCES public.account_type(id, bank_id),
    CONSTRAINT fk_product_service_service FOREIGN KEY (service_id, bank_id) REFERENCES public.bank_service(id, bank_id),
    CONSTRAINT uq_product_service_pair UNIQUE (account_type_id, service_id),
    CONSTRAINT ck_product_service_actor CHECK (btrim(created_by) <> ''),
    CONSTRAINT ck_product_service_version CHECK (version >= 1),
    CONSTRAINT ck_product_service_times CHECK (updated_at >= created_at)
);
CREATE INDEX ix_product_service_service_supported ON public.product_service (service_id, supported);

-- 10. Bank-controlled company service provisioning (Developer 1)
CREATE TABLE public.company_service (
    id uuid PRIMARY KEY,
    bank_id uuid NOT NULL,
    company_id uuid NOT NULL,
    service_id uuid NOT NULL,
    status varchar(10) NOT NULL,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    epoch bigint NOT NULL DEFAULT 1,
    reason varchar(240),
    CONSTRAINT uq_company_service_id_company UNIQUE (id, company_id),
    CONSTRAINT uq_company_service_pair UNIQUE (company_id, service_id),
    CONSTRAINT fk_company_service_company FOREIGN KEY (company_id, bank_id) REFERENCES public.company(id, bank_id),
    CONSTRAINT fk_company_service_service FOREIGN KEY (service_id, bank_id) REFERENCES public.bank_service(id, bank_id),
    CONSTRAINT ck_company_service_status CHECK (status IN ('ENABLED', 'SUSPENDED')),
    CONSTRAINT ck_company_service_actor CHECK (btrim(created_by) <> ''),
    CONSTRAINT ck_company_service_generation CHECK (version >= 1 AND epoch >= 1),
    CONSTRAINT ck_company_service_times CHECK (updated_at >= created_at),
    CONSTRAINT ck_company_service_reason CHECK (reason IS NULL OR char_length(btrim(reason)) >= 5)
);
CREATE INDEX ix_company_service_company_status ON public.company_service (company_id, status);
CREATE INDEX ix_company_service_service ON public.company_service (service_id);

-- 11. Exact linked-account applicability of a company service (Developer 1)
CREATE TABLE public.account_eligibility (
    id uuid PRIMARY KEY,
    company_id uuid NOT NULL,
    link_id uuid NOT NULL,
    company_service_id uuid NOT NULL,
    status varchar(12) NOT NULL,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    epoch bigint NOT NULL DEFAULT 1,
    reason varchar(240),
    CONSTRAINT uq_eligibility_id_company UNIQUE (id, company_id),
    CONSTRAINT uq_eligibility_id_company_service UNIQUE (id, company_id, company_service_id),
    CONSTRAINT uq_eligibility_pair UNIQUE (link_id, company_service_id),
    CONSTRAINT fk_eligibility_link FOREIGN KEY (link_id, company_id) REFERENCES public.company_account_link(id, company_id),
    CONSTRAINT fk_eligibility_service FOREIGN KEY (company_service_id, company_id) REFERENCES public.company_service(id, company_id),
    CONSTRAINT ck_eligibility_status CHECK (status IN ('ELIGIBLE', 'INELIGIBLE')),
    CONSTRAINT ck_eligibility_actor CHECK (btrim(created_by) <> ''),
    CONSTRAINT ck_eligibility_generation CHECK (version >= 1 AND epoch >= 1),
    CONSTRAINT ck_eligibility_times CHECK (updated_at >= created_at),
    CONSTRAINT ck_eligibility_reason CHECK (reason IS NULL OR char_length(btrim(reason)) >= 5)
);
CREATE INDEX ix_eligibility_service_status ON public.account_eligibility (company_service_id, status);

-- 12. Fixed role catalog (Developer 2; seed in V2)
CREATE TABLE public.role (
    id uuid PRIMARY KEY,
    role_code varchar(32) NOT NULL,
    display_name varchar(70) NOT NULL,
    role_kind varchar(8) NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    CONSTRAINT uq_role_code UNIQUE (role_code),
    CONSTRAINT uq_role_id_kind UNIQUE (id, role_kind),
    CONSTRAINT ck_role_kind CHECK (role_kind IN ('PRIMARY', 'BUSINESS')),
    CONSTRAINT ck_role_code_kind CHECK (
        (role_code = 'COMPANY_ADMIN' AND role_kind = 'PRIMARY')
        OR (role_code IN ('TREASURY_MANAGER', 'ACCOUNTANT', 'READ_ONLY') AND role_kind = 'BUSINESS')
    ),
    CONSTRAINT ck_role_name CHECK (btrim(display_name) <> ''),
    CONSTRAINT ck_role_version CHECK (version >= 1)
);

-- 13. Fixed atomic permission catalog (Developer 2; seed in V2)
CREATE TABLE public.permission (
    id uuid PRIMARY KEY,
    permission_code varchar(64) NOT NULL,
    scope varchar(8) NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    CONSTRAINT uq_permission_code UNIQUE (permission_code),
    CONSTRAINT ck_permission_scope CHECK (scope IN ('ACCOUNT', 'COMPANY', 'BANK')),
    CONSTRAINT ck_permission_code CHECK (btrim(permission_code) <> '' AND position('*' in permission_code) = 0),
    CONSTRAINT ck_permission_version CHECK (version >= 1)
);

-- 14. Fixed role/action ceilings (Developer 2; seed in V2)
CREATE TABLE public.role_permission (
    id uuid PRIMARY KEY,
    role_id uuid NOT NULL REFERENCES public.role(id),
    permission_id uuid NOT NULL REFERENCES public.permission(id),
    version bigint NOT NULL DEFAULT 1,
    CONSTRAINT uq_role_permission_pair UNIQUE (role_id, permission_id),
    CONSTRAINT ck_role_permission_version CHECK (version >= 1)
);
CREATE INDEX ix_role_permission_permission ON public.role_permission (permission_id);

-- 15. Bank-approved service/action mapping (Developer 1)
CREATE TABLE public.service_permission (
    id uuid PRIMARY KEY,
    bank_id uuid NOT NULL,
    service_id uuid NOT NULL,
    permission_id uuid NOT NULL REFERENCES public.permission(id),
    version bigint NOT NULL DEFAULT 1,
    CONSTRAINT fk_service_permission_service FOREIGN KEY (service_id, bank_id) REFERENCES public.bank_service(id, bank_id),
    CONSTRAINT uq_service_permission_pair UNIQUE (service_id, permission_id),
    CONSTRAINT ck_service_permission_version CHECK (version >= 1)
);
CREATE INDEX ix_service_permission_permission ON public.service_permission (permission_id);
-- Service/permission scope and action-set compatibility are transactional policy checks.

-- 16. Local company membership (Developer 2)
CREATE TABLE public.company_user (
    id uuid PRIMARY KEY,
    company_id uuid NOT NULL REFERENCES public.company(id),
    first_name varchar(70) NOT NULL,
    last_name varchar(70) NOT NULL,
    username varchar(64) COLLATE "C" NOT NULL,
    email varchar(254) NOT NULL,
    phone varchar(20),
    identity_issuer varchar(200),
    subject_ref varchar(160),
    mfa_status varchar(16) NOT NULL,
    status varchar(12) NOT NULL,
    last_login_at timestamptz,
    activated_at timestamptz,
    deactivated_at timestamptz,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    epoch bigint NOT NULL DEFAULT 1,
    reason varchar(240),
    CONSTRAINT uq_company_user_id_company UNIQUE (id, company_id),
    CONSTRAINT ck_company_user_name CHECK (btrim(first_name) <> '' AND btrim(last_name) <> ''),
    CONSTRAINT ck_company_user_username CHECK (username ~ '^[A-Za-z0-9._-]{3,64}$'),
    CONSTRAINT ck_company_user_email_actor CHECK (btrim(email) <> '' AND btrim(created_by) <> ''),
    CONSTRAINT ck_company_user_phone CHECK (phone IS NULL OR phone ~ '^\+[1-9][0-9]{1,14}$'),
    CONSTRAINT ck_company_user_status CHECK (status IN ('INVITED', 'ACTIVE', 'SUSPENDED', 'DEACTIVATED')),
    CONSTRAINT ck_company_user_mfa CHECK (mfa_status IN ('PENDING', 'ENROLLED', 'RESET_REQUIRED')),
    CONSTRAINT ck_company_user_identity_pair CHECK (
        (identity_issuer IS NULL AND subject_ref IS NULL)
        OR (identity_issuer IS NOT NULL AND subject_ref IS NOT NULL AND btrim(identity_issuer) <> '' AND btrim(subject_ref) <> '')
    ),
    CONSTRAINT ck_company_user_invited CHECK (status <> 'INVITED' OR (identity_issuer IS NULL AND activated_at IS NULL AND mfa_status = 'PENDING')),
    CONSTRAINT ck_company_user_activation CHECK (
        (status NOT IN ('ACTIVE', 'SUSPENDED') OR (activated_at IS NOT NULL AND identity_issuer IS NOT NULL))
        AND (activated_at IS NULL OR (activated_at >= created_at AND identity_issuer IS NOT NULL))
    ),
    CONSTRAINT ck_company_user_deactivation CHECK (
        (status = 'DEACTIVATED') = (deactivated_at IS NOT NULL)
        AND (deactivated_at IS NULL OR deactivated_at >= created_at)
        AND (deactivated_at IS NULL OR activated_at IS NULL OR deactivated_at >= activated_at)
    ),
    CONSTRAINT ck_company_user_generation CHECK (version >= 1 AND epoch >= 1),
    CONSTRAINT ck_company_user_times CHECK (updated_at >= created_at),
    CONSTRAINT ck_company_user_reason CHECK (reason IS NULL OR char_length(btrim(reason)) >= 5)
);
-- C collation gives deterministic ASCII case folding for the permitted username alphabet.
CREATE UNIQUE INDEX uq_company_user_username_ci ON public.company_user (company_id, lower(username));
CREATE UNIQUE INDEX uq_company_user_identity ON public.company_user (identity_issuer, subject_ref) WHERE identity_issuer IS NOT NULL;
CREATE INDEX ix_company_user_company_status ON public.company_user (company_id, status);
CREATE INDEX ix_company_user_company_created ON public.company_user (company_id, created_at, id);

-- 17. One-use digest-only invitation (Developer 2)
CREATE TABLE public.invitation (
    id uuid PRIMARY KEY,
    company_id uuid NOT NULL,
    user_id uuid NOT NULL,
    token_digest bytea NOT NULL,
    expires_at timestamptz NOT NULL,
    status varchar(10) NOT NULL,
    used_at timestamptz,
    delivery_state varchar(8) NOT NULL,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    CONSTRAINT fk_invitation_user FOREIGN KEY (user_id, company_id) REFERENCES public.company_user(id, company_id),
    CONSTRAINT uq_invitation_digest UNIQUE (token_digest),
    CONSTRAINT ck_invitation_digest CHECK (octet_length(token_digest) = 32),
    CONSTRAINT ck_invitation_status CHECK (status IN ('ISSUED', 'CONSUMED', 'REVOKED')),
    CONSTRAINT ck_invitation_delivery CHECK (delivery_state IN ('PENDING', 'SENT', 'FAILED')),
    CONSTRAINT ck_invitation_expiry CHECK (expires_at = created_at + interval '24 hours'),
    CONSTRAINT ck_invitation_consumed CHECK (
        (status = 'CONSUMED') = (used_at IS NOT NULL)
        AND (used_at IS NULL OR (used_at >= created_at AND used_at < expires_at))
    ),
    CONSTRAINT ck_invitation_actor CHECK (btrim(created_by) <> ''),
    CONSTRAINT ck_invitation_version CHECK (version >= 1)
);
CREATE UNIQUE INDEX uq_invitation_one_issued ON public.invitation (user_id) WHERE status = 'ISSUED';
CREATE INDEX ix_invitation_expiry_status ON public.invitation (expires_at, status);
CREATE INDEX ix_invitation_user_history ON public.invitation (company_id, user_id, created_at);
-- No time-dependent CHECK/partial index: expiry is evaluated at redemption.
-- Secure durable delivery and enrollment context are application/provider concerns, not new V1 tables.

-- 18. Historical protected primary / ordinary role bindings (Developer 2)
CREATE TABLE public.user_role (
    id uuid PRIMARY KEY,
    company_id uuid NOT NULL,
    user_id uuid NOT NULL,
    role_id uuid NOT NULL,
    binding_kind varchar(8) NOT NULL,
    appointment_ref varchar(80),
    status varchar(8) NOT NULL,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    reason varchar(240),
    CONSTRAINT uq_user_role_id_user_company UNIQUE (id, user_id, company_id),
    CONSTRAINT fk_user_role_user FOREIGN KEY (user_id, company_id) REFERENCES public.company_user(id, company_id),
    CONSTRAINT fk_user_role_kind FOREIGN KEY (role_id, binding_kind) REFERENCES public.role(id, role_kind),
    CONSTRAINT ck_user_role_status CHECK (status IN ('CURRENT', 'ENDED')),
    CONSTRAINT ck_user_role_appointment CHECK (
        (binding_kind = 'PRIMARY' AND appointment_ref IS NOT NULL AND btrim(appointment_ref) <> '')
        OR (binding_kind = 'BUSINESS' AND appointment_ref IS NULL)
    ),
    CONSTRAINT ck_user_role_actor CHECK (btrim(created_by) <> ''),
    CONSTRAINT ck_user_role_version CHECK (version >= 1),
    CONSTRAINT ck_user_role_times CHECK (updated_at >= created_at),
    CONSTRAINT ck_user_role_reason CHECK (reason IS NULL OR char_length(btrim(reason)) >= 5)
);
CREATE UNIQUE INDEX uq_user_role_one_current_binding ON public.user_role (user_id) WHERE status = 'CURRENT';
CREATE UNIQUE INDEX uq_user_role_one_primary_per_company ON public.user_role (company_id) WHERE status = 'CURRENT' AND binding_kind = 'PRIMARY';
CREATE INDEX ix_user_role_company_status ON public.user_role (company_id, status, binding_kind);
CREATE INDEX ix_user_role_user_history ON public.user_role (company_id, user_id);
-- Exactly one protected primary for an active company is enforced by transactional company policy.

-- 19. Explicit account assignment with review generations (Developer 2)
CREATE TABLE public.user_account_access (
    id uuid PRIMARY KEY,
    company_id uuid NOT NULL,
    user_id uuid NOT NULL,
    link_id uuid NOT NULL,
    status varchar(8) NOT NULL,
    review_company_epoch bigint NOT NULL,
    review_user_epoch bigint NOT NULL,
    review_account_epoch bigint NOT NULL,
    reviewed_by varchar(160) NOT NULL,
    reviewed_at timestamptz NOT NULL,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    reason varchar(240),
    CONSTRAINT uq_assignment_id_user_company UNIQUE (id, user_id, company_id),
    CONSTRAINT uq_assignment_id_user_company_link UNIQUE (id, user_id, company_id, link_id),
    CONSTRAINT fk_assignment_user FOREIGN KEY (user_id, company_id) REFERENCES public.company_user(id, company_id),
    CONSTRAINT fk_assignment_link FOREIGN KEY (link_id, company_id) REFERENCES public.company_account_link(id, company_id),
    CONSTRAINT ck_assignment_status CHECK (status IN ('GRANTED', 'REVOKED')),
    CONSTRAINT ck_assignment_generation CHECK (version >= 1 AND review_company_epoch >= 1 AND review_user_epoch >= 1 AND review_account_epoch >= 1),
    CONSTRAINT ck_assignment_actors CHECK (btrim(created_by) <> '' AND btrim(reviewed_by) <> ''),
    CONSTRAINT ck_assignment_times CHECK (updated_at >= created_at AND reviewed_at >= created_at AND reviewed_at <= updated_at),
    CONSTRAINT ck_assignment_reason CHECK (reason IS NULL OR char_length(btrim(reason)) >= 5)
);
CREATE UNIQUE INDEX uq_user_account_access_one_live_pair ON public.user_account_access (user_id, link_id) WHERE status = 'GRANTED';
CREATE INDEX ix_assignment_company_user_status ON public.user_account_access (company_id, user_id, status);
CREATE INDEX ix_assignment_company_link ON public.user_account_access (company_id, link_id);

-- 20. Exact user/service/action grant (Developer 2)
CREATE TABLE public.user_service_permission (
    id uuid PRIMARY KEY,
    company_id uuid NOT NULL,
    user_id uuid NOT NULL,
    company_service_id uuid NOT NULL,
    assignment_id uuid,
    permission_id uuid NOT NULL REFERENCES public.permission(id),
    status varchar(8) NOT NULL,
    review_company_epoch bigint NOT NULL,
    review_user_epoch bigint NOT NULL,
    review_company_service_epoch bigint NOT NULL,
    review_bank_service_epoch bigint NOT NULL,
    review_role_binding_id uuid NOT NULL,
    review_eligibility_id uuid,
    review_eligibility_epoch bigint,
    review_source_account_epoch bigint,
    reviewed_by varchar(160) NOT NULL,
    reviewed_at timestamptz NOT NULL,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    reason varchar(240),
    CONSTRAINT fk_user_grant_user FOREIGN KEY (user_id, company_id) REFERENCES public.company_user(id, company_id),
    CONSTRAINT fk_user_grant_service FOREIGN KEY (company_service_id, company_id) REFERENCES public.company_service(id, company_id),
    CONSTRAINT fk_user_grant_assignment FOREIGN KEY (assignment_id, user_id, company_id) REFERENCES public.user_account_access(id, user_id, company_id),
    CONSTRAINT fk_user_grant_role FOREIGN KEY (review_role_binding_id, user_id, company_id) REFERENCES public.user_role(id, user_id, company_id),
    CONSTRAINT fk_user_grant_eligibility FOREIGN KEY (review_eligibility_id, company_id, company_service_id) REFERENCES public.account_eligibility(id, company_id, company_service_id),
    CONSTRAINT ck_user_grant_status CHECK (status IN ('GRANTED', 'REVOKED')),
    CONSTRAINT ck_user_grant_scope_tuple CHECK (
        (assignment_id IS NULL AND review_eligibility_id IS NULL AND review_eligibility_epoch IS NULL AND review_source_account_epoch IS NULL)
        OR (assignment_id IS NOT NULL AND review_eligibility_id IS NOT NULL AND review_eligibility_epoch IS NOT NULL AND review_source_account_epoch IS NOT NULL)
    ),
    CONSTRAINT ck_user_grant_generation CHECK (
        version >= 1 AND review_company_epoch >= 1 AND review_user_epoch >= 1
        AND review_company_service_epoch >= 1 AND review_bank_service_epoch >= 1
        AND (review_eligibility_epoch IS NULL OR review_eligibility_epoch >= 1)
        AND (review_source_account_epoch IS NULL OR review_source_account_epoch >= 1)
    ),
    CONSTRAINT ck_user_grant_actors CHECK (btrim(created_by) <> '' AND btrim(reviewed_by) <> ''),
    CONSTRAINT ck_user_grant_times CHECK (updated_at >= created_at AND reviewed_at >= created_at AND reviewed_at <= updated_at),
    CONSTRAINT ck_user_grant_reason CHECK (reason IS NULL OR char_length(btrim(reason)) >= 5)
);
CREATE UNIQUE INDEX uq_user_grant_live_account ON public.user_service_permission (user_id, company_service_id, permission_id, assignment_id) WHERE status = 'GRANTED' AND assignment_id IS NOT NULL;
CREATE UNIQUE INDEX uq_user_grant_live_company ON public.user_service_permission (user_id, company_service_id, permission_id) WHERE status = 'GRANTED' AND assignment_id IS NULL;
CREATE INDEX ix_user_grant_effective ON public.user_service_permission (company_id, user_id, company_service_id, status);
CREATE INDEX ix_user_grant_company_permission ON public.user_service_permission (company_id, permission_id, status);
CREATE INDEX ix_user_grant_assignment ON public.user_service_permission (assignment_id) WHERE assignment_id IS NOT NULL;
-- Authoritative service scope, role/action ceilings, exact eligibility/link equality, current parent
-- statuses, compatibility and current review epochs must be checked transactionally and at use time.

-- 21. Verified delegated authority, not a user's configured limit (Developer 1)
CREATE TABLE public.admin_delegation (
    id uuid PRIMARY KEY,
    company_id uuid NOT NULL,
    admin_user_id uuid NOT NULL,
    evidence_ref varchar(80) NOT NULL,
    kind varchar(20) NOT NULL,
    link_id uuid,
    currency char(3) NOT NULL,
    ceiling numeric(18,2) NOT NULL,
    valid_from timestamptz NOT NULL,
    valid_to timestamptz,
    status varchar(10) NOT NULL,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    -- Technical key to enforce non-overlap for both NULL and non-NULL link scope.
    scope_link_key uuid GENERATED ALWAYS AS (coalesce(link_id, '00000000-0000-0000-0000-000000000000'::uuid)) STORED,
    CONSTRAINT uq_delegation_id_company UNIQUE (id, company_id),
    CONSTRAINT fk_delegation_holder FOREIGN KEY (admin_user_id, company_id) REFERENCES public.company_user(id, company_id),
    CONSTRAINT fk_delegation_link FOREIGN KEY (link_id, company_id) REFERENCES public.company_account_link(id, company_id),
    CONSTRAINT ck_delegation_kind CHECK (kind IN ('PER_TRANSACTION', 'DAILY')),
    CONSTRAINT ck_delegation_currency CHECK (currency = 'USD'),
    CONSTRAINT ck_delegation_ceiling CHECK (ceiling > 0 AND ceiling <= 9999999999999999.99),
    CONSTRAINT ck_delegation_interval CHECK (isfinite(valid_from) AND (valid_to IS NULL OR (isfinite(valid_to) AND valid_to > valid_from))),
    CONSTRAINT ck_delegation_status CHECK (status IN ('ACTIVE', 'WITHDRAWN')),
    CONSTRAINT ck_delegation_fields CHECK (btrim(evidence_ref) <> '' AND btrim(created_by) <> ''),
    CONSTRAINT ck_delegation_version CHECK (version >= 1),
    CONSTRAINT ex_delegation_active_overlap EXCLUDE USING gist (
        company_id WITH =,
        admin_user_id WITH =,
        kind WITH =,
        currency WITH =,
        scope_link_key WITH =,
        (tstzrange(valid_from, valid_to, '[)')) WITH &&
    ) WHERE (status = 'ACTIVE')
);
CREATE INDEX ix_delegation_holder_status ON public.admin_delegation (company_id, admin_user_id, status);

-- 22. Company-managed user monetary-limit revision (Developer 2; no payment execution)
CREATE TABLE public.user_transaction_limit (
    id uuid PRIMARY KEY,
    policy_key uuid NOT NULL,
    company_id uuid NOT NULL,
    user_id uuid NOT NULL,
    link_id uuid,
    kind varchar(20) NOT NULL,
    currency char(3) NOT NULL,
    amount numeric(18,2) NOT NULL,
    valid_from timestamptz NOT NULL,
    valid_to timestamptz,
    status varchar(8) NOT NULL,
    delegation_id uuid NOT NULL,
    review_company_epoch bigint NOT NULL,
    review_user_epoch bigint NOT NULL,
    review_delegation_version bigint NOT NULL,
    review_assignment_id uuid,
    review_source_account_epoch bigint,
    reviewed_by varchar(160) NOT NULL,
    reviewed_at timestamptz NOT NULL,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    reason varchar(240),
    scope_link_key uuid GENERATED ALWAYS AS (coalesce(link_id, '00000000-0000-0000-0000-000000000000'::uuid)) STORED,
    CONSTRAINT fk_limit_user FOREIGN KEY (user_id, company_id) REFERENCES public.company_user(id, company_id),
    CONSTRAINT fk_limit_link FOREIGN KEY (link_id, company_id) REFERENCES public.company_account_link(id, company_id),
    CONSTRAINT fk_limit_delegation FOREIGN KEY (delegation_id, company_id) REFERENCES public.admin_delegation(id, company_id),
    CONSTRAINT fk_limit_review_assignment FOREIGN KEY (review_assignment_id, user_id, company_id, link_id) REFERENCES public.user_account_access(id, user_id, company_id, link_id),
    CONSTRAINT ck_limit_kind CHECK (kind IN ('PER_TRANSACTION', 'DAILY')),
    CONSTRAINT ck_limit_currency CHECK (currency = 'USD'),
    CONSTRAINT ck_limit_amount CHECK (amount > 0 AND amount <= 9999999999999999.99),
    CONSTRAINT ck_limit_interval CHECK (isfinite(valid_from) AND (valid_to IS NULL OR (isfinite(valid_to) AND valid_to > valid_from))),
    CONSTRAINT ck_limit_status CHECK (status IN ('ENABLED', 'DISABLED')),
    CONSTRAINT ck_limit_scope_tuple CHECK (
        (link_id IS NULL AND review_assignment_id IS NULL AND review_source_account_epoch IS NULL)
        OR (link_id IS NOT NULL AND review_assignment_id IS NOT NULL AND review_source_account_epoch IS NOT NULL)
    ),
    CONSTRAINT ck_limit_generation CHECK (
        version >= 1 AND review_company_epoch >= 1 AND review_user_epoch >= 1 AND review_delegation_version >= 1
        AND (review_source_account_epoch IS NULL OR review_source_account_epoch >= 1)
    ),
    CONSTRAINT ck_limit_actors CHECK (btrim(created_by) <> '' AND btrim(reviewed_by) <> ''),
    CONSTRAINT ck_limit_times CHECK (updated_at >= created_at AND reviewed_at >= created_at AND reviewed_at <= updated_at),
    CONSTRAINT ck_limit_reason CHECK (reason IS NULL OR char_length(btrim(reason)) >= 5),
    CONSTRAINT ex_limit_enabled_overlap EXCLUDE USING gist (
        company_id WITH =,
        user_id WITH =,
        kind WITH =,
        currency WITH =,
        scope_link_key WITH =,
        (tstzrange(valid_from, valid_to, '[)')) WITH &&
    ) WHERE (status = 'ENABLED')
);
CREATE INDEX ix_limit_effective ON public.user_transaction_limit (company_id, user_id, kind, currency, status, valid_from);
CREATE INDEX ix_limit_policy_history ON public.user_transaction_limit (policy_key, valid_from, id);
CREATE INDEX ix_limit_delegation ON public.user_transaction_limit (delegation_id);
-- Validate decimal scale before DB coercion; check mandate ceiling and full interval coverage,
-- default-versus-link tightening, current primary, no self-limit, policy_key tuple consistency,
-- and fresh review generations in locked application transactions.

-- 23. Bank-controlled protected administrator succession (Developer 1)
CREATE TABLE public.admin_transfer (
    id uuid PRIMARY KEY,
    bank_id uuid NOT NULL,
    company_id uuid NOT NULL,
    from_user_id uuid NOT NULL,
    to_user_id uuid NOT NULL,
    evidence_ref varchar(80) NOT NULL,
    approver_id uuid,
    status varchar(10) NOT NULL,
    created_by varchar(160) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    reason varchar(240),
    CONSTRAINT fk_transfer_company FOREIGN KEY (company_id, bank_id) REFERENCES public.company(id, bank_id),
    CONSTRAINT fk_transfer_from FOREIGN KEY (from_user_id, company_id) REFERENCES public.company_user(id, company_id),
    CONSTRAINT fk_transfer_to FOREIGN KEY (to_user_id, company_id) REFERENCES public.company_user(id, company_id),
    CONSTRAINT fk_transfer_approver FOREIGN KEY (approver_id, bank_id) REFERENCES public.bank_admin(id, bank_id),
    CONSTRAINT ck_transfer_distinct_users CHECK (from_user_id <> to_user_id),
    CONSTRAINT ck_transfer_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'EXPIRED')),
    CONSTRAINT ck_transfer_approver CHECK ((status <> 'APPROVED' OR approver_id IS NOT NULL) AND (status <> 'PENDING' OR approver_id IS NULL)),
    CONSTRAINT ck_transfer_fields CHECK (btrim(created_by) <> '' AND btrim(evidence_ref) <> ''),
    CONSTRAINT ck_transfer_version CHECK (version >= 1),
    CONSTRAINT ck_transfer_times CHECK (updated_at >= created_at),
    CONSTRAINT ck_transfer_reason CHECK (reason IS NULL OR char_length(btrim(reason)) >= 5)
);
CREATE UNIQUE INDEX uq_admin_transfer_one_pending ON public.admin_transfer (company_id) WHERE status = 'PENDING';
CREATE INDEX ix_admin_transfer_bank_created ON public.admin_transfer (bank_id, created_at DESC, id);
-- Resolve creator's canonical staff identity and compare with approver; enforce fresh MFA,
-- 24-hour decision deadline and atomic exchange of the protected primary role in the application.

-- 24. Append-only administrative audit evidence (Developer 1/shared)
CREATE TABLE public.audit_log (
    id uuid PRIMARY KEY,
    bank_id uuid NOT NULL REFERENCES public.bank(id),
    company_id uuid,
    actor_ref varchar(160),
    event_at timestamptz NOT NULL,
    action varchar(80) NOT NULL,
    target_type varchar(48) NOT NULL,
    target_ref varchar(160),
    outcome varchar(8) NOT NULL,
    reason varchar(240) NOT NULL,
    correlation_id uuid NOT NULL,
    hold_ref varchar(160),
    before_state jsonb,
    after_state jsonb,
    CONSTRAINT fk_audit_company FOREIGN KEY (company_id, bank_id) REFERENCES public.company(id, bank_id),
    CONSTRAINT ck_audit_outcome CHECK (outcome IN ('SUCCESS', 'DENIED', 'FAILED', 'CONFLICT')),
    CONSTRAINT ck_audit_fields CHECK (btrim(action) <> '' AND btrim(target_type) <> '' AND btrim(reason) <> ''),
    CONSTRAINT ck_audit_before_object CHECK (before_state IS NULL OR jsonb_typeof(before_state) = 'object'),
    CONSTRAINT ck_audit_after_object CHECK (after_state IS NULL OR jsonb_typeof(after_state) = 'object')
);
CREATE INDEX ix_audit_bank_time ON public.audit_log (bank_id, event_at DESC, id DESC);
CREATE INDEX ix_audit_company_time ON public.audit_log (company_id, event_at DESC, id DESC) WHERE company_id IS NOT NULL;
CREATE INDEX ix_audit_target ON public.audit_log (bank_id, target_type, target_ref);
CREATE INDEX ix_audit_correlation ON public.audit_log (correlation_id);
-- Success audit insertion and business mutation must commit together. Redact all sensitive data.
-- Hold management and retention purge require a separate controlled maintenance path.

-- 25. Idempotent successful command receipts (Developer 1/shared)
CREATE TABLE public.command_receipt (
    id uuid PRIMARY KEY,
    bank_id uuid NOT NULL REFERENCES public.bank(id),
    company_id uuid,
    actor_ref varchar(160) NOT NULL,
    route varchar(80) NOT NULL,
    key_digest bytea NOT NULL,
    body_digest bytea NOT NULL,
    result_ref varchar(160) NOT NULL,
    response_status integer NOT NULL,
    created_at timestamptz NOT NULL,
    CONSTRAINT fk_receipt_company FOREIGN KEY (company_id, bank_id) REFERENCES public.company(id, bank_id),
    CONSTRAINT ck_receipt_status CHECK (response_status BETWEEN 200 AND 299),
    CONSTRAINT ck_receipt_digest CHECK (octet_length(key_digest) = 32 AND octet_length(body_digest) = 32),
    CONSTRAINT ck_receipt_fields CHECK (btrim(actor_ref) <> '' AND btrim(route) <> '' AND btrim(result_ref) <> '')
);
CREATE UNIQUE INDEX uq_receipt_bank_scope ON public.command_receipt (bank_id, actor_ref, route, key_digest) WHERE company_id IS NULL;
CREATE UNIQUE INDEX uq_receipt_company_scope ON public.command_receipt (bank_id, company_id, actor_ref, route, key_digest) WHERE company_id IS NOT NULL;
CREATE INDEX ix_receipt_created ON public.command_receipt (created_at);
-- Receipt expiry is derived from created_at + 24h. A controlled cleanup/reuse protocol must be
-- finalized with shared idempotency infrastructure; no unrestricted runtime DELETE grant here.

-- Runtime access (no blanket default grants). This stable runtime role must be bootstrapped
-- before V1 in every environment including CI. Neither V1 nor V2 creates login credentials.
-- Preserve Flyway metadata privileges; it is not part of the application-owned data model.
REVOKE ALL PRIVILEGES ON TABLE
    public.bank, public.bank_admin, public.company, public.company_address,
    public.account_type, public.bank_account, public.company_account_link,
    public.bank_service, public.product_service, public.company_service,
    public.account_eligibility, public.role, public.permission, public.role_permission,
    public.service_permission, public.company_user, public.invitation, public.user_role,
    public.user_account_access, public.user_service_permission, public.admin_delegation,
    public.user_transaction_limit, public.admin_transfer, public.audit_log, public.command_receipt
FROM PUBLIC, banking_app;

GRANT USAGE ON SCHEMA public TO banking_app;

-- Institution/staff/source roots are initialized through controlled fixtures or trusted source import.
-- The application can maintain permitted profile/status attributes; no ordinary creation API for these roots.
GRANT SELECT, UPDATE ON TABLE public.bank, public.bank_admin, public.bank_account TO banking_app;

GRANT SELECT, INSERT, UPDATE ON TABLE
    public.company, public.company_address, public.account_type, public.company_account_link,
    public.bank_service, public.product_service, public.company_service, public.account_eligibility,
    public.service_permission, public.company_user, public.invitation, public.user_role,
    public.user_account_access, public.user_service_permission, public.admin_delegation,
    public.user_transaction_limit, public.admin_transfer
TO banking_app;

GRANT SELECT ON TABLE public.role, public.permission, public.role_permission TO banking_app;
GRANT SELECT, INSERT ON TABLE public.audit_log, public.command_receipt TO banking_app;

-- No runtime DELETE, TRUNCATE, DDL, or updates to audit/receipts/fixed catalogs are granted.
-- Verify effective privileges (including inherited grants and role memberships) after migration.
-- All UUIDs and instants are supplied by the application or controlled fixture writer.
-- Application-owned business rules intentionally not implemented as hidden triggers:
-- immutable identities and terminal state transitions, current actor/tenant authorization,
-- source ownership, mandatory address/primary/readiness, MFA proof, review revalidation,
-- cross-policy monetary ceilings, atomic audit, idempotent command handling and session revocation.
