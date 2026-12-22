--liquibase formatted sql

--changeset babata:007-agent-versions dbms:postgresql
CREATE TABLE agent_definition (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id UUID NOT NULL REFERENCES account(id),
    name VARCHAR(100) NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    kind TEXT NOT NULL CHECK (kind='CHAT_CLIENT'),
    current_version_id UUID,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(owner_id, name),
    UNIQUE(owner_id, id)
);

CREATE TABLE agent_draft (
    agent_id UUID PRIMARY KEY,
    owner_id UUID NOT NULL,
    model_profile_id UUID NOT NULL,
    instructions TEXT NOT NULL,
    capability_refs TEXT[] NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY(owner_id, agent_id) REFERENCES agent_definition(owner_id, id),
    FOREIGN KEY(owner_id, model_profile_id) REFERENCES model_profile(owner_id, id)
);

CREATE TABLE agent_version (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id UUID NOT NULL,
    agent_id UUID NOT NULL,
    version_no INTEGER NOT NULL CHECK (version_no > 0),
    kind TEXT NOT NULL CHECK (kind='CHAT_CLIENT'),
    model_profile_id UUID NOT NULL,
    instructions TEXT NOT NULL,
    capability_refs TEXT[] NOT NULL,
    published_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(agent_id, version_no),
    UNIQUE(owner_id, agent_id, id),
    FOREIGN KEY(owner_id, agent_id) REFERENCES agent_definition(owner_id, id),
    FOREIGN KEY(owner_id, model_profile_id) REFERENCES model_profile(owner_id, id)
);

ALTER TABLE agent_definition ADD FOREIGN KEY(owner_id, id, current_version_id)
    REFERENCES agent_version(owner_id, agent_id, id);

--changeset babata:007-version-guard dbms:postgresql splitStatements:false
CREATE FUNCTION reject_agent_version_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Published agent versions are immutable' USING ERRCODE = '23514';
END;
$$;

--changeset babata:007-version-trigger dbms:postgresql
CREATE TRIGGER immutable_agent_version BEFORE UPDATE OR DELETE ON agent_version
    FOR EACH ROW EXECUTE FUNCTION reject_agent_version_change();
