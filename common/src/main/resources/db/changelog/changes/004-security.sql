--liquibase formatted sql

--changeset babata:004-security dbms:postgresql
CREATE TABLE account (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    issuer TEXT NOT NULL,
    oidc_subject TEXT NOT NULL,
    timezone TEXT NOT NULL DEFAULT 'UTC',
    settings JSONB NOT NULL DEFAULT '{}',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    version BIGINT NOT NULL DEFAULT 0,
    UNIQUE (issuer, oidc_subject)
);

-- Each row permits exactly one scope, resource, origin and data scope.
CREATE TABLE permission_grant (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id UUID NOT NULL REFERENCES account(id),
    scope TEXT NOT NULL,
    resource_id UUID NOT NULL,
    origin TEXT NOT NULL,
    data_scope TEXT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    max_calls BIGINT NOT NULL CHECK (max_calls > 0),
    used_calls BIGINT NOT NULL DEFAULT 0 CHECK (used_calls BETWEEN 0 AND max_calls),
    approval_mode TEXT NOT NULL DEFAULT 'REQUIRED' CHECK (approval_mode IN ('REQUIRED','READ_ONLY')),
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    version BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX permission_grant_owner_idx ON permission_grant(owner_id, resource_id);

--rollback DROP TABLE permission_grant;
--rollback DROP TABLE account;
