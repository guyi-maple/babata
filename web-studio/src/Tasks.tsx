import { useEffect, useRef, useState } from 'react'
import { Button, Form, Input, InputNumber, Modal, Popconfirm, Select, Spin, Tag } from 'antd'
import { useQuery } from '@tanstack/react-query'
import { ArrowLeft, CalendarClock, ChevronRight, CircleCheck, ListChecks, Play, Plus, ShieldCheck } from 'lucide-react'
import { api, auth, cache, refresh, request, useList, type Agent } from './api'
import { CopyText, Fail, Header, time, useAction } from './ui'
import { labels, terminal, readUpdates } from './taskState'
import type { Go } from './Workspace'
import './tasks.css'

type Task = {
  id: string; objective: string; executor: string; version: number; state: string; nextFireAt?: string
  policy: { cron?: string; timezone?: string; target?: string; waitType?: string; correlation?: string }
}
type History = { runId: string; createdAt: string; state: string; usedTokens: number }
type Run = History & {
  taskId: string; text?: string; deadline: string; planVersion: number; kind: string; agentVersionId?: string
  write: boolean; retryable: boolean; tokenBudget: number | null; reservedTokens: number
}
type Step = { logicalStepId: string; state: string; reason?: string; partialText?: string; text?: string; attemptNo: number; retryAt?: string }
type Node = { confirmation?: string; id: string; type: string; parents: string[]; executor: string; state: string }
type Approval = {
  id: string; runId: string; status: string; operation: string; target: string; expiresAt: string
  version: number; payloadHash: string; text: string; calls: number; result?: string; history: string[]
  grantId: string; invocationId: string; risk: string
}
const kind = (t: Task) => t.executor === 'meeting.record@1' ? '会议纪要' : t.executor === 'browser.recruitment.mock@1' ? '求职模拟' : t.executor === 'teams' ? '团队' : t.executor === 'workflows' ? '工作流' :
  t.policy.cron ? '定时任务' : '手动任务'
const detail = (id: string) => 'task-' + id
const runRoute = (id: string) => 'run-' + id
function State({ value }: { value: string }) {
  const color = ['SUCCEEDED','ACTIVE','CONFIRMED'].includes(value) ? 'green' :
    ['FAILED','DENIED','REJECTED','EXPIRED'].includes(value) ? 'red' :
    ['WAITING_USER','WAITING_EVENT','RECONCILE','PENDING'].includes(value) ? 'gold' :
    ['QUEUED','RUNNING','APPROVED'].includes(value) ? 'purple' : 'default'
  return <Tag color={color}>{labels[value] || value}</Tag>
}

function Back({ go, id }: { go: Go; id?: string }) {
  return <Button type="text" className="taskBack" icon={<ArrowLeft size={16}/>} onClick={() => go('tasks', id && detail(id))}>
    {id ? '任务详情' : '全部任务'}
  </Button>
}

export function Tasks({ route, go }: { route: string; go: Go }) {
  const [page, id] = route.split('-')
  if (id && page === 'run') return <RunView id={id} go={go}/>
  if (id && page === 'task') return <TaskView id={id} go={go}/>
  return <TaskList go={go}/>
}

function TaskList({ go }: { go: Go }) {
  const tasks = useList<Task>('tasks', 10000)
  const [creating, setCreating] = useState(false)
  const [filter, setFilter] = useState('')
  const rows = tasks.data?.filter(t => !filter || t.state === filter).reverse()
  return <>
    <Header title="任务中心" sub="手动运行或按计划执行，离开工作台后任务仍会继续。">
      <div className="row">
        <Button onClick={() => go('jobs')}>求职模拟</Button>
        <Button type="primary" icon={<Plus size={16}/>} onClick={() => setCreating(true)}>新建任务</Button>
      </div>
    </Header>
    <div className="taskFilters">{[['','全部'],['ACTIVE','已启用'],['PAUSED','已暂停']].map(([key, label]) =>
      <button key={key} aria-pressed={filter === key} onClick={() => setFilter(key)}>{label}</button>)}</div>
    {tasks.isError ? <Fail query={tasks}/> : !rows ? <Spin/> : !rows.length ?
      <div className="panel empty"><ListChecks/><h3>{filter ? '没有符合条件的任务' : '还没有任务'}</h3>
        <p>{filter ? '切换筛选条件查看其他任务。' : '选择已发布的 Agent，创建第一个任务。'}</p></div> :
      <div className="panel list">{rows.map(t =>
        <button key={t.id} className="item row taskRow" onClick={() => go('tasks', detail(t.id))}>
          <span className="tile">{t.policy.cron ? <CalendarClock/> : <ListChecks/>}</span>
          <span className="grow"><strong>{t.objective}</strong><small>{kind(t)} · {t.policy.cron || t.executor}</small></span>
          <State value={t.state}/><ChevronRight size={16}/>
        </button>)}</div>}
    {creating && <CreateTask go={go} close={() => setCreating(false)}/>}
  </>
}

type Draft = { tokenBudget?: number | null; agentId: string; objective: string; schedule: string; cron?: string; timezone?: string; target?: string; mode?: string }
function CreateTask({ go, close }: { go: Go; close: () => void }) {
  const agents = useList<Agent>('agents', 15000)
  const { run, busy } = useAction()
  const [form] = Form.useForm<Draft>()
  const timed = Form.useWatch('schedule', form) === 'cron'
  const writing = Form.useWatch('mode', form) === 'write'
  const published = agents.data?.filter(a => a.currentVersionId)
  const submit = (values: Draft) => run('create', async () => {
    const options = { ...(timed ? { cron: values.cron, timezone: values.timezone } : {}),
      ...(writing ? { target: values.target } : {}) }
    const { id } = await api<Task>('tasks', { body: { agentId: values.agentId, objective: values.objective, tokenBudget: values.tokenBudget ?? undefined, options } })
    await refresh('tasks')
    go('tasks', detail(id))
  }, '任务已创建')
  return <Modal title="新建任务" open onCancel={close} onOk={() => form.submit()} okText="创建任务"
    confirmLoading={!!busy} okButtonProps={{ disabled: !published?.length }}>
    {agents.isError ? <Fail query={agents}/> : !published ? <Spin/> : !published.length ?
      <Button onClick={() => go('agents')}>前往工作室发布 Agent</Button> :
      <Form form={form} layout="vertical" onFinish={submit} initialValues={{ schedule: 'manual', mode: 'normal',
        cron: '0 0 9 * * MON-FRI', timezone: Intl.DateTimeFormat().resolvedOptions().timeZone }}>
        <Form.Item name="objective" label="任务目标" rules={[{ required: true, whitespace: true }]}>
          <Input.TextArea rows={2} maxLength={2000} placeholder="例如，整理当天的会议要点"/>
        </Form.Item>
        <Form.Item name="agentId" label="执行 Agent" rules={[{ required: true }]}>
          <Select virtual={false} placeholder="选择已发布的 Agent" options={published.map(a => ({ value: a.id, label: a.name }))}/>
        </Form.Item>
        <Form.Item name="schedule" label="触发方式"><Select options={[
          { value:'manual', label:'手动 · 单次运行' }, { value:'cron', label:'定时 · 持续运行' }]}/></Form.Item>
        {timed && <>
          <Form.Item name="cron" label="Cron 表达式" extra="秒 分 时 日 月 周。默认周一至周五 09:00，以任务目标作为输入。"
            rules={[{ required: true, pattern: /^\S+(\s+\S+){5}$/, message:'请填写六个字段' }]}><Input/></Form.Item>
          <Form.Item name="timezone" label="IANA 时区" rules={[{ required: true }]}><Input/></Form.Item>
        </>}
        <Form.Item name="tokenBudget" label="每次运行 Token 上限" rules={[
          { type: 'integer', min: 1, max: 131072, message: '请输入 1 到 131072 之间的整数，或留空' },
        ]}>
          <InputNumber style={{ width: '100%' }} placeholder="不限额（可选）"/>
        </Form.Item>
        <Form.Item name="mode" label="执行前操作"><Select options={[
          { value:'normal', label:'直接执行' }, { value:'write', label:'审批后模拟发布' }]}/></Form.Item>
        {writing && <Form.Item name="target" label="发布目标" extra="所选 Agent 需已发布 mock.write@1 权限。每次运行均需审批。"
          rules={[{ required: true, whitespace: true }]}><Input maxLength={256}/></Form.Item>}
      </Form>}
  </Modal>
}

function TaskView({ id, go }: { id: string; go: Go }) {
  const path = 'tasks/' + id
  const task = useQuery({ queryKey:[path], queryFn:() => api<Task>(path), refetchInterval: 5000 })
  const history = useList<History>(path + '/runs', 3000)
  const { busy, run } = useAction()
  const [text, setText] = useState('')
  const key = useRef(crypto.randomUUID())
  const t = task.data
  if (task.isError) return <Fail query={task}/>
  if (!t) return <Spin/>
  const active = t.state === 'ACTIVE'
  const toggle = () => run('state', async () => {
    try { await api(path + (active ? '/pause' : '/activate'), { body:{}, revision:t.version }) }
    finally { await refresh(path, 'tasks') }
  })
  const launch = () => run('start', async () => {
    const result = await api<Run>(path + '/runs', { body:{ text }, key:key.current })
    void refresh(path + '/runs')
    go('tasks', runRoute(result.runId))
  })
  return <>
    <Back go={go}/>
    <Header title={t.objective} sub={kind(t) + ' · ' + t.executor}>
      <div className="row"><State value={t.state}/>
        {t.executor === 'meeting.record@1' ? <Button onClick={() => go('meetings')}>管理会议</Button> : t.executor === 'browser.recruitment.mock@1' ? <Button onClick={() => go('jobs')}>管理模拟任务</Button> : <Button loading={busy === 'state'} disabled={!!busy} onClick={toggle}>{active ? '暂停任务' : '恢复任务'}</Button>}
      </div>
    </Header>
    {t.policy.cron && <div className="panel row"><CalendarClock/><div className="grow">
      <strong>{t.policy.cron} · {t.policy.timezone}</strong>
      <p>{active && t.nextFireAt ? '下次触发 ' + time(t.nextFireAt) : '定时触发已暂停'}</p>
    </div></div>}
    {!active && <p className="taskNote">已暂停后续触发，正在进行的运行不受影响。</p>}
    {active && t.executor.startsWith('agent:') && <div className="panel taskStart">
      <label htmlFor="run-input">本次输入</label>
      {t.policy.target && <p>审批后模拟发布至 {t.policy.target}</p>}
      <Input.TextArea id="run-input" rows={3} value={text} maxLength={32000} placeholder={t.objective}
        onChange={e => { setText(e.target.value); key.current = crypto.randomUUID() }}/>
      <Button type="primary" disabled={!text.trim() || !!busy} loading={busy === 'start'} onClick={launch}
        icon={<Play size={15}/>}>立即运行</Button>
    </div>}
    <h3>运行历史</h3>
    {history.isError ? <Fail query={history}/> : !history.data ? <Spin/> : !history.data.length ?
      <div className="panel empty">还没有运行记录</div> :
      <div className="panel list">{history.data.map(h =>
        <button className="item row taskRow" key={h.runId} onClick={() => go('tasks', runRoute(h.runId))}>
          <span className="grow">{time(h.createdAt)}<small>运行 {h.runId}</small></span>
          <span>{h.usedTokens} Token</span><State value={h.state}/><ChevronRight size={16}/>
        </button>)}</div>}
  </>
}

function useUpdates(id: string, done: boolean) {
  const [offline, setOffline] = useState(false)
  useEffect(() => {
    if (done) return
    const controller = new AbortController()
    const signal = controller.signal
    const cursor = 'studio-event:' + auth.subject + ':' + id
    let timer: number
    async function connect() {
      try {
        const last = Number(sessionStorage.getItem(cursor) || '0')
        const res = await request('runs/' + id + '/events', { stream: true, signal, after: String(last) })
        if (!res.body) throw Error()
        setOffline(false)
        await readUpdates(res.body, last, e => {
          sessionStorage.setItem(cursor, String(e.sequence))
          void cache.invalidateQueries({ queryKey: ['run', id] })
        })
      } catch {
        if (!signal.aborted) setOffline(true)
      }
      if (!signal.aborted) timer = window.setTimeout(connect, 1800)
    }
    void connect()
    return () => { controller.abort(); clearTimeout(timer) }
  }, [id, done])
  return offline && !done
}

function RunView({ id, go }: { id: string; go: Go }) {
  const path = 'runs/' + id
  const { busy, run } = useAction()
  const q = useQuery<{status: Run; tree?: Node[]; steps: Step[]; receipt?: Approval}>({
    queryKey: ['run', id], staleTime: 0,
    refetchInterval: query => terminal(query.state.data?.status.state) ? false : 2400,
    queryFn: async ({ signal }) => {
      const status = await api<Run>(path, { signal })
      const [steps, tree] = await Promise.all([
        api<Step[]>(path + '/steps', { signal }),
        ['agent', 'device'].includes(status.kind) ? undefined : api<Node[]>(path + '/tree', { signal }),
      ])
      const audit = status.write && (!tree || tree.some(n => n.type === 'APPROVAL' && n.state !== 'BLOCKED'))
      const receipt = audit ? await api<Approval>(path + '/audit', { signal }).catch(error => {
        if (error.status !== 404) throw error
        return undefined
      }) : undefined
      return { status, steps, tree, receipt }
    },
  })
  const offline = useUpdates(id, terminal(q.data?.status.state))
  if (!q.data) return <><Back go={go}/>{q.isError ? <Fail query={q}/> : <Spin/>}</>
  const { status: r, steps, tree, receipt } = q.data
  const nodes = tree ?? steps.map(s => ({ id:s.logicalStepId, state:s.state, type:r.kind === 'device' ? 'DEVICE' : 'AGENT', parents:[], executor:r.agentVersionId }))
  const cancel = () => run('cancel', async () => {
    await api(path + '/cancel', { body: {}, key: crypto.randomUUID() })
    await q.refetch()
    await refresh('approvals', 'tasks/' + r.taskId + '/runs')
  })
  const retry = () => run('retry', async () => {
    const next = await api<Run>(path + '/retry', { body:{} })
    go('tasks', runRoute(next.runId))
  })
  return <>
    <Back go={go} id={r.taskId}/>
    <Header title="运行详情" sub={'运行 ' + id + ' · 截止 ' + time(r.deadline)}>
      <div className="row"><State value={r.state}/>
        {!terminal(r.state) && r.state !== 'CANCEL_REQUESTED' &&
          <Popconfirm title="取消本次运行？" description="已完成的外部操作不会撤回。" onConfirm={cancel} okText="确认取消" cancelText="返回">
            <Button danger loading={busy === 'cancel'}>取消运行</Button>
          </Popconfirm>}
        {r.retryable && <Button type="primary" onClick={retry} loading={!!busy}>重试运行</Button>}
      </div>
    </Header>
    {(offline || q.isError) && <p role="status">连接中断，正在重新同步。当前显示上次获取的状态。</p>}
    <div className="panel taskStats">
      {[[ '已用 Token', r.usedTokens ], ['预留 Token', r.reservedTokens], ['总预算', r.tokenBudget]].map(([label, value]) =>
        <div key={label}><small>{label}</small><strong>{value == null ? '不限额' : Number(value).toLocaleString()}</strong></div>)}
    </div>
    {receipt && <section className="panel taskNote">
      <div className="row"><ShieldCheck size={18}/><strong className="grow">{receipt.operation === 'feishu.minutes@1' && receipt.target !== 'mock-folder' && receipt.target !== 'mock-other' ? '飞书发布' : '模拟发布'} · {receipt.target}</strong><State value={receipt.status}/></div>
      <p>实际调用 {receipt.calls} 次 · 调用号 {receipt.invocationId}</p>
      {receipt.history.includes('WAIT_RECONCILE') && <p>超时对账 · {receipt.status === 'CONFIRMED' ? '回执已确认' : labels[receipt.status]}</p>}
      {receipt.status === 'PENDING' && <Button type="primary" onClick={() => go('approvals', runRoute(id))}>核对并审批</Button>}
    </section>}
    <h3>执行计划 <small>{r.kind === 'agent' ? 'Agent 版本 ' + r.agentVersionId :
      r.kind === 'device' ? '设备任务' : (r.kind === 'teams' ? '团队' : '工作流') + ' V' + r.planVersion}</small></h3>
    <div className="panel list">{nodes.map((n, index) => {
      const step = steps.find(s => s.logicalStepId === n.id)
      const reason = step?.reason
      return <article className="item taskStep" key={n.id}>
        <span className="taskIndex">{index + 1}</span>
        <div className="grow">
          <div className="row"><strong className="grow">{n.id} · {labels[n.type] || n.type}</strong>
            <State value={reason === 'NOT_SELECTED' ? reason : step?.state || n.state}/></div>
          {n.parents.length > 0 && <p>前序 · {n.parents.join('、')}</p>}
          {tree && <p>{n.executor}</p>}
          {'confirmation' in n && n.confirmation && <Button disabled={!!busy} onClick={()=>run('confirm',async()=>{
            await api('signals',{body:{correlation:n.confirmation}})
            await q.refetch()
          })}>确认采用本轮结果</Button>}
          {!!step?.attemptNo && <p>第 {step.attemptNo} 次执行</p>}
          {reason && reason !== 'NOT_SELECTED' && <p>{labels[reason] || reason} {step?.retryAt && time(step.retryAt)}</p>}
          {step?.partialText && <><small>部分结果</small><pre>{step.partialText}</pre></>}
          {step?.text && <pre>{step.text}</pre>}
          {step?.state==='SUCCEEDED' && step.text && ['comfy.image@1','blender.model@1','video.compose@1'].includes(n.executor ?? '') &&
            (['asset','qa'] as const).map(part => <Button key={part} disabled={!!busy} onClick={()=>run(part,async()=>{
              const res=await request('creative/'+step.text+'/'+part,{binary:true})
              const url=URL.createObjectURL(await res.blob())
              const link=document.createElement('a')
              link.href=url
              link.download=res.headers.get('Content-Disposition')?.split('filename=')[1]??part
              link.click()
              setTimeout(()=>URL.revokeObjectURL(url),60000)
            })}>{part==='asset'?'下载资产':'下载质检报告'}</Button>)}
        </div>
      </article>
    })}</div>
  </>
}

export function Approvals({ go, route }: { go: Go; route: string }) {
  const list = useList<Approval>('approvals', 3500)
  const [selected, select] = useState(route.replace(/^run-/, ''))
  const active = list.data?.find(a => a.runId === selected) ?? list.data?.[0]
  return <>
    <Header title="审批中心" sub="确认操作、目标和拟发送内容。批准仅对本次调用有效。"/>
    {list.isError ? <Fail query={list}/> : !list.data ? <Spin/> : !active ?
      <div className="panel empty"><CircleCheck/><h3>没有待审批的操作</h3><Button onClick={() => go('tasks')}>查看任务</Button></div> :
      <div className="approvalGrid">
        <div className="panel approvalList">{list.data.map(a =>
          <button key={a.id} aria-pressed={a.id === active.id} onClick={() => select(a.runId)}>
            <strong>{a.target}</strong><small>运行 {a.runId}</small>
          </button>)}</div>
        <Review key={active.id} id={active.runId} go={go}/>
      </div>}
  </>
}

function Review({ id, go }: { id:string; go:Go }) {
  const { busy, run } = useAction()
  const q = useQuery({ queryKey:['review',id], queryFn:() => api<Approval>('runs/' + id + '/audit'), staleTime:0 })
  const a = q.data
  if (q.isError) return <Fail query={q}/>
  if (!a) return <Spin/>
  const live = a.operation === 'feishu.minutes@1' && !a.target.startsWith('mock-')
  const expired = Date.parse(a.expiresAt) <= Date.now()
  const decide = (approved:boolean) => run('decision', async () => {
    try {
      await api('approvals/' + a.id + '/decision', {
        body: { approved, payloadHash: a.payloadHash }, revision: a.version,
      })
      if (a.operation === 'feishu.minutes@1') go('meetings')
      else go('tasks', runRoute(id))
    } finally {
      await Promise.all([refresh('approvals'), cache.invalidateQueries({ queryKey:['run',id] }), q.refetch()])
    }
  }, approved ? '已批准' : '已拒绝')
  return <article className="panel review">
    <div className="row"><ShieldCheck/><strong className="grow">{live ? '飞书发布 · 真实写入' : '模拟发布'}</strong><Tag color="orange">外部写入</Tag></div>
    <dl>
      <dt>操作</dt><dd>{a.operation}</dd>
      <dt>发布目标</dt><dd>{a.target}</dd>
      <dt>有效期至</dt><dd>{time(a.expiresAt)}</dd>
      <dt>授权编号</dt><dd>{a.grantId}</dd>
    </dl>
    <strong>拟发送内容</strong>
    <pre>{a.text}</pre>
    <details><summary>核对参数摘要</summary>{a.payloadHash}<CopyText text={a.payloadHash}/></details>
    <div className="reviewActions">
      {expired || a.status !== 'PENDING' ? <State value={expired ? 'EXPIRED' : a.status}/> :
        <>{[false,true].map(approve =>
          <Popconfirm key={String(approve)} title={approve ? (live ? '确认向此目录发布真实飞书文档？' : '批准向此目标模拟发布？') : '拒绝并结束这次运行？'}
            okText={approve ? '确认批准' : '确认拒绝'} cancelText="返回" onConfirm={() => decide(approve)}>
            <Button danger={!approve} type={approve ? 'primary' : 'default'} disabled={!!busy}>
              {approve ? '批准发布' : '拒绝发布'}
            </Button>
          </Popconfirm>)}</>}
    </div>
    <Button type="link" onClick={() => go('tasks', runRoute(id))}>查看运行详情</Button>
  </article>
}
