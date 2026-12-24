-- 同一 subject 分属不同 issuer，目标库故意交换两个账户编号。
DO $$
BEGIN
    IF (SELECT count(*) FROM task WHERE state='PAUSED' AND policy_snapshot @> '{"retired":true}')<>2
       OR (SELECT count(*) FROM task_archive_entry)<>12
       OR EXISTS (SELECT FROM task_archive_entry WHERE (owner_id,task_id) NOT IN ((1,20),(2,10))
            OR data->>'sha256' IS DISTINCT FROM encode(sha256(convert_to((data->'record')::text,'UTF8')),'hex'))
       OR NOT EXISTS (SELECT FROM task_archive_entry WHERE owner_id=2 AND data#>>'{record,receipt}'='receipt-1')
       OR NOT EXISTS (SELECT FROM task_archive_entry WHERE owner_id=1 AND source_key='artifact:1'
           AND data#>>'{record,sha256}'=encode(sha256('abc'),'hex'))
       OR NOT EXISTS (SELECT FROM task_archive_entry WHERE data#>>'{record,operation_key}'='original'
           AND data#>>'{record,status}'='UNKNOWN' AND data#>>'{record,digest}'='old-hash')
       OR NOT EXISTS (SELECT FROM task_archive_entry WHERE data#>>'{record,trigger_key}'='once')
       OR EXISTS (SELECT FROM task_trigger) OR EXISTS (SELECT FROM task_run)
       OR EXISTS (SELECT FROM task_wait) OR EXISTS (SELECT FROM permission_grant)
       OR EXISTS (SELECT FROM task_outbox) OR EXISTS (SELECT FROM gateway_call)
       OR EXISTS (SELECT FROM gateway_publication)
    THEN RAISE EXCEPTION '历史数量、摘要、账户、操作键或执行隔离不符合预期'; END IF;
END $$;
