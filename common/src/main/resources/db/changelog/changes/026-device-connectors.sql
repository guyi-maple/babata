--liquibase formatted sql

--changeset babata:026-device-connectors dbms:postgresql
CREATE TABLE device_connector (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT false,
    version BIGINT NOT NULL DEFAULT 0,
    create_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(owner_id,id),
    UNIQUE(owner_id,device_id),
    CHECK (id = device_id),
    FOREIGN KEY(owner_id,device_id) REFERENCES device(owner_id,id)
);
-- 保留已配对设备的原有使用状态和历史 Agent 引用。
INSERT INTO device_connector(id,owner_id,device_id,enabled,create_at)
SELECT id,owner_id,id,NOT revoked,create_at FROM device;
ALTER TABLE agent_connector ADD FOREIGN KEY(owner_id,device_connector_id)
    REFERENCES device_connector(owner_id,id);
