-- 不可变资源类型版本
CREATE TABLE resource_definition (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL,
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    owner_id BIGINT NOT NULL REFERENCES account(id),
    type_key TEXT NOT NULL,
    version_no INTEGER NOT NULL CHECK (version_no > 0),
    config_schema JSONB NOT NULL,
    allowed_drivers JSONB NOT NULL,
    state TEXT NOT NULL CHECK (state = 'PUBLISHED'),
    UNIQUE(owner_id,id),
    UNIQUE(owner_id,type_key,version_no)
);

-- 不可变能力契约版本
CREATE TABLE capability_definition (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL,
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    owner_id BIGINT NOT NULL REFERENCES account(id),
    capability_key TEXT NOT NULL,
    version_no INTEGER NOT NULL CHECK (version_no > 0),
    description TEXT NOT NULL,
    input_schema JSONB NOT NULL,
    output_schema JSONB NOT NULL,
    effect TEXT NOT NULL,
    risk TEXT NOT NULL,
    state TEXT NOT NULL CHECK (state = 'PUBLISHED'),
    UNIQUE(owner_id,id),
    UNIQUE(owner_id,capability_key,version_no)
);

-- 账户资源实例
CREATE TABLE resource (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL,
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    owner_id BIGINT NOT NULL REFERENCES account(id),
    name TEXT NOT NULL,
    definition_id BIGINT NOT NULL,
    labels JSONB NOT NULL,
    config JSONB NOT NULL,
    state TEXT NOT NULL CHECK (state IN ('DRAFT','ENABLED','DISABLED','ARCHIVED')),
    revision BIGINT NOT NULL,
    UNIQUE(owner_id,id),
    UNIQUE(owner_id,name),
    FOREIGN KEY(owner_id,definition_id) REFERENCES resource_definition(owner_id,id)
);

-- 资源访问入口
CREATE TABLE resource_access_binding (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL,
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    owner_id BIGINT NOT NULL REFERENCES account(id),
    resource_id BIGINT NOT NULL,
    mode TEXT NOT NULL,
    driver_key TEXT NOT NULL,
    endpoint JSONB NOT NULL,
    credential_ref TEXT,
    enabled BOOLEAN NOT NULL,
    revision BIGINT NOT NULL,
    UNIQUE(owner_id,id),
    FOREIGN KEY(owner_id,resource_id) REFERENCES resource(owner_id,id)
);

-- 资源操作映射
CREATE TABLE resource_capability_binding (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL,
    update_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    owner_id BIGINT NOT NULL REFERENCES account(id),
    resource_id BIGINT NOT NULL,
    capability_id BIGINT NOT NULL,
    operation TEXT NOT NULL,
    mapping JSONB NOT NULL,
    enabled BOOLEAN NOT NULL,
    revision BIGINT NOT NULL,
    UNIQUE(owner_id,id),
    FOREIGN KEY(owner_id,resource_id) REFERENCES resource(owner_id,id),
    FOREIGN KEY(owner_id,capability_id) REFERENCES capability_definition(owner_id,id),
    UNIQUE(owner_id,resource_id,capability_id)
);

-- 数据库兜底，防止并发写入两个活动入口。
CREATE UNIQUE INDEX resource_active_access ON resource_access_binding(owner_id,resource_id) WHERE enabled;
CREATE INDEX resource_access_lookup ON resource_access_binding(owner_id,resource_id);
CREATE INDEX resource_type_lookup ON resource(owner_id,definition_id);
