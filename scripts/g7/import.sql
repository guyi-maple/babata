-- 仅在停写副本执行。legacy 为 033 源快照，public 为已升级的目标库。
\set ON_ERROR_STOP on
BEGIN ISOLATION LEVEL REPEATABLE READ;
SET LOCAL search_path = pg_catalog, public;
SET LOCAL DateStyle = 'ISO, YMD';
SET LOCAL timezone = 'UTC';
LOCK TABLE public.task, public.task_archive_entry IN ACCESS EXCLUSIVE MODE;
-- 仅接受经旧版迁移完成的来源，不能省略旧库的最后一次隔离。
DO $$
BEGIN
    IF to_regclass('legacy.task_archive_entry') IS NULL OR
       EXISTS (SELECT FROM legacy.recruitment_plan WHERE NOT stopped)
    THEN RAISE EXCEPTION '请先在副本完成旧版 033 隔离'; END IF;
END $$;
CREATE TEMP TABLE mapped ON COMMIT DROP AS
SELECT t.id AS task_id,t.owner_id AS old_owner,a.id AS owner_id
FROM legacy.task t JOIN legacy.account s ON s.id=t.owner_id
LEFT JOIN public.account a USING (issuer,oidc_subject);
ALTER TABLE mapped ALTER owner_id SET NOT NULL, ADD PRIMARY KEY(task_id);

-- 同号任务必须来自同一份归档。禁止接管既有任务，也不生成可投递事件。
ALTER TABLE public.task DISABLE TRIGGER task_event;
INSERT INTO public.task(id,owner_id,objective,state,executor_ref,policy_snapshot,create_at,update_at)
SELECT t.id,m.owner_id,t.objective,
       CASE WHEN t.state IN ('COMPLETED','CANCELLED','ARCHIVED') THEN t.state ELSE 'PAUSED' END,
       'archive','{"retired":true,"source":"legacy033"}',t.create_at,t.update_at
FROM legacy.task t JOIN mapped m ON m.task_id=t.id
ON CONFLICT(id) DO NOTHING;
ALTER TABLE public.task ENABLE TRIGGER task_event;

CREATE TEMP TABLE evidence (
    old_owner bigint NOT NULL, task_id bigint NOT NULL, source_key text NOT NULL,
    body jsonb NOT NULL, PRIMARY KEY(task_id,source_key)
) ON COMMIT DROP;
INSERT INTO evidence SELECT owner_id,id,'task:'||id,to_jsonb(t) FROM legacy.task t;
DO $$
DECLARE src text;
BEGIN
    -- 仅导入固定清单。按运行回溯时同时约束所属账户。
    FOREACH src IN ARRAY ARRAY['task_revision','task_trigger','task_progress','task_run',
        'recruitment_plan','recruitment_item','meeting_record','device_command','task_proposal']
    LOOP
        EXECUTE format('INSERT INTO evidence SELECT x.owner_id,x.task_id,%L||x.id,to_jsonb(x)
            FROM legacy.%I x WHERE x.task_id IS NOT NULL',src||':',src);
    END LOOP;
    FOREACH src IN ARRAY ARRAY['task_step','step_attempt','checkpoint','task_wait','gateway_call']
    LOOP
        EXECUTE format('INSERT INTO evidence SELECT x.owner_id,r.task_id,%L||x.id,to_jsonb(x)
            FROM legacy.%I x JOIN legacy.task_run r ON (r.owner_id,r.id)=(x.owner_id,x.run_id)',
            src||':',src);
    END LOOP;
END $$;
INSERT INTO evidence
SELECT a.owner_id,m.task_id,'artifact:'||a.id,to_jsonb(a)
FROM legacy.artifact a JOIN legacy.meeting_record m ON (m.owner_id,m.id)=(a.owner_id,a.meeting_id)
UNION ALL
SELECT w.owner_id,r.task_id,'mock_receipt:'||x.id,to_jsonb(x)
FROM legacy.mock_receipt x JOIN legacy.task_wait w USING(invocation_id)
JOIN legacy.task_run r ON (r.owner_id,r.id)=(w.owner_id,w.run_id)
UNION ALL
SELECT i.owner_id,d.task_id,'capability_invocation:'||i.id,to_jsonb(i)
FROM legacy.capability_invocation i JOIN legacy.device_command d
ON (d.owner_id,d.invocation_id)=(i.owner_id,i.id);

-- jsonb 的规范表示用于复核，保留原始操作键，绝不把未决记录插入执行表。
CREATE TEMP VIEW incoming AS
SELECT m.owner_id,e.task_id,e.source_key,
       jsonb_build_object('source',e.source_key,'record',e.body,
          'sha256',encode(sha256(convert_to(e.body::text,'UTF8')),'hex')) AS data
FROM evidence e LEFT JOIN mapped m USING(old_owner,task_id);
INSERT INTO public.task_archive_entry(id,owner_id,task_id,source_key,data)
SELECT nextval('public.archive_import_id'),i.owner_id,i.task_id,i.source_key,i.data
FROM incoming i LEFT JOIN public.task_archive_entry a USING(owner_id,task_id,source_key)
WHERE a.id IS NULL ORDER BY i.task_id,i.source_key;
DO $$
BEGIN
    IF EXISTS (SELECT FROM mapped m JOIN public.task t ON t.id=m.task_id
        WHERE t.owner_id<>m.owner_id OR t.executor_ref<>'archive'
        OR t.policy_snapshot<>'{"retired":true,"source":"legacy033"}'::jsonb
        OR t.state NOT IN ('PAUSED','COMPLETED','CANCELLED','ARCHIVED'))
    OR EXISTS (SELECT FROM public.task_trigger t JOIN mapped USING(task_id) WHERE t.enabled)
    OR EXISTS (SELECT FROM incoming i FULL JOIN
        (SELECT a.* FROM public.task_archive_entry a JOIN mapped USING(owner_id,task_id)
         WHERE source_key IS NOT NULL) a USING(owner_id,task_id,source_key)
        WHERE i.data IS DISTINCT FROM a.data)
    THEN RAISE EXCEPTION '归档冲突或源数据变化，已中止'; END IF;
END $$;
SELECT owner_id,split_part(source_key,':',1) AS source,count(*) FROM incoming GROUP BY 1,2 ORDER BY 1,2;
COMMIT;
