CREATE TABLE companies (
    id              UUID PRIMARY KEY,
    name            VARCHAR(150) NOT NULL,
    legal_name      VARCHAR(200),
    status          VARCHAR(12)  NOT NULL DEFAULT 'PENDING'
                    CHECK (status IN ('PENDING','ACTIVE','SUSPENDED','REJECTED')),
    fedwire_enabled BOOLEAN      NOT NULL DEFAULT false,
    ach_enabled     BOOLEAN      NOT NULL DEFAULT false,
    created_by      UUID,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version         BIGINT       NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uq_companies_name ON companies (lower(name));

CREATE TABLE app_users (
    id                    UUID PRIMARY KEY,
    email                 VARCHAR(254) NOT NULL,
    full_name             VARCHAR(120) NOT NULL,
    password_hash         VARCHAR(100),
    user_type             VARCHAR(15)  NOT NULL
                          CHECK (user_type IN ('PLATFORM_ADMIN','COMPANY_USER')),
    status                VARCHAR(10)  NOT NULL DEFAULT 'INVITED'
                          CHECK (status IN ('INVITED','ACTIVE','DISABLED')),
    failed_login_attempts INT          NOT NULL DEFAULT 0,
    locked_until          TIMESTAMPTZ,
    last_login_at         TIMESTAMPTZ,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_app_users_email ON app_users (lower(email));

CREATE TABLE roles (
    id          BIGSERIAL PRIMARY KEY,
    code        VARCHAR(30)  NOT NULL UNIQUE,
    description VARCHAR(200),
    scope       VARCHAR(10)  NOT NULL CHECK (scope IN ('PLATFORM','COMPANY'))
);

CREATE TABLE permissions (
    id          BIGSERIAL PRIMARY KEY,
    code        VARCHAR(60)  NOT NULL UNIQUE,
    description VARCHAR(200)
);

CREATE TABLE role_permissions (
    role_id       BIGINT NOT NULL REFERENCES roles(id),
    permission_id BIGINT NOT NULL REFERENCES permissions(id),
    PRIMARY KEY (role_id, permission_id)
);

CREATE TABLE company_memberships (
    id         UUID PRIMARY KEY,
    user_id    UUID        NOT NULL REFERENCES app_users(id),
    company_id UUID        NOT NULL REFERENCES companies(id),
    status     VARCHAR(10) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (user_id, company_id)
);
CREATE INDEX idx_memberships_company ON company_memberships (company_id);

CREATE TABLE membership_roles (
    membership_id UUID   NOT NULL REFERENCES company_memberships(id),
    role_id       BIGINT NOT NULL REFERENCES roles(id),
    PRIMARY KEY (membership_id, role_id)
);

CREATE TABLE audit_logs (
    id            BIGSERIAL PRIMARY KEY,
    actor_user_id UUID,
    company_id    UUID,
    action        VARCHAR(60)  NOT NULL,
    entity_type   VARCHAR(40),
    entity_id     VARCHAR(64),
    details       VARCHAR(500),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_audit_company_time ON audit_logs (company_id, created_at DESC);
CREATE INDEX idx_audit_actor_time   ON audit_logs (actor_user_id, created_at DESC);