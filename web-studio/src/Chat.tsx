import { useRuntimeModel } from './useRuntimeModel'
import { useEffect, useRef, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Alert, Button, Input, Popover, Select, Spin } from 'antd'
import {
  ArrowUp,
  ArrowUpRight,
  Bot,
  Boxes,
  ChartNoAxesColumn,
  Search,
  FileText,
  Lightbulb,
  LoaderCircle,
  Square,
  Wrench,
} from 'lucide-react'
import { DelegationCard } from './DelegationCard'
import { AgentMarkdown } from './AgentMarkdown'
import {
  api,
  refresh,
  stream,
  useList,
  type AgentConnector,
  type Chat,
  type Msg,
  type Totals,
  type Version,
} from './api'
import { Fail, useAction } from './ui'
import type { Go } from './Workspace'
import { runFailureMessage, type Run } from './stream'

function Reply({ text }: { text: string }) {
  return (
    <div className="reply">
      <img src="/mark.svg" alt="Babata" />
      <AgentMarkdown text={text} />
    </div>
  )
}
const starters = [
  [Lightbulb, '整理思路', '帮我梳理一个新想法，先向我提出三个问题。'],
  [FileText, '起草周报', '帮我整理本周工作，按进展、风险和下周计划组织。'],
  [Search, '核对任务', '请列出我正在执行和等待确认的任务。'],
] as const

export function ChatView({
  initial,
  go,
  onCreate,
}: {
  initial: string
  go: Go
  onCreate: (id: string) => void
}) {
  const [conversation, setConversation] = useState(initial.startsWith('new:') ? '' : initial)
  const [selected, select] = useState(initial.startsWith('new:connector:') ? initial.slice(14) : '')
  // 跨会话管理只预填任务引用，保留用户编辑和发送这一步。
  const taskId = /^new:task:([1-9]\d*)$/.exec(initial)?.[1]
  const [text, setText] = useState(taskId ? '请核对任务 #' + taskId + ' 的进度、待处理事项和交付结果。' : '')
  const [pending, setPending] = useState('')
  const [partial, setPartial] = useState('')
  const [tool, setTool] = useState('')
  const [error, setError] = useState('')
  const [runId, setRunId] = useState('')
  const [retry, setRetry] = useState<{ key: string; body: string }>()
  const controller = useRef<AbortController | null>(null)
  const bottom = useRef<HTMLDivElement>(null)
  const agents = useList<AgentConnector>('connectors/agents', 15000)
  const chats = useList<Chat>('conversations')
  const stored = chats.data?.find((c) => c.id === conversation)
  const ready = agents.data?.filter((a) => a.available) ?? []
  const requested = /^new:([1-9]\d*)$/.exec(initial)?.[1] ?? ''
  const main = stored?.babata ?? (selected === 'babata' || (!conversation && !selected && !requested))
  const connectorId = main ? 'babata' : stored?.agentConnectorId || selected || (requested
    ? ready.find(a => a.automatic && a.agentId === requested)?.id : '')
  const agent = agents.data?.find((a) => a.id === connectorId)
  const unavailable = agent && !agent.enabled ? '连接器已停用'
    : agent?.toolId && !agent.available ? '设备或 ACP 工具不可用' : ''
  const versions = useList<Version>(agent?.agentId ? 'agents/' + agent.agentId + '/versions' : '')
  const version = versions.data?.find((v) => v.id === (stored?.agentVersionId || agent?.agentVersionId))
  const runtime = useRuntimeModel(agent)
  const { binding, models, missing: modelMissing } = runtime
  const path = 'conversations/' + conversation
  const messages = useList<Msg>(conversation ? path + '/messages' : '')
  const totals = useQuery({
    queryKey: [path + '/usage'],
    queryFn: () => api<Totals>(path + '/usage'),
    enabled: !!conversation,
  })
  const { run, busy } = useAction()
  const history = messages.data || []
  const awaiting = history.some(m => m.status === 'WAITING_USER')
  const active = !!pending
  const empty = !history.length && !active
  useEffect(() => () => controller.current?.abort(), [])
  useEffect(() => {
    bottom.current?.scrollIntoView({ block: 'end' })
  }, [partial, history.length, pending, tool])
  function decide(id: string, callId: string, approved: boolean) {
    run('decision', async () => {
      const root = 'conversations/' + conversation
      const event = await api<Run>(root + '/runs/' + id + '/decision', { body: { callId, approved } })
      setError(event.type === 'run.failed' ? runFailureMessage(event.payload) : '')
      await refresh(root + '/messages', root + '/usage', 'conversations')
    })
  }
  function update(e: Run) {
    setRunId(e.runId)
    if (e.type === 'message.delta') setPartial((p) => p + e.payload)
    if (e.type.startsWith('tool.'))
      setTool(
        e.payload +
          ({ 'tool.started': ' · 调用中', 'tool.completed': ' · 已完成', 'tool.failed': ' · 调用失败' }[
            e.type
          ] || ''),
      )
    if (e.type === 'run.completed') setPartial(e.payload)
  }
  async function send(reuse = false) {
    const body = reuse ? retry?.body : text.trim()
    if (!body || awaiting || busy || modelMissing || binding.isPending || active || !connectorId || (!main && !agent) || unavailable || controller.current) return
    const key = reuse && retry ? retry.key : crypto.randomUUID()
    const abort = new AbortController()
    controller.current = abort
    setPending(body)
    setError('')
    setText('')
    setRetry(undefined)
    setPartial('')
    setTool('')
    setRunId('')
    let id = conversation
    try {
      if (!id) {
        const chat = await api<Chat>('conversations', {
          body: { agentConnectorId: main ? undefined : connectorId, title: Array.from(body).slice(0, 48).join('') },
          signal: abort.signal,
        })
        id = chat.id
        select(connectorId)
        setConversation(id)
        onCreate(id)
      }
      const terminal = await stream(
        'conversations/' + id + '/messages',
        { text: body, ...runtime.request },
        key,
        abort.signal,
        update,
      )
      if (terminal.type === 'run.failed') setError(runFailureMessage(terminal.payload))
    } catch (e) {
      if (!abort.signal.aborted) {
        setError(e instanceof Error ? e.message : '发送失败')
        if (id) setRetry({ body, key })
        else setText(body)
      }
    } finally {
      if (id)
        await refresh(
          'conversations',
          'conversations/' + id + '/messages',
          'conversations/' + id + '/usage',
          'capabilities',
        )
      controller.current = null
      setPending('')
      setTool('')
      setPartial('')
      setRunId('')
    }
  }
  const failed = [binding, agents, models, chats, ...(conversation ? [messages, totals] : [])].find((q) => q.isError)
  if (failed) return <Fail query={failed} />
  if (
    binding.isPending || agents.isPending ||
    models.isPending ||
    chats.isPending ||
    (!active && conversation && messages.isPending)
  )
    return (
      <div className="center">
        <Spin />
      </div>
    )
  const usage = totals.data
  return (
    <section className="chat">
      <div className="chatbar">
        <div className="row">
          <Bot size={19} />
          {conversation ? (
            <strong>{main ? 'Babata' : agent?.name}</strong>
          ) : (
            <Select
              aria-label="对话助手"
              variant="borderless"
              value={main ? 'babata' : connectorId}
              onChange={select}
              disabled={active}
              options={[{ value: 'babata', label: 'Babata' },
                ...ready.map((a) => ({ value: a.id, label: a.name }))]}
            />
          )}
          {version && <span className="version">V{version.versionNo}</span>}
        </div>
        {main && <Button size="small" onClick={()=>go('tasks','config')}>配置提案</Button>}
        {usage && (
          <Popover
            placement="bottomRight"
            title="本次会话用量"
            content={
              <div className="stats">
                {[
                  ['完成轮次', usage.completedTurns],
                  ['输入 Token', usage.promptTokens],
                  ['输出 Token', usage.completionTokens],
                  ['合计 Token', usage.totalTokens],
                ].map(([k, n]) => (
                  <div key={k}>
                    {k}
                    <b>{n}</b>
                  </div>
                ))}
              </div>
            }
          >
            <Button type="text" icon={<ChartNoAxesColumn size={17} />}>
              {usage.totalTokens} Token
            </Button>
          </Popover>
        )}
      </div>
      <div className="transcript">
        {empty ? (
          <div className="welcome">
            <div className="halo">
              <img alt="" src="/mark.svg" />
            </div>
            <h1>今天想聊点什么？</h1>
            <p>{main ? '可以直接查询设备、调用工具或委派助手分析。定时和后台任务会先生成提案，等你确认。'
              : '发送消息，开始与所选助手对话。'}</p>
            {modelMissing && <Button onClick={() => go('models')}>请配置可用模型</Button>}
            {unavailable && <Button onClick={() => go('agent-connectors')}>检查连接器授权</Button>}
            <div className="starters">
              {starters.map(([Icon, label, example]) => (
                <button key={label} onClick={() => setText(example)}>
                  <Icon />
                  {label}
                  <ArrowUpRight size={15} />
                </button>
              ))}
            </div>
          </div>
        ) : (
          <div className="thread">
            {history.map((m, i) =>
              active && m.runId === runId ? null : m.role === 'ASSISTANT' ? (
                <div key={m.id}>
                  <Reply text={m.body} />
                  {m.proposalId && <DelegationCard id={m.proposalId} go={go} />}
                </div>
              ) : (
                <div className="userTurn" key={m.id}>
                  <div className="bubble">{m.body}</div>
                  {m.approval && (
                    <section className="panel" aria-label="待确认操作">
                      <strong>确认调用 {m.approval.resourceName}（{m.approval.resourceId}）</strong>
                      <p>{m.approval.capability} · {m.approval.effect} · 风险 {m.approval.risk} · 授权版本 {m.approval.publicationRevision}</p>
                      <pre style={{whiteSpace:'pre-wrap', overflowWrap:'anywhere'}}>{JSON.stringify(m.approval.input, null, 2)}</pre>
                      <div className="row">
                        <Button disabled={!!busy} onClick={() => decide(m.runId, m.approval!.callId, false)}>拒绝</Button>
                        <Button type="primary" loading={busy === 'decision'} onClick={() => decide(m.runId, m.approval!.callId, true)}>确认执行</Button>
                      </div>
                    </section>
                  )}
                  {!m.approval && m.status !== 'COMPLETED' && (
                    <small>
                      {{ FAILED: '生成失败', CANCELLED: '已停止', RUNNING: '处理中' }[m.status]}
                      {m.status !== 'RUNNING' && i === history.length - 1 && (
                        <Button size="small" type="link" onClick={() => setText(m.body)}>
                          重新编辑
                        </Button>
                      )}
                    </small>
                  )}
                </div>
              ),
            )}
            {active && (
              <>
                <div className="userTurn">
                  <div className="bubble">{pending}</div>
                </div>
                {tool && (
                  <span className="toolEvent">
                    <Wrench size={14} />
                    {tool}
                  </span>
                )}
                {partial ? (
                  <Reply text={partial} />
                ) : (
                  <div className="thinking">
                    <LoaderCircle className="spin" size={18} /> 正在生成…
                  </div>
                )}
              </>
            )}
            <div ref={bottom} />
          </div>
        )}
      </div>
      <div className="composerWrap">
        {error && (
          <Alert
            type="error"
            title={error}
            action={retry && <Button onClick={() => send(true)}>重试</Button>}
          />
        )}
        <div className="composer">
          <Input.TextArea
            aria-label="消息"
            placeholder="输入消息，Enter 发送，Shift + Enter 换行"
            variant="borderless"
            value={text}
            autoSize={{ minRows: 2, maxRows: 7 }}
            maxLength={16000}
            onChange={(e) => setText(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) {
                e.preventDefault()
                void send()
              }
            }}
          />
          <div className="row">
            <span className="modelHint">
              <Boxes size={15} />
              {unavailable || (runtime.options.length ?
                <Select aria-label="运行模型" variant="borderless" style={{ maxWidth: '50vw' }}
                  disabled={active || !!busy} value={runtime.value} options={runtime.options}
                  onChange={value => run('model', () => runtime.remember(value))} />
                : agent?.toolId ? '本地 ACP · ' + agent.toolId : '未选择模型')}
            </span>
            {active ? (
              <Button
                shape="circle"
                type="primary"
                icon={<Square size={14} fill="currentColor" />}
                aria-label="停止生成"
                loading={!!busy}
                onClick={() =>
                  run('cancel', async () => {
                    if (runId)
                      await api('runs/' + runId + '/cancel', { body: {}, key: crypto.randomUUID() })
                    else controller.current?.abort()
                  })
                }
              />
            ) : (
              <Button
                type="primary"
                shape="circle"
                aria-label="发送消息"
                icon={<ArrowUp size={21} />}
                disabled={awaiting || !!busy || modelMissing || !connectorId || (!main && !agent) || !!unavailable || !text.trim()}
                onClick={() => send()}
              />
            )}
          </div>
        </div>
        <small>AI 生成的内容可能有误，请核实重要信息。</small>
      </div>
    </section>
  )
}
