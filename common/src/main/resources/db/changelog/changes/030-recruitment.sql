--liquibase formatted sql

--changeset babata:030-recruitment dbms:postgresql
-- 保留 P3 数据，新增业务键作用域和模拟站回执。
ALTER TABLE recruitment_item ADD COLUMN receipt TEXT, ADD COLUMN contact_day DATE;
CREATE INDEX recruitment_task_history ON recruitment_item(owner_id,task_id,id);
CREATE UNIQUE INDEX recruitment_receipt ON recruitment_item(receipt) WHERE receipt IS NOT NULL;
-- 同一用户可持有多个任务，不同任务可以使用相同的脱敏会话编号。
DROP INDEX thread_serial;
CREATE UNIQUE INDEX thread_serial ON recruitment_item(owner_id,task_id,thread_id) WHERE status='PENDING';
