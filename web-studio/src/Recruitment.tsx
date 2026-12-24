import { Button, Form, Input, Popconfirm, Select, Tag } from 'antd'
import { api, refresh, useList } from './api'
import { CopyText, Fail, useAction } from './ui'

type Item = {
  id: string; version: number; kind: 'JOB' | 'HR'; external: string; thread: string
  body: string; status: string; evidence: string; draft: string; receipt: string
}
type RecordInput = { id: string; thread: string; body: string; job?: string }

const status: Record<string, string> = {
  SENT: '模拟已发送', SKIPPED: '已跳过', LIMIT: '等待额度或授权', PENDING: '等待本人审批',
  REJECTED: '已拒绝', HANDOFF: '已由本人接管', DRAFT: '待本人处理',
}

export function Recruitment({ task, mock, active, allowed }: {
  task: string; mock: boolean; active: boolean; allowed: boolean
}) {
  const path = 'tasks/' + task + '/recruitment'
  const rows = useList<Item>(path, 5000)
  const { busy, run } = useAction()
  const [job] = Form.useForm<RecordInput>()
  const [message] = Form.useForm<RecordInput>()
  const contacted = rows.data?.filter(r => r.kind === 'JOB' && ['SENT', 'HANDOFF'].includes(r.status)) ?? []
  const update = (suffix: string, body: unknown, revision?: number) => run(suffix, async () => {
    try {
      await api(path + suffix, { body, revision })
      if (suffix === '/import') job.resetFields()
      if (suffix === '/messages') message.resetFields()
    } finally {
      await Promise.all([rows.refetch(), refresh('tasks/' + task, 'tasks/' + task + '/runs')])
    }
  })
  function fields(hr: boolean) {
    const form = hr ? message : job
    return <Form form={form} layout="vertical" onFinish={v => {
      if (!hr) return update('/import', [v])
      const original = contacted.find(r => r.external === v.job)
      if (original) return update('/messages', { ...v, thread: original.thread })
    }}>
      {hr ? <Form.Item name="job" label="原岗位与会话" rules={[{required:true}]}>
        <Select options={contacted.map(r => ({ value: r.external, label: r.external + ' · ' + r.thread }))}/>
      </Form.Item> : <Form.Item name="thread" label="会话编号" rules={[{required:true, pattern:/^[a-zA-Z0-9_-]{1,60}$/}]}>
        <Input placeholder="使用脱敏编号，例如 hr1"/>
      </Form.Item>}
      <Form.Item name="id" label={hr ? '消息编号' : '岗位编号'} rules={[{required:true, pattern:/^[a-zA-Z0-9_-]{1,60}$/}]}>
        <Input placeholder="同一条记录请沿用原编号"/>
      </Form.Item>
      <Form.Item name="body" label={hr ? '消息内容' : '岗位描述'} rules={[{required:true, whitespace:true}]}>
        <Input.TextArea maxLength={4000} rows={3} placeholder={hr ? '只填写有权使用的脱敏内容' : '例如 重庆 Java 后端 混合 25-35K'}/>
      </Form.Item>
      <Button disabled={!!busy} htmlType="submit">{hr ? '处理消息' : '导入并匹配'}</Button>
    </Form>
  }
  return <section className="panel">
    <h3>{mock ? '合成招聘站 · demo' : '人工导入与草稿'}</h3>
    <p>{mock ? (allowed ? '仅在合成站模拟沟通，不联系真实招聘方。' : '已撤销模拟发送权限。')
      : '未接入招聘平台。只导入本人有权使用的内容，核对草稿后自行处理。接管不会向平台发送消息。'}</p>
    {active && mock && allowed && <Popconfirm title="撤销本任务的模拟发送权限？" onConfirm={() => update('/revoke', {})}>
      <Button danger disabled={!!busy}>撤销模拟发送</Button>
    </Popconfirm>}
    {active && !mock && <details><summary>导入岗位</summary>{fields(false)}</details>}
    {active && contacted.length > 0 && <details><summary>{mock ? '注入合成 HR 消息' : '导入 HR 消息'}</summary>{fields(true)}</details>}
    {rows.isError && <Fail query={rows}/>}
    {rows.data?.map(r => <article key={r.id}>
      <hr/>
      <strong>{r.kind === 'JOB' ? '岗位' : '消息'} {r.external} · {r.thread}</strong> <Tag>{status[r.status] ?? r.status}</Tag>
      <p>{r.body}</p><small>{r.evidence}</small>
      {r.draft && <p>{r.draft}<CopyText text={r.draft}/></p>}
      {r.receipt && <small>合成回执 {r.receipt}</small>}
      {active && ['PENDING','DRAFT'].includes(r.status) && <div className="row">
        {mock && allowed && <Button disabled={!!busy} onClick={() => update('/' + r.id + '/decision', {action:'APPROVE'},r.version)}>批准模拟发送</Button>}
        <Button disabled={!!busy} onClick={() => update('/' + r.id + '/decision', {action:'HANDOFF'},r.version)}>本人接管</Button>
        <Button disabled={!!busy} onClick={() => update('/' + r.id + '/decision', {action:'REJECT'},r.version)}>拒绝</Button>
      </div>}
    </article>)}
  </section>
}
