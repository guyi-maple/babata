import { useRuntimeModel } from './useRuntimeModel'
import { useRef, useState } from 'react'
import { Button, Form, Input, InputNumber, Modal, Popconfirm, Select, Spin, Tag } from 'antd'
import { useQuery } from '@tanstack/react-query'
import { ArrowLeft, CalendarClock, ChevronRight, CircleCheck, ListChecks, Play, Plus, MessageCircle, ShieldCheck } from 'lucide-react'
import { api, ApiError, cache, refresh, useList, type AgentConnector } from './api'
import { CopyText, Fail, Header, time, useAction } from './ui'
import { useUpdates } from './useUpdates'
import { labels, terminal } from './taskState'
import type { Go } from './Workspace'
import { Workbench, CallView } from './Workbench'
import { Delivery, Attachment, Progress, useExpired, type Asset } from './DeliveryView'
import { expired, attachmentPath } from './delivery'
import './tasks.css'

type Task = {
  id: string; objective: string; executor: string; version: number; state: string; nextFireAt?: string
  spec?: unknown; policy: { namespace?:string; publication?: string; type?: string; retired?: boolean; gatewayCall?: string; acpDevice?: string; input?: string; event?: string; cron?: string; timezone?: string; target?: string; waitType?: string; correlation?: string }
}
type History = { planVersion?: number; triggerVersion?: number; runId: string; createdAt: string; state: string; usedTokens: number }
type Run = History & {
  taskId: string; text?: string; deadline: string; planVersion: number; kind: string; agentVersionId?: string
  write: boolean; retryable: boolean; tokenBudget: number | null; reservedTokens: number
}
type Step = { stepId:string; attachments?: (Asset & {part:string})[]; logicalStepId: string; state: string; reason?: string; partialText?: string; text?: string; attemptNo: number; retryAt?: string }
type Node = { confirmation?: string; id: string; type: string; parents: string[]; executor: string; state: string }
type Approval = {
  id: string; runId: string; status: string; operation: string; target: string; expiresAt: string
  version: number; payloadHash: string; text: string; calls: number; result?: string; history: string[]
  grantId?: string; invocationId: string; risk: string
}
const kind = (t: Task) => t.policy.retired ? '历史任务' : t.policy.cron ? '定时任务' : t.policy.event ? '事件任务' :
  t.executor === 'teams' ? '团队' : t.executor === 'workflows' ? '工作流' : '手动任务'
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
  if (page === 'catalog' || page === 'config') return <Workbench config={page==='config'} go={go}/>
  if (id && page === 'call') return <CallView id={id} go={go}/>
  if (id && page === 'run') return <RunView id={id} go={go}/>
  if (id && page === 'task') return <TaskView id={id} go={go}/>
  return <TaskList go={go}/>
}

function TaskList({ go }: { go: Go }) {
  const tasks = useList<Task>('tasks', 10000)
  const [creating, setCreating] = useState(false)
  const [filter, setFilter] = useState('')
  const [query,search]=useState('')
  const rows = tasks.data?.filter(t => (!filter || t.state === filter) &&
    (t.id===query || t.objective.toLowerCase().includes(query.trim().toLowerCase()))).reverse()
  return <>
    <Header title="任务中心" sub="向 Babata 描述目标，确认任务提案后在这里查看进度和结果。">
      <div className="row" style={{flexWrap:'wrap'}}>
        <Button onClick={()=>go('tasks','config')}>配置提案</Button>
        <Button onClick={()=>go('tasks','catalog')}>按能力执行</Button>
        <Button icon={<Plus size={16}/>} onClick={() => setCreating(true)}>新建任务</Button>
        <Button type="primary" icon={<MessageCircle size={16}/>} onClick={() => go('chat')}>对话创建任务</Button>
      </div>
    </Header>
    <Input.Search aria-label="查找任务" placeholder="按任务编号或目标查找" onChange={e=>search(e.target.value)} allowClear/>
    <div className="taskFilters">{[['','全部'],['ACTIVE','已启用'],['PAUSED','已暂停']].map(([key, label]) =>
      <button key={key} aria-pressed={filter === key} onClick={() => setFilter(key)}>{label}</button>)}</div>
    {tasks.isError ? <Fail query={tasks}/> : !rows ? <Spin/> : !rows.length ?
      <div className="panel empty"><ListChecks/><h3>{filter || query ? '没有符合条件的任务' : '还没有任务'}</h3>
        <p>{filter || query ? '切换筛选条件查看其他任务。' : '在默认对话中描述任务目标，或按需选择执行方式。'}</p></div> :
      <div className="panel list">{rows.map(t =>
        <button key={t.id} className="item row taskRow" onClick={() => go('tasks', detail(t.id))}>
          <span className="tile">{t.policy.cron ? <CalendarClock/> : <ListChecks/>}</span>
          <span className="grow"><strong>{t.objective}</strong><small>{kind(t)} · {t.policy.cron || t.policy.event || t.executor}</small></span>
          <State value={t.state}/><ChevronRight size={16}/>
        </button>)}</div>}
    {creating && <CreateTask go={go} close={() => setCreating(false)}/>}
  </>
}

type Draft = { tokenBudget?: number | null; agentConnectorId: string; objective: string; schedule: string; cron?: string; timezone?: string }
function CreateTask({ go, close }: { go: Go; close: () => void }) {
  const agents = useList<AgentConnector>('connectors/agents', 15000)
  const { run, busy } = useAction()
  const [form] = Form.useForm<Draft>()
  const timed = Form.useWatch('schedule', form) === 'cron'
  const target = Form.useWatch('agentConnectorId', form)
  const agent = agents.data?.find(a => a.id === target)
  const local = !!agent?.toolId
  const runtime = useRuntimeModel(agent)
  const published = agents.data?.filter(a => a.available)
  const submit = (values: Draft) => run('create', async () => {
    const options = { ...runtime.request, ...(timed ? { cron: values.cron, timezone: values.timezone } : {}) }
    const { id } = await api<Task>('tasks', { body: { agentConnectorId: values.agentConnectorId, objective: values.objective, tokenBudget: local ? undefined : values.tokenBudget ?? undefined, options } })
    await refresh('tasks')
    go('tasks', detail(id))
  }, '任务已创建')
  return <Modal title="新建任务" open onCancel={close} onOk={() => form.submit()} okText="创建任务"
    confirmLoading={!!busy} okButtonProps={{ disabled: !published?.length || runtime.missing || runtime.binding.isPending }}>
    {agents.isError ? <Fail query={agents}/> : !published ? <Spin/> : !published.length ?
      <Button onClick={() => go('agent-connectors')}>前往 Agent 连接器</Button> :
      <Form form={form} layout="vertical" onFinish={submit} initialValues={{ schedule: 'manual',
        cron: '0 0 9 * * MON-FRI', timezone: Intl.DateTimeFormat().resolvedOptions().timeZone }}>
        <Form.Item name="objective" label="任务目标" rules={[{ required: true, whitespace: true }]}>
          <Input.TextArea rows={2} maxLength={2000} placeholder="例如，整理当天的会议要点"/>
        </Form.Item>
        <Form.Item name="agentConnectorId" label="执行 Agent" rules={[{ required: true }]}>
          <Select virtual={false} placeholder="选择 Agent 连接器" options={published.map(a => ({ value: a.id, label: a.name }))}/>
        </Form.Item>
        {agent && (!local || !!runtime.options.length) && <Form.Item label="任务模型">
          <Select aria-label="任务模型" value={runtime.value} options={runtime.options}
            placeholder="请先配置可用模型" onChange={runtime.choose}/>
        </Form.Item>}
        <Form.Item name="schedule" label="触发方式"><Select options={[
          { value:'manual', label:'手动 · 单次运行' }, { value:'cron', label:'定时 · 持续运行' }]}/></Form.Item>
        {timed && <>
          <Form.Item name="cron" label="Cron 表达式" extra="秒 分 时 日 月 周。默认周一至周五 09:00，以任务目标作为输入。"
            rules={[{ required: true, pattern: /^\S+(\s+\S+){5}$/, message:'请填写六个字段' }]}><Input/></Form.Item>
          <Form.Item name="timezone" label="IANA 时区" rules={[{ required: true }]}><Input/></Form.Item>
        </>}
        {local ? <p>本地 ACP 工具不提供平台 Token 预算控制。</p> : <Form.Item name="tokenBudget" label="每次运行 Token 上限" rules={[
          { type: 'integer', min: 1, max: 131072, message: '请输入 1 到 131072 之间的整数，或留空' },
        ]}>
          <InputNumber style={{ width: '100%' }} placeholder="不限额（可选）"/>
        </Form.Item>}
      </Form>}
  </Modal>
}

function Archive({ path }: { path: string }) {
  const [offset, setOffset] = useState(0)
  const route = path + '/archive?limit=50&offset=' + offset
  const rows = useQuery({queryKey:[route], queryFn:() => api<{id:string; data:unknown}[]>(route)})
  if (rows.isError) return <Fail query={rows}/>
  return <div className="panel"><strong>来源已下线 · 历史记录只读</strong>
    {rows.data?.map(row => <details key={row.id}><summary>记录 {row.id}</summary>
      <pre>{JSON.stringify(row.data, null, 2)}</pre></details>)}
    <Button disabled={!offset} onClick={() => setOffset(offset-50)}>上一页</Button>
    <Button disabled={rows.data?.length !== 50} onClick={() => setOffset(offset+50)}>下一页</Button>
  </div>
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
    const result = await api<Run>(path + '/runs', { body:{ text: t.policy.input ?? text }, key:key.current })
    void refresh(path + '/runs')
    go('tasks', runRoute(result.runId))
  })
  return <>
    <Back go={go}/>
    <Header title={t.objective} sub={kind(t) + ' · ' + t.executor}>
      <div className="row"><State value={t.state}/>
        {!t.policy.retired && (active || t.state === 'PAUSED') &&
          <Button loading={busy === 'state'} disabled={!!busy} onClick={toggle}>{active ? '暂停任务' : '恢复任务'}</Button>}
      </div>
    </Header>
    <div className="row">
      <p className="grow">任务 #{id} · 修订 {t.version}</p>
      <Button onClick={()=>go('chat','new:task:'+id)}>在新对话中管理</Button>
    </div>
    {t.policy.gatewayCall && <Button onClick={()=>go('tasks','call-'+t.policy.gatewayCall)}>查看调用回执</Button>}
    {t.spec!=null && <details className="panel taskNote"><summary>当前要求、交付与停止条件</summary><Delivery value={t.spec}/></details>}
    {!t.policy.retired && <Progress key={t.policy.namespace} id={id} namespace={t.policy.namespace || 'default'}/>}
    {t.policy.cron && <div className="panel row"><CalendarClock/><div className="grow">
      <strong>{t.policy.cron} · {t.policy.timezone}</strong>
      <p>{active && t.nextFireAt ? '下次触发 ' + time(t.nextFireAt) : t.state === 'PAUSED' ? '定时触发已暂停' : '无下次触发'}</p>
    </div></div>}
    {t.policy.input && <div className="panel">
      {t.policy.event && <p>触发事件 {t.policy.event}</p>}
      <details><summary>已确认的流程输入</summary><p style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{t.policy.input}</p></details>
      {active && (!t.policy.publication || t.policy.type === "MANUAL") && <Button disabled={!!busy} onClick={launch}>立即运行</Button>}
    </div>}
    {!t.policy.retired && t.state === 'PAUSED' && <p className="taskNote">已暂停后续触发，正在进行的运行不受影响。</p>}
    {active && !t.policy.gatewayCall && !t.policy.acpDevice && t.executor.startsWith('agent-connector:') && <div className="panel taskStart">
      <label htmlFor="run-input">本次输入</label>
      {t.policy.target && <p>原审批目标  {t.policy.target}</p>}
      <Input.TextArea id="run-input" rows={3} value={text} maxLength={32000} placeholder={t.objective}
        onChange={e => { setText(e.target.value); key.current = crypto.randomUUID() }}/>
      <Button type="primary" disabled={!text.trim() || !!busy} loading={busy === 'start'} onClick={launch}
        icon={<Play size={15}/>}>立即运行</Button>
    </div>}
    {t.policy.retired && <Archive path={path}/>}
    <h3>运行历史</h3>
    {history.isError ? <Fail query={history}/> : !history.data ? <Spin/> : !history.data.length ?
      <div className="panel empty">{t.policy.retired ? '历史运行见上方只读记录' : '还没有运行记录'}</div> :
      <div className="panel list">{history.data.map(h =>
        <button className="item row taskRow" key={h.runId} onClick={() => go('tasks', runRoute(h.runId))}>
          <span className="grow">{time(h.createdAt)}<small>运行 {h.runId}{t.policy.input && ` · 流程 v${h.planVersion} · 任务修订 ${h.triggerVersion}`}</small></span>
          <span>{h.usedTokens} Token</span><State value={h.state}/><ChevronRight size={16}/>
        </button>)}</div>}
  </>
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
        ['teams','workflows'].includes(status.kind) ? api<Node[]>(path + '/tree', { signal }) : undefined,
      ])
      const audit = status.write && (!tree || tree.some(n => n.type === 'APPROVAL' && n.state !== 'BLOCKED'))
      const receipt = audit ? await api<Approval>(path + '/audit', { signal }).catch(error => {
        if (error.status !== 404) throw error
        return undefined
      }) : undefined
      return { status, steps, tree, receipt }
    },
  })
  const denied = q.isError && q.error instanceof ApiError && [401,403,404].includes(q.error.status)
  const offline = useUpdates(id, denied || terminal(q.data?.status.state))
  if (denied) return <Fail query={q}/>
  if (!q.data) return <><Back go={go}/>{q.isError ? <Fail query={q}/> : <Spin/>}</>
  const { status: r, steps, tree, receipt } = q.data
  const nodes = tree ?? steps.map(s => ({ id:s.logicalStepId, state:s.state, type:r.kind === 'capability' ? '能力调用' : r.kind === 'device' ? 'DEVICE' : 'AGENT', parents:[], executor:r.agentVersionId }))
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
      <div className="row"><ShieldCheck size={18}/><strong className="grow">{receipt.operation} · {receipt.target}</strong><State value={receipt.status}/></div>
      <p>风险 {receipt.risk || '未标明'} · 参数摘要 {receipt.payloadHash}</p>
      {receipt.result!=null && <Delivery value={receipt.result}/>}
      <p>实际调用 {receipt.calls} 次 · 调用号 {receipt.invocationId}</p>
      {receipt.history.includes('WAIT_RECONCILE') && <p>超时对账 · {receipt.status === 'CONFIRMED' ? '回执已确认' : labels[receipt.status]}</p>}
      {receipt.status === 'PENDING' && <Button type="primary" onClick={() => go('approvals', runRoute(id))}>核对并审批</Button>}
    </section>}
    {r.state==='SUCCEEDED' && r.text && !steps.some(s=>s.text===r.text) && <section className="panel taskNote"><strong>最终结果</strong><Delivery value={r.text}/></section>}
    <h3>执行计划 <small>{r.kind === 'agent' ? (r.agentVersionId ? 'Agent 版本 ' + r.agentVersionId : '本地 ACP') :
      r.kind === 'device' ? '设备任务' : r.kind==='capability' ? '能力调用' : (r.kind === 'teams' ? '团队' : '工作流') + ' V' + r.planVersion}</small></h3>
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
          {step?.text && <Delivery value={step.text}/>}
          {reason && /^APPROVE_[1-9]\d*$/.test(reason) && <Button onClick={()=>go('tasks','call-'+reason.slice(8))}>核对调用与风险</Button>}
          {step?.state==='SUCCEEDED' && step.attachments?.map(asset=>{
            const path=attachmentPath(step.stepId,asset.part)
            return path && <Attachment key={asset.part} path={path} asset={{...asset,stepId:step.stepId}}
              label={asset.part==='asset'?'下载资产':'下载质检报告'}/>
          })}
        </div>
      </article>
    })}</div>
  </>
}

export function Approvals({ go, route }: { go: Go; route: string }) {
  const list = useList<Approval>('approvals', 3500)
  const selected = route.replace(/^run-/, '')
  const active = selected ? list.data?.find(a => a.runId === selected) : list.data?.[0]
  return <>
    <Header title="审批中心" sub="确认操作、目标和拟发送内容。批准仅对本次调用有效。"/>
    {list.isError ? <Fail query={list}/> : !list.data ? <Spin/> : !list.data.length ?
      <div className="panel empty"><CircleCheck/><h3>没有待审批的操作</h3><Button onClick={() => go('tasks')}>查看任务</Button></div> :
      <div className="approvalGrid">
        <div className="panel approvalList">{list.data.map(a =>
          <button key={a.id} aria-pressed={a.id === active?.id} onClick={() => go('approvals',runRoute(a.runId))}>
            <strong>{a.target}</strong><small>运行 {a.runId}</small>
          </button>)}</div>
        {active ? <Review key={active.id} id={active.runId} go={go}/> :
          <div>原审批已失效或处理完毕。请选择其他审批。</div>}
      </div>}
  </>
}

function Review({ id, go }: { id:string; go:Go }) {
  const { busy, run } = useAction()
  const q = useQuery({ queryKey:['review',id], queryFn:() => api<Approval>('runs/' + id + '/audit'), staleTime:0, refetchInterval:3500 })
  const a = q.data
  const stale = useExpired(a?.expiresAt)
  if (q.isError) return <Fail query={q}/>
  if (!a) return <Spin/>
  const decide = (approved:boolean) => run('decision', async () => {
    if (expired(a.expiresAt) || a.status!=='PENDING') { await q.refetch(); return }
    try {
      await api('approvals/' + a.id + '/decision', {
        body: { approved, payloadHash: a.payloadHash }, revision: a.version,
      })
      go('tasks', runRoute(id))
    } finally {
      await Promise.all([refresh('approvals'), cache.invalidateQueries({ queryKey:['run',id] }), q.refetch()])
    }
  }, approved ? '已批准' : '已拒绝')
  return <article className="panel review">
    <div className="row"><ShieldCheck/><strong className="grow">{a.operation}</strong><Tag color="orange">外部写入</Tag></div>
    <dl>
      <dt>风险</dt><dd>{a.risk || "未标明"}</dd>
      <dt>操作</dt><dd>{a.operation}</dd>
      <dt>发布目标</dt><dd>{a.target}</dd>
      <dt>有效期至</dt><dd>{time(a.expiresAt)}</dd>
      {a.grantId && <><dt>授权编号</dt><dd>{a.grantId}</dd></>}
    </dl>
    <strong>拟发送内容</strong>
    <pre>{a.text}</pre>
    <details><summary>核对参数摘要</summary>{a.payloadHash}<CopyText text={a.payloadHash}/></details>
    <div className="reviewActions">
      {stale || a.status !== 'PENDING' ? <State value={a.status==='PENDING' ? 'EXPIRED' : a.status}/> :
        <>{[false,true].map(approve =>
          <Popconfirm key={String(approve)} title={approve ? '批准这次操作？' : '拒绝并结束这次运行？'}
            okText={approve ? '确认批准' : '确认拒绝'} cancelText="返回" onConfirm={() => decide(approve)}>
            <Button danger={!approve} type={approve ? 'primary' : 'default'} disabled={!!busy}>
              {approve ? '批准发布' : '拒绝发布'}
            </Button>
          </Popconfirm>)}</>}
    </div>
    <Button type="link" onClick={() => go('tasks', runRoute(id))}>查看运行详情</Button>
  </article>
}
