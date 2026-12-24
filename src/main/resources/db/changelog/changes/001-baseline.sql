-- PostgreSQL 17 空库基线。由 Liquibase 在单个事务内执行，无需回放历史变更。

-- 账户与模型连接器

CREATE TABLE account (
    id BIGINT PRIMARY KEY,
    issuer TEXT NOT NULL,
    oidc_subject TEXT NOT NULL,
    timezone TEXT DEFAULT 'UTC' NOT NULL,
    settings JSONB DEFAULT '{}' NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT clock_timestamp() NOT NULL,
    version BIGINT DEFAULT 0 NOT NULL,
    CONSTRAINT account_issuer_oidc_subject_key UNIQUE (issuer, oidc_subject)
);

CREATE TABLE model_connector (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    enabled BOOLEAN DEFAULT true NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT clock_timestamp() NOT NULL,
    version BIGINT DEFAULT 0 NOT NULL,
    revision_id BIGINT,
    CONSTRAINT model_connector_owner_id_id_key UNIQUE (owner_id, id),
    CONSTRAINT model_connector_owner_id_name_key UNIQUE (owner_id, name),
    CONSTRAINT model_connector_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES account(id)
);

CREATE TABLE model_connector_revision (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    connector_id BIGINT NOT NULL,
    base_url TEXT NOT NULL,
    api_key_ciphertext TEXT,
    model_key VARCHAR(200) NOT NULL,
    temperature DOUBLE PRECISION,
    max_tokens INTEGER,
    timeout_seconds INTEGER NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    CONSTRAINT model_connector_revision_max_tokens_check CHECK (max_tokens > 0),
    CONSTRAINT model_connector_revision_temperature_check CHECK (temperature BETWEEN 0 AND 2),
    CONSTRAINT model_connector_revision_timeout_seconds_check CHECK (timeout_seconds BETWEEN 1 AND 300),
    CONSTRAINT model_connector_revision_owner_id_connector_id_id_key UNIQUE (owner_id, connector_id, id),
    CONSTRAINT model_connector_revision_owner_id_connector_id_fkey FOREIGN KEY (owner_id, connector_id) REFERENCES model_connector(owner_id, id)
);

-- 设备与配对

CREATE TABLE device (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    owner_id BIGINT NOT NULL,
    name TEXT NOT NULL,
    tag TEXT NOT NULL,
    access_hash TEXT,
    refresh_hash TEXT,
    expires_at TIMESTAMPTZ NOT NULL,
    session_id TEXT,
    acp_models JSONB NOT NULL DEFAULT '{}',
    last_seen TIMESTAMPTZ,
    revoked BOOLEAN NOT NULL,
    version BIGINT NOT NULL,
    allowed_sites JSONB,
    sites_locked BOOLEAN DEFAULT false NOT NULL,
    pending_sites JSONB,
    site_update_id TEXT,
    site_sent_at TIMESTAMPTZ,
    site_error BOOLEAN DEFAULT false NOT NULL,
    CONSTRAINT device_access_hash_key UNIQUE (access_hash),
    CONSTRAINT device_owner_id_id_key UNIQUE (owner_id, id),
    CONSTRAINT device_refresh_hash_key UNIQUE (refresh_hash),
    CONSTRAINT device_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES account(id)
);

CREATE TABLE pair_ticket (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    owner_id BIGINT NOT NULL,
    digest TEXT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    used BOOLEAN NOT NULL,
    CONSTRAINT pair_ticket_digest_key UNIQUE (digest),
    CONSTRAINT pair_ticket_owner_id_id_key UNIQUE (owner_id, id),
    CONSTRAINT pair_ticket_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES account(id)
);

CREATE TABLE device_capability (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    owner_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    declared BOOLEAN NOT NULL,
    grant_id BIGINT,
    scope TEXT NOT NULL,
    generation BIGINT DEFAULT 0 NOT NULL,
    CONSTRAINT device_capability_device_id_scope_key UNIQUE (device_id, scope),
    CONSTRAINT device_capability_owner_id_id_key UNIQUE (owner_id, id),
    CONSTRAINT device_capability_owner_id_device_id_fkey FOREIGN KEY (owner_id, device_id) REFERENCES device(owner_id, id),
    CONSTRAINT device_capability_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES account(id)
);

CREATE TABLE device_connector (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    enabled BOOLEAN DEFAULT false NOT NULL,
    version BIGINT DEFAULT 0 NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    CONSTRAINT device_connector_check CHECK (id = device_id),
    CONSTRAINT device_connector_owner_id_device_id_key UNIQUE (owner_id, device_id),
    CONSTRAINT device_connector_owner_id_id_key UNIQUE (owner_id, id),
    CONSTRAINT device_connector_owner_id_device_id_fkey FOREIGN KEY (owner_id, device_id) REFERENCES device(owner_id, id)
);

-- 智能体、发布版本与主助手绑定

CREATE TABLE agent (
    id BIGINT PRIMARY KEY,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT clock_timestamp() NOT NULL,
    code VARCHAR(255),
    name VARCHAR(255),
    system JSONB,
    params JSONB,
    type VARCHAR(255)
);

CREATE TABLE agent_definition (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    name VARCHAR(100) NOT NULL,
    description TEXT DEFAULT '' NOT NULL,
    kind TEXT NOT NULL,
    current_version_id BIGINT,
    version BIGINT DEFAULT 0 NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT agent_definition_kind_check CHECK (kind = 'CHAT_CLIENT'),
    CONSTRAINT agent_definition_owner_id_id_key UNIQUE (owner_id, id),
    CONSTRAINT agent_definition_owner_id_name_key UNIQUE (owner_id, name),
    CONSTRAINT agent_definition_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES account(id)
);

CREATE TABLE agent_draft (
    id BIGINT PRIMARY KEY,
    agent_id BIGINT NOT NULL,
    owner_id BIGINT NOT NULL,
    instructions TEXT NOT NULL,
    capability_refs JSONB NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT agent_draft_agent_id_key UNIQUE (agent_id),
    CONSTRAINT agent_draft_owner_id_agent_id_fkey FOREIGN KEY (owner_id, agent_id) REFERENCES agent_definition(owner_id, id)
);

CREATE TABLE agent_version (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    agent_id BIGINT NOT NULL,
    version_no INTEGER NOT NULL,
    kind TEXT NOT NULL,
    instructions TEXT NOT NULL,
    capability_refs JSONB NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT agent_version_kind_check CHECK (kind = 'CHAT_CLIENT'),
    CONSTRAINT agent_version_version_no_check CHECK (version_no > 0),
    CONSTRAINT agent_version_agent_id_version_no_key UNIQUE (agent_id, version_no),
    CONSTRAINT agent_version_owner_id_agent_id_id_key UNIQUE (owner_id, agent_id, id),
    CONSTRAINT agent_version_owner_id_agent_id_fkey FOREIGN KEY (owner_id, agent_id) REFERENCES agent_definition(owner_id, id)
);

CREATE TABLE agent_connector (
    source_id BIGINT,
    retired BOOLEAN NOT NULL DEFAULT false,
    CONSTRAINT agent_connector_source FOREIGN KEY (owner_id,source_id) REFERENCES agent_connector(owner_id,id),
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    name VARCHAR(160) NOT NULL,
    implementation VARCHAR(32) NOT NULL,
    automatic BOOLEAN DEFAULT false NOT NULL,
    enabled BOOLEAN DEFAULT true NOT NULL,
    agent_id BIGINT,
    agent_version_id BIGINT,
    device_connector_id BIGINT,
    tool_id VARCHAR(60),
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    CONSTRAINT agent_connector_check CHECK (
        (implementation = 'builtin' AND agent_id IS NOT NULL AND agent_version_id IS NOT NULL
            AND device_connector_id IS NULL AND tool_id IS NULL)
        OR (implementation = 'local-acp' AND NOT automatic AND agent_id IS NULL AND agent_version_id IS NULL
            AND device_connector_id IS NOT NULL AND tool_id IS NOT NULL)
    ),
    CONSTRAINT agent_connector_owner_id_id_key UNIQUE (owner_id, id),
    CONSTRAINT agent_connector_owner_id_agent_id_agent_version_id_fkey FOREIGN KEY (owner_id, agent_id, agent_version_id) REFERENCES agent_version(owner_id, agent_id, id),
    CONSTRAINT agent_connector_owner_id_device_connector_id_fkey FOREIGN KEY (owner_id, device_connector_id) REFERENCES device(owner_id, id),
    CONSTRAINT agent_connector_owner_id_device_connector_id_fkey1 FOREIGN KEY (owner_id, device_connector_id) REFERENCES device_connector(owner_id, id),
    CONSTRAINT agent_connector_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES account(id)
);
CREATE UNIQUE INDEX agent_connector_custom ON agent_connector (owner_id, name)
    WHERE (NOT automatic);
CREATE UNIQUE INDEX agent_connector_default ON agent_connector (owner_id, agent_version_id)
    WHERE automatic;

-- 对话与消息

CREATE TABLE conversation (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    agent_id BIGINT,
    agent_version_id BIGINT,
    title VARCHAR(160) NOT NULL,
    version BIGINT DEFAULT 0 NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT clock_timestamp() NOT NULL,
    agent_connector_id BIGINT,
    babata BOOLEAN DEFAULT false NOT NULL,
    CONSTRAINT conversation_execution_target CHECK (babata = (agent_connector_id IS NULL)),
    CONSTRAINT conversation_owner_id_id_key UNIQUE (owner_id, id),
    CONSTRAINT conversation_owner_id_agent_connector_id_fkey FOREIGN KEY (owner_id, agent_connector_id) REFERENCES agent_connector(owner_id, id),
    CONSTRAINT conversation_owner_id_agent_id_agent_version_id_fkey FOREIGN KEY (owner_id, agent_id, agent_version_id) REFERENCES agent_version(owner_id, agent_id, id),
    CONSTRAINT conversation_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES account(id)
);
CREATE INDEX conversation_recent ON conversation (owner_id, update_at DESC, id);

CREATE TABLE conversation_turn (
    id BIGINT PRIMARY KEY,
    run_id UUID NOT NULL,
    owner_id BIGINT NOT NULL,
    conversation_id BIGINT NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    turn_no BIGINT NOT NULL,
    status TEXT NOT NULL,
    error_code TEXT,
    terminal_sequence BIGINT DEFAULT 1 NOT NULL,
    prompt_tokens INTEGER,
    completion_tokens INTEGER,
    total_tokens INTEGER,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT conversation_turn_status_check CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED')),
    CONSTRAINT conversation_turn_conversation_id_idempotency_key_key UNIQUE (conversation_id, idempotency_key),
    CONSTRAINT conversation_turn_conversation_id_turn_no_key UNIQUE (conversation_id, turn_no),
    CONSTRAINT conversation_turn_owner_id_conversation_id_run_id_key UNIQUE (owner_id, conversation_id, run_id),
    CONSTRAINT conversation_turn_run_id_key UNIQUE (run_id),
    CONSTRAINT conversation_turn_owner_id_conversation_id_fkey FOREIGN KEY (owner_id, conversation_id) REFERENCES conversation(owner_id, id)
);
CREATE UNIQUE INDEX conversation_one_running ON conversation_turn (conversation_id)
    WHERE (status = 'RUNNING');

CREATE TABLE message (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    conversation_id BIGINT NOT NULL,
    run_id UUID NOT NULL,
    sequence BIGINT NOT NULL,
    role TEXT NOT NULL,
    body TEXT NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT clock_timestamp() NOT NULL,
    proposal_id BIGINT,
    CONSTRAINT message_role_check CHECK (role IN ('USER', 'ASSISTANT')),
    CONSTRAINT message_conversation_id_sequence_key UNIQUE (conversation_id, sequence),
    CONSTRAINT message_run_id_role_key UNIQUE (run_id, role),
    CONSTRAINT message_owner_id_conversation_id_run_id_fkey FOREIGN KEY (owner_id, conversation_id, run_id) REFERENCES conversation_turn(owner_id, conversation_id, run_id)
);

-- 能力、授权与调用回执

CREATE TABLE capability (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    code VARCHAR(100) NOT NULL,
    version_no INTEGER NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT capability_owner_id_code_version_no_key UNIQUE (owner_id, code, version_no),
    CONSTRAINT capability_owner_id_id_key UNIQUE (owner_id, id),
    CONSTRAINT capability_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES account(id)
);

CREATE TABLE permission_grant (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    scope TEXT NOT NULL,
    resource_id BIGINT NOT NULL,
    origin TEXT NOT NULL,
    data_scope TEXT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    max_calls BIGINT NOT NULL,
    used_calls BIGINT DEFAULT 0 NOT NULL,
    approval_mode TEXT DEFAULT 'REQUIRED' NOT NULL,
    revoked_at TIMESTAMPTZ,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT clock_timestamp() NOT NULL,
    version BIGINT DEFAULT 0 NOT NULL,
    CONSTRAINT permission_grant_approval_mode_check CHECK (approval_mode IN ('REQUIRED', 'READ_ONLY')),
    CONSTRAINT permission_grant_check CHECK ((used_calls >= 0) AND (used_calls <= max_calls)),
    CONSTRAINT permission_grant_max_calls_check CHECK (max_calls > 0),
    CONSTRAINT permission_grant_owner_id_id_key UNIQUE (owner_id, id),
    CONSTRAINT permission_grant_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES account(id)
);
CREATE INDEX permission_grant_owner_idx ON permission_grant (owner_id, resource_id);

CREATE TABLE capability_invocation (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    capability_id BIGINT NOT NULL,
    grant_id BIGINT,
    idempotency_key VARCHAR(128) NOT NULL,
    input JSONB NOT NULL,
    output JSONB,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT capability_invocation_owner_id_idempotency_key_key UNIQUE (owner_id, idempotency_key),
    CONSTRAINT capability_invocation_owner_id_capability_id_fkey FOREIGN KEY (owner_id, capability_id) REFERENCES capability(owner_id, id),
    CONSTRAINT capability_invocation_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES account(id),
    CONSTRAINT capability_invocation_owner_id_grant_id_fkey FOREIGN KEY (owner_id, grant_id) REFERENCES permission_grant(owner_id, id)
);

CREATE TABLE gateway_publication (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    ref TEXT NOT NULL,
    binding TEXT NOT NULL,
    enabled BOOLEAN NOT NULL,
    remaining INTEGER NOT NULL,
    revision BIGINT NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    CONSTRAINT gateway_publication_remaining_check CHECK (remaining >= 0),
    CONSTRAINT gateway_publication_owner_id_ref_key UNIQUE (owner_id, ref),
    CONSTRAINT gateway_publication_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES account(id)
);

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

CREATE TABLE gateway_call (
    principal_id BIGINT REFERENCES account(id),
    resource_id BIGINT,
    capability_definition_id BIGINT,
    resource_revision BIGINT,
    trace_id TEXT,
    duration_ms BIGINT,
    error_code TEXT,
    FOREIGN KEY (owner_id,resource_id) REFERENCES resource(owner_id,id),
    FOREIGN KEY (owner_id,capability_definition_id) REFERENCES capability_definition(owner_id,id),
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    operation_key TEXT NOT NULL,
    ref TEXT NOT NULL,
    binding TEXT NOT NULL,
    revision BIGINT NOT NULL,
    digest TEXT NOT NULL,
    payload TEXT NOT NULL,
    status TEXT NOT NULL,
    deadline TIMESTAMPTZ NOT NULL,
    decided_at TIMESTAMPTZ,
    external_id TEXT,
    run_id BIGINT,
    result TEXT,
    reason TEXT,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    CONSTRAINT gateway_call_owner_id_operation_key_key UNIQUE (owner_id, operation_key),
    CONSTRAINT gateway_call_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES account(id)
);

-- 任务、编排与触发

CREATE TABLE task (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    objective TEXT NOT NULL,
    state TEXT NOT NULL,
    executor_ref TEXT NOT NULL,
    policy_snapshot JSONB NOT NULL,
    trigger_version BIGINT DEFAULT 0 NOT NULL,
    version BIGINT DEFAULT 0 NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    CONSTRAINT task_state_check CHECK (state IN ('DRAFT', 'ACTIVE', 'PAUSED', 'COMPLETED', 'CANCELLED', 'ARCHIVED')),
    CONSTRAINT task_owner_id_id_key UNIQUE (owner_id, id),
    CONSTRAINT task_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES account(id)
);
CREATE INDEX task_owner_state ON task (owner_id, state);

CREATE TABLE task_revision (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    revision BIGINT NOT NULL,
    snapshot JSONB NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    CONSTRAINT task_revision_owner_id_task_id_revision_key UNIQUE (owner_id, task_id, revision),
    CONSTRAINT task_revision_owner_id_task_id_fkey FOREIGN KEY (owner_id, task_id) REFERENCES task(owner_id, id)
);

CREATE TABLE task_trigger (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    type TEXT NOT NULL,
    schedule TEXT,
    timezone TEXT,
    next_fire_at TIMESTAMPTZ,
    enabled BOOLEAN NOT NULL,
    version BIGINT DEFAULT 0 NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    misfire TEXT DEFAULT 'SKIP' NOT NULL,
    reentry TEXT DEFAULT 'SKIP' NOT NULL,
    CONSTRAINT task_trigger_owner_id_task_id_fkey FOREIGN KEY (owner_id, task_id) REFERENCES task(owner_id, id)
);
CREATE UNIQUE INDEX task_cron_trigger ON task_trigger (task_id)
    WHERE (type = 'CRON');
CREATE UNIQUE INDEX task_manual_trigger ON task_trigger (task_id)
    WHERE (type = 'MANUAL');
CREATE INDEX task_trigger_due ON task_trigger (enabled, next_fire_at);

CREATE TABLE plan_definition (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    kind TEXT NOT NULL,
    name VARCHAR(100) NOT NULL,
    published INTEGER DEFAULT 0 NOT NULL,
    version BIGINT DEFAULT 0 NOT NULL,
    body JSONB NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    CONSTRAINT plan_definition_kind_check CHECK (kind IN ('workflows', 'teams')),
    CONSTRAINT plan_definition_owner_id_id_key UNIQUE (owner_id, id),
    CONSTRAINT plan_definition_owner_id_kind_name_key UNIQUE (owner_id, kind, name),
    CONSTRAINT plan_definition_task_id_key UNIQUE (task_id),
    CONSTRAINT plan_definition_owner_id_task_id_fkey FOREIGN KEY (owner_id, task_id) REFERENCES task(owner_id, id)
);

CREATE TABLE plan_version (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    definition_id BIGINT NOT NULL,
    grant_id BIGINT,
    revision INTEGER NOT NULL,
    body JSONB NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    CONSTRAINT plan_version_revision_check CHECK (revision > 0),
    CONSTRAINT plan_version_definition_id_revision_key UNIQUE (definition_id, revision),
    CONSTRAINT plan_version_owner_id_definition_id_fkey FOREIGN KEY (owner_id, definition_id) REFERENCES plan_definition(owner_id, id),
    CONSTRAINT plan_version_owner_id_grant_id_fkey FOREIGN KEY (owner_id, grant_id) REFERENCES permission_grant(owner_id, id)
);

CREATE TABLE task_proposal (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    conversation_id BIGINT NOT NULL,
    message_id BIGINT NOT NULL,
    revision BIGINT NOT NULL,
    content JSONB NOT NULL,
    digest VARCHAR(64) NOT NULL,
    task_id BIGINT,
    submitted_at TIMESTAMPTZ,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    rejected BOOLEAN DEFAULT false NOT NULL,
    run_id BIGINT,
    CONSTRAINT proposal_decision CHECK ((NOT rejected) OR (task_id IS NULL)),
    CONSTRAINT task_proposal_check CHECK ((task_id IS NULL) = (submitted_at IS NULL)),
    CONSTRAINT task_proposal_conversation_id_check CHECK (conversation_id > 0),
    CONSTRAINT task_proposal_digest_check CHECK (length(digest) = 64),
    CONSTRAINT task_proposal_message_id_check CHECK (message_id > 0),
    CONSTRAINT task_proposal_revision_check CHECK (revision > 0),
    CONSTRAINT task_proposal_owner_id_conversation_id_message_id_key UNIQUE (owner_id, conversation_id, message_id),
    CONSTRAINT task_proposal_owner_id_fkey FOREIGN KEY (owner_id) REFERENCES account(id),
    CONSTRAINT task_proposal_owner_id_task_id_fkey FOREIGN KEY (owner_id, task_id) REFERENCES task(owner_id, id)
);
CREATE UNIQUE INDEX task_creation_receipt ON task_proposal (owner_id, task_id)
    WHERE (COALESCE((content #>> '{constraints,scope}'), '') NOT IN ('CONTROL', 'PUBLISHED'));
CREATE UNIQUE INDEX task_run_receipt ON task_proposal (owner_id, run_id)
    WHERE ((content #>> '{constraints,scope}') = 'PUBLISHED');

-- 运行、调度、预算和检查点

CREATE TABLE task_run (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    trigger_key TEXT NOT NULL,
    state TEXT NOT NULL,
    version_snapshot JSONB NOT NULL,
    deadline TIMESTAMPTZ NOT NULL,
    plan_version BIGINT NOT NULL,
    version BIGINT DEFAULT 0 NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    request_hash VARCHAR(64),
    token_budget BIGINT,
    reserved_tokens BIGINT DEFAULT 0 NOT NULL,
    used_tokens BIGINT DEFAULT 0 NOT NULL,
    event_no BIGINT DEFAULT 0 NOT NULL,
    graph_ready BOOLEAN,
    CONSTRAINT task_run_reserved_tokens_check CHECK (reserved_tokens >= 0),
    CONSTRAINT task_run_state_check CHECK (state IN ('QUEUED', 'RUNNING', 'WAITING_EVENT', 'WAITING_USER', 'RETRY_WAIT', 'CANCEL_REQUESTED', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    CONSTRAINT task_run_token_budget_check CHECK (token_budget > 0),
    CONSTRAINT task_run_used_tokens_check CHECK (used_tokens >= 0),
    CONSTRAINT task_run_owner_id_id_key UNIQUE (owner_id, id),
    CONSTRAINT task_run_owner_id_id_plan_version_key UNIQUE (owner_id, id, plan_version),
    CONSTRAINT task_run_task_id_trigger_key_key UNIQUE (task_id, trigger_key),
    CONSTRAINT task_run_owner_id_task_id_fkey FOREIGN KEY (owner_id, task_id) REFERENCES task(owner_id, id)
);
CREATE INDEX graph_wakeup ON task_run (update_at, id)
    WHERE graph_ready;

CREATE TABLE task_step (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    run_id BIGINT NOT NULL,
    logical_step_id TEXT NOT NULL,
    plan_version BIGINT NOT NULL,
    executor_ref TEXT NOT NULL,
    status TEXT NOT NULL,
    due_at TIMESTAMPTZ DEFAULT statement_timestamp() NOT NULL,
    priority INTEGER DEFAULT 0 NOT NULL,
    lease_owner TEXT,
    lease_until TIMESTAMPTZ,
    fence_token BIGINT DEFAULT 0 NOT NULL,
    attempt_no INTEGER DEFAULT 0 NOT NULL,
    input JSONB NOT NULL,
    output JSONB,
    version BIGINT DEFAULT 0 NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    reason TEXT,
    partial_text TEXT,
    CONSTRAINT task_step_plan_version_check CHECK (plan_version > 0),
    CONSTRAINT task_step_status_check CHECK (status IN ('QUEUED', 'RUNNING', 'WAITING_EVENT', 'WAITING_USER', 'RETRY_WAIT', 'CANCEL_REQUESTED', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    CONSTRAINT task_step_owner_id_run_id_id_key UNIQUE (owner_id, run_id, id),
    CONSTRAINT task_step_run_id_plan_version_logical_step_id_key UNIQUE (run_id, plan_version, logical_step_id),
    CONSTRAINT task_step_owner_id_run_id_fkey FOREIGN KEY (owner_id, run_id) REFERENCES task_run(owner_id, id)
);
CREATE INDEX render_due ON task_step (due_at, id)
    WHERE (status = 'WAITING_EVENT');
CREATE INDEX task_step_active ON task_step (lease_until, owner_id)
    WHERE (status IN ('RUNNING', 'CANCEL_REQUESTED'));
CREATE INDEX task_step_due ON task_step (status, due_at);
CREATE INDEX task_step_external_due ON task_step (executor_ref, reason, due_at, id)
    WHERE (reason IS NOT NULL);
CREATE INDEX task_step_live_lease ON task_step (lease_until, owner_id)
    WHERE (lease_until IS NOT NULL);

CREATE TABLE step_dependency (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    run_id BIGINT NOT NULL,
    step_id BIGINT NOT NULL,
    predecessor_id BIGINT NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    CONSTRAINT step_dependency_check CHECK (step_id <> predecessor_id),
    CONSTRAINT step_dependency_step_id_predecessor_id_key UNIQUE (step_id, predecessor_id),
    CONSTRAINT step_dependency_owner_id_run_id_predecessor_id_fkey FOREIGN KEY (owner_id, run_id, predecessor_id) REFERENCES task_step(owner_id, run_id, id),
    CONSTRAINT step_dependency_owner_id_run_id_step_id_fkey FOREIGN KEY (owner_id, run_id, step_id) REFERENCES task_step(owner_id, run_id, id)
);

CREATE TABLE step_attempt (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    run_id BIGINT NOT NULL,
    step_id BIGINT NOT NULL,
    attempt_no INTEGER NOT NULL,
    started_at TIMESTAMPTZ NOT NULL,
    ended_at TIMESTAMPTZ,
    status TEXT NOT NULL,
    error TEXT,
    version BIGINT DEFAULT 0 NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    CONSTRAINT step_attempt_attempt_no_check CHECK (attempt_no > 0),
    CONSTRAINT step_attempt_step_id_attempt_no_key UNIQUE (step_id, attempt_no),
    CONSTRAINT step_attempt_owner_id_run_id_step_id_fkey FOREIGN KEY (owner_id, run_id, step_id) REFERENCES task_step(owner_id, run_id, id)
);

CREATE TABLE checkpoint (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    run_id BIGINT NOT NULL,
    step_id BIGINT NOT NULL,
    attempt_no INTEGER,
    framework_key TEXT,
    payload_ref TEXT NOT NULL,
    committed_at TIMESTAMPTZ NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    framework_state TEXT,
    reason TEXT,
    plan_version BIGINT DEFAULT 1 NOT NULL,
    reserved_tokens BIGINT DEFAULT 0 NOT NULL,
    used_tokens BIGINT DEFAULT 0 NOT NULL,
    token_budget BIGINT,
    input_ref TEXT,
    output_ref TEXT,
    CONSTRAINT checkpoint_owner_id_run_id_step_id_fkey FOREIGN KEY (owner_id, run_id, step_id) REFERENCES task_step(owner_id, run_id, id),
    CONSTRAINT checkpoint_step_id_attempt_no_fkey FOREIGN KEY (step_id, attempt_no) REFERENCES step_attempt(step_id, attempt_no)
);
CREATE INDEX checkpoint_framework ON checkpoint (owner_id, run_id, step_id, id DESC)
    WHERE (framework_state IS NOT NULL);
CREATE INDEX checkpoint_latest ON checkpoint (run_id, step_id, committed_at DESC);

CREATE TABLE usage_reservation (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    run_id BIGINT NOT NULL,
    step_id BIGINT NOT NULL,
    attempt_no INTEGER NOT NULL,
    call_no INTEGER NOT NULL,
    reserved BIGINT NOT NULL,
    actual BIGINT,
    version BIGINT DEFAULT 0 NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    CONSTRAINT usage_reservation_actual_check CHECK (actual >= 0),
    CONSTRAINT usage_reservation_call_no_check CHECK (call_no > 0),
    CONSTRAINT usage_reservation_reserved_check CHECK (reserved > 0),
    CONSTRAINT usage_reservation_step_id_attempt_no_call_no_key UNIQUE (step_id, attempt_no, call_no),
    CONSTRAINT usage_reservation_owner_id_run_id_step_id_fkey FOREIGN KEY (owner_id, run_id, step_id) REFERENCES task_step(owner_id, run_id, id),
    CONSTRAINT usage_reservation_step_id_attempt_no_fkey FOREIGN KEY (step_id, attempt_no) REFERENCES step_attempt(step_id, attempt_no)
);

-- 等待、事件与进度

CREATE TABLE task_wait (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    run_id BIGINT NOT NULL,
    kind TEXT NOT NULL,
    correlation TEXT NOT NULL,
    phase TEXT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    payload_hash TEXT,
    decision TEXT,
    actor_id BIGINT,
    decided_at TIMESTAMPTZ,
    consumed_at TIMESTAMPTZ,
    version BIGINT DEFAULT 0 NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    step_id BIGINT NOT NULL,
    CONSTRAINT task_wait_owner_id_run_id_fkey FOREIGN KEY (owner_id, run_id) REFERENCES task_run(owner_id, id),
    CONSTRAINT task_wait_owner_id_run_id_step_id_fkey FOREIGN KEY (owner_id, run_id, step_id) REFERENCES task_step(owner_id, run_id, id)
);
CREATE UNIQUE INDEX one_active_wait ON task_wait (run_id)
    WHERE (phase IN ('PENDING', 'SUBSCRIBED'));
CREATE UNIQUE INDEX one_review_per_run ON task_wait (run_id)
    WHERE kind = 'REVIEW';
CREATE INDEX wait_due ON task_wait (phase, expires_at);
CREATE INDEX wait_run ON task_wait (owner_id, run_id);

CREATE TABLE task_inbox (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    event_id BIGINT NOT NULL,
    consumed BOOLEAN DEFAULT false NOT NULL,
    consumer TEXT NOT NULL,
    kind TEXT NOT NULL,
    correlation TEXT NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    CONSTRAINT task_inbox_consumer_event_id_key UNIQUE (consumer, event_id)
);
CREATE INDEX signal_match ON task_inbox (owner_id, kind, correlation);

CREATE TABLE task_outbox (
    id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    run_id BIGINT,
    event_no BIGINT,
    kind TEXT NOT NULL,
    correlation TEXT NOT NULL,
    delivered BOOLEAN DEFAULT false NOT NULL,
    create_at TIMESTAMPTZ DEFAULT clock_timestamp() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    CONSTRAINT task_outbox_run_id_event_no_key UNIQUE (run_id, event_no),
    CONSTRAINT task_outbox_owner_id_run_id_fkey FOREIGN KEY (owner_id, run_id) REFERENCES task_run(owner_id, id) DEFERRABLE INITIALLY DEFERRED
);
CREATE INDEX pending_delivery ON task_outbox (create_at, id)
    WHERE (NOT delivered);

CREATE TABLE task_progress (
    id BIGINT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    business_key TEXT NOT NULL,
    data JSONB NOT NULL,
    version BIGINT DEFAULT 0 NOT NULL,
    create_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    update_at TIMESTAMPTZ DEFAULT now() NOT NULL,
    CONSTRAINT task_progress_owner_id_task_id_business_key_key UNIQUE (owner_id, task_id, business_key),
    CONSTRAINT task_progress_owner_id_task_id_fkey FOREIGN KEY (owner_id, task_id) REFERENCES task(owner_id, id)
);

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
CREATE INDEX agent_connector_sources ON agent_connector(owner_id,source_id);
CREATE UNIQUE INDEX gateway_call_trace ON gateway_call(trace_id) WHERE trace_id IS NOT NULL;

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

-- 补齐跨表的前向引用。

ALTER TABLE model_connector
    ADD CONSTRAINT model_connector_owner_id_id_revision_id_fkey FOREIGN KEY (owner_id, id, revision_id) REFERENCES model_connector_revision(owner_id, connector_id, id);
ALTER TABLE device_capability
    ADD CONSTRAINT device_capability_owner_id_grant_id_fkey FOREIGN KEY (owner_id, grant_id) REFERENCES permission_grant(owner_id, id);
ALTER TABLE agent_definition
    ADD CONSTRAINT agent_definition_owner_id_id_current_version_id_fkey FOREIGN KEY (owner_id, id, current_version_id) REFERENCES agent_version(owner_id, agent_id, id);
ALTER TABLE gateway_call
    ADD CONSTRAINT gateway_call_owner_id_run_id_fkey FOREIGN KEY (owner_id, run_id) REFERENCES task_run(owner_id, id);
ALTER TABLE task_proposal
    ADD CONSTRAINT task_proposal_owner_id_run_id_fkey FOREIGN KEY (owner_id, run_id) REFERENCES task_run(owner_id, id);

-- 事件与状态在同一事务写入，历史快照及已发布版本不可覆盖。

CREATE FUNCTION emit_task_event() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_TABLE_NAME = 'task_run' THEN
        IF TG_OP = 'UPDATE' AND NEW.state = OLD.state THEN RETURN NEW; END IF;
        NEW.event_no := CASE WHEN TG_OP = 'INSERT' THEN 1 ELSE OLD.event_no + 1 END;
        INSERT INTO task_outbox(owner_id,run_id,event_no,kind,correlation)
        VALUES(NEW.owner_id,NEW.id,NEW.event_no,NEW.state,NEW.id::text);
    ELSIF TG_TABLE_NAME IN ('task_step','step_attempt') THEN
        IF TG_OP = 'UPDATE' AND NEW.status = OLD.status THEN RETURN NEW; END IF;
        INSERT INTO task_outbox(owner_id,kind,correlation)
        VALUES(NEW.owner_id,upper(TG_TABLE_NAME)||'_'||NEW.status,NEW.run_id::text);
    ELSIF TG_TABLE_NAME = 'task' THEN
        IF TG_OP = 'UPDATE' AND NEW.state = OLD.state THEN RETURN NEW; END IF;
        INSERT INTO task_outbox(owner_id,kind,correlation) VALUES(NEW.owner_id,'TASK_'||NEW.state,NEW.id::text);
    ELSE
        IF TG_OP = 'UPDATE' AND NEW.phase = OLD.phase THEN RETURN NEW; END IF;
        INSERT INTO task_outbox(owner_id,kind,correlation) VALUES(NEW.owner_id,'WAIT_'||NEW.phase,NEW.run_id::text);
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION protect_execution_history() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'Execution history is immutable' USING ERRCODE = '23514';
END;
$$;

CREATE FUNCTION reject_agent_version_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'Published agent versions are immutable' USING ERRCODE = '23514';
END;
$$;

CREATE FUNCTION verify_step_revision() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM task_run WHERE id=NEW.run_id AND owner_id=NEW.owner_id
                   AND plan_version=NEW.plan_version) THEN
        RAISE EXCEPTION 'Invalid step revision' USING ERRCODE = '23503';
    END IF;
    RETURN NEW;
END;
$$;

-- 步骤版本延迟到提交时校验，以允许同一事务推进动态计划。

CREATE TRIGGER attempt_event AFTER INSERT OR UPDATE OF status ON step_attempt
    FOR EACH ROW EXECUTE FUNCTION emit_task_event();

CREATE TRIGGER immutable_agent_version BEFORE DELETE OR UPDATE ON agent_version
    FOR EACH ROW EXECUTE FUNCTION reject_agent_version_change();

CREATE TRIGGER immutable_plan BEFORE DELETE OR UPDATE ON plan_version
    FOR EACH ROW EXECUTE FUNCTION protect_execution_history();

CREATE TRIGGER immutable_task_revision BEFORE DELETE OR UPDATE ON task_revision
    FOR EACH ROW EXECUTE FUNCTION protect_execution_history();

CREATE TRIGGER run_event BEFORE INSERT OR UPDATE OF state ON task_run
    FOR EACH ROW EXECUTE FUNCTION emit_task_event();

CREATE TRIGGER step_event AFTER INSERT OR UPDATE OF status ON task_step
    FOR EACH ROW EXECUTE FUNCTION emit_task_event();

CREATE CONSTRAINT TRIGGER step_revision AFTER INSERT ON task_step DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION verify_step_revision();

CREATE TRIGGER task_event AFTER INSERT OR UPDATE OF state ON task
    FOR EACH ROW EXECUTE FUNCTION emit_task_event();

CREATE TRIGGER wait_event AFTER INSERT OR UPDATE OF phase ON task_wait
    FOR EACH ROW EXECUTE FUNCTION emit_task_event();

CREATE TRIGGER protect_run_history BEFORE UPDATE ON task_run FOR EACH ROW
    WHEN ((OLD.state IN ('SUCCEEDED','FAILED','CANCELLED') AND NEW.state <> OLD.state)
          OR NEW.version_snapshot IS DISTINCT FROM OLD.version_snapshot
          OR NEW.request_hash IS DISTINCT FROM OLD.request_hash
          OR (NEW.owner_id, NEW.task_id, NEW.trigger_key) <> (OLD.owner_id, OLD.task_id, OLD.trigger_key))
    EXECUTE FUNCTION protect_execution_history();

CREATE TRIGGER protect_step_history BEFORE UPDATE ON task_step FOR EACH ROW
    WHEN ((OLD.status IN ('SUCCEEDED','FAILED','CANCELLED') AND NEW.status <> OLD.status)
          OR NEW.input IS DISTINCT FROM OLD.input OR NEW.executor_ref <> OLD.executor_ref)
    EXECUTE FUNCTION protect_execution_history();

CREATE TRIGGER guard_run_revision BEFORE UPDATE OF plan_version ON task_run FOR EACH ROW
    WHEN (NEW.plan_version <> OLD.plan_version AND
         (NOT jsonb_exists(OLD.version_snapshot, 'dynamic') OR NEW.plan_version <> OLD.plan_version + 1
          OR OLD.state IN ('SUCCEEDED','FAILED','CANCELLED')))
    EXECUTE FUNCTION protect_execution_history();

CREATE TRIGGER guard_step_revision BEFORE UPDATE OF plan_version ON task_step FOR EACH ROW
    WHEN (NEW.plan_version <> OLD.plan_version) EXECUTE FUNCTION protect_execution_history();
