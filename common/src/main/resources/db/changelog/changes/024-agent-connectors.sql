--liquibase formatted sql

--changeset babata:024-agent-connectors dbms:postgresql
-- 实例目标不可编辑，变更目标需创建新实例。历史发布版本各有独立的默认实例。
CREATE TABLE agent_connector (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL REFERENCES account(id),
    name VARCHAR(160) NOT NULL,
    implementation VARCHAR(32) NOT NULL,
    automatic BOOLEAN NOT NULL DEFAULT false,
    enabled BOOLEAN NOT NULL DEFAULT true,
    agent_id BIGINT,
    agent_version_id BIGINT,
    device_connector_id BIGINT,
    tool_id VARCHAR(60),
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(owner_id,id),
    FOREIGN KEY(owner_id,agent_id,agent_version_id) REFERENCES agent_version(owner_id,agent_id,id),
    FOREIGN KEY(owner_id,device_connector_id) REFERENCES device(owner_id,id),
    CHECK ((implementation='builtin' AND agent_id IS NOT NULL AND agent_version_id IS NOT NULL
                AND device_connector_id IS NULL AND tool_id IS NULL)
        OR (implementation='local-acp' AND NOT automatic AND agent_id IS NULL AND agent_version_id IS NULL
                AND device_connector_id IS NOT NULL AND tool_id IS NOT NULL))
);
CREATE UNIQUE INDEX agent_connector_default ON agent_connector(owner_id,agent_version_id) WHERE automatic;
CREATE UNIQUE INDEX agent_connector_custom ON agent_connector(owner_id,name) WHERE NOT automatic;
INSERT INTO agent_connector(id,owner_id,name,implementation,automatic,agent_id,agent_version_id,create_at)
SELECT v.id,v.owner_id,d.name,'builtin',true,v.agent_id,v.id,v.create_at
FROM agent_version v JOIN agent_definition d ON (v.owner_id,v.agent_id)=(d.owner_id,d.id);
ALTER TABLE conversation ADD COLUMN agent_connector_id BIGINT,
    ALTER COLUMN agent_id DROP NOT NULL, ALTER COLUMN agent_version_id DROP NOT NULL;
UPDATE conversation SET agent_connector_id=agent_version_id;
ALTER TABLE conversation ALTER COLUMN agent_connector_id SET NOT NULL,
    ADD FOREIGN KEY(owner_id,agent_connector_id) REFERENCES agent_connector(owner_id,id);
