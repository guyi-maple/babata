-- 每条命令追加不可变快照。用户键与会话消息键分域，旧版本可用于回放和审计。
CREATE TABLE configuration_event (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL REFERENCES account(id),
    kind TEXT NOT NULL,
    name TEXT NOT NULL,
    revision BIGINT NOT NULL,
    source_key TEXT NOT NULL,
    operation TEXT NOT NULL,
    digest TEXT NOT NULL,
    snapshot JSONB NOT NULL,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (owner_id, kind, name, revision),
    UNIQUE (owner_id, source_key)
);

-- 派生实例只允许一级来源，源连接器撤权后不得作为独立的执行通道。
ALTER TABLE agent_connector ADD COLUMN source_id BIGINT,
    ADD CONSTRAINT agent_connector_source FOREIGN KEY (owner_id, source_id)
    REFERENCES agent_connector(owner_id, id);
CREATE INDEX agent_connector_sources ON agent_connector(owner_id,source_id);
ALTER TABLE agent_connector ADD COLUMN retired BOOLEAN NOT NULL DEFAULT false;
