--liquibase formatted sql

--changeset babata:019-dynamic dbms:postgresql
-- 运行指向最新轮次，历史步骤保留创建时的版本和账户归属。
ALTER TABLE task_step DROP CONSTRAINT task_step_owner_id_run_id_plan_version_fkey,
    ADD FOREIGN KEY (owner_id, run_id) REFERENCES task_run(owner_id, id),
    ADD CHECK (plan_version > 0);

--changeset babata:019-version-guard dbms:postgresql
-- 普通运行不能切换版本，动态运行只能单调递增。已有步骤的版本不可改写。
CREATE TRIGGER guard_run_revision BEFORE UPDATE OF plan_version ON task_run FOR EACH ROW
    WHEN (NEW.plan_version <> OLD.plan_version AND
         (NOT jsonb_exists(OLD.version_snapshot, 'dynamic') OR NEW.plan_version <> OLD.plan_version + 1
          OR OLD.state IN ('SUCCEEDED','FAILED','CANCELLED')))
    EXECUTE FUNCTION protect_execution_history();
CREATE TRIGGER guard_step_revision BEFORE UPDATE OF plan_version ON task_step FOR EACH ROW
    WHEN (NEW.plan_version <> OLD.plan_version) EXECUTE FUNCTION protect_execution_history();
CREATE INDEX render_due ON task_step(due_at,id) WHERE status='WAITING_EVENT';

--changeset babata:019-step-version dbms:postgresql splitStatements:false
-- Hibernate 可能先插入新步骤再更新运行版本，因此在提交时校验新步骤。
CREATE FUNCTION verify_step_revision() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM task_run WHERE id=NEW.run_id AND owner_id=NEW.owner_id
                   AND plan_version=NEW.plan_version) THEN
        RAISE EXCEPTION 'Invalid step revision' USING ERRCODE = '23503';
    END IF;
    RETURN NEW;
END;
$$;

--changeset babata:019-version-trigger dbms:postgresql
CREATE CONSTRAINT TRIGGER step_revision AFTER INSERT ON task_step
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_step_revision();
