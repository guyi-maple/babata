--liquibase formatted sql

--changeset babata:031-workflow-receipts dbms:postgresql
-- 创建回执仍然唯一，同一已发布任务允许接受多次单独确认的运行请求。
DROP INDEX task_creation_receipt;
CREATE UNIQUE INDEX task_creation_receipt ON task_proposal(owner_id,task_id)
    WHERE COALESCE(content #>> '{constraints,scope}', '') NOT IN ('CONTROL', 'PUBLISHED');
CREATE UNIQUE INDEX task_run_receipt ON task_proposal(owner_id,run_id)
    WHERE (content #>> '{constraints,scope}') = 'PUBLISHED';
