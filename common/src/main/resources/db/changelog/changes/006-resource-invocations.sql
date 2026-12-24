-- 原调用与发布修订保持不变，资源调用另存实际目标版本。
ALTER TABLE gateway_call
    ADD COLUMN principal_id BIGINT REFERENCES account(id),
    ADD COLUMN resource_id BIGINT,
    ADD COLUMN capability_definition_id BIGINT,
    ADD COLUMN resource_revision BIGINT,
    ADD COLUMN trace_id TEXT,
    ADD COLUMN duration_ms BIGINT,
    ADD COLUMN error_code TEXT,
    ADD FOREIGN KEY (owner_id,resource_id) REFERENCES resource(owner_id,id),
    ADD FOREIGN KEY (owner_id,capability_definition_id) REFERENCES capability_definition(owner_id,id);
CREATE UNIQUE INDEX gateway_call_trace ON gateway_call(trace_id) WHERE trace_id IS NOT NULL;
