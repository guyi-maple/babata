--liquibase formatted sql

--changeset babata:020-flowgram dbms:postgresql
-- 后台轮询只扫描各执行器正在等待或需要补发取消的步骤。
CREATE INDEX task_step_external_due ON task_step(executor_ref, reason, due_at, id)
    WHERE reason IS NOT NULL;
CREATE INDEX task_step_live_lease ON task_step(lease_until, owner_id)
    WHERE lease_until IS NOT NULL;
--rollback DROP INDEX task_step_live_lease;
--rollback DROP INDEX task_step_external_due;
