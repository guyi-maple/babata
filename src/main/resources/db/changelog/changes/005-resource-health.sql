-- 仅保留每个执行位置的最近一次探测。资源或入口版本变化后按未知处理。
CREATE TABLE resource_health (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL,
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    owner_id BIGINT NOT NULL,
    resource_id BIGINT NOT NULL,
    executor_id TEXT NOT NULL,
    resource_revision BIGINT NOT NULL,
    access_revision BIGINT NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('READY','UNREACHABLE','AUTH_FAILED','UNKNOWN')),
    checked_at TIMESTAMPTZ NOT NULL,
    error_code TEXT,
    FOREIGN KEY(owner_id,resource_id) REFERENCES resource(owner_id,id),
    UNIQUE(owner_id,resource_id,executor_id)
);
