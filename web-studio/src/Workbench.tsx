import { useRef, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Alert, Button, Input, Popconfirm, Spin } from 'antd'
import { api, cache, refresh } from './api'
import { Delivery, useExpired } from './DeliveryView'
import { inputs, parseInput, expired, type Schema } from './delivery'
import { Fail, Header, time, useAction } from './ui'
import type { Go } from './Workspace'

type Candidate = {
  ref: string
  binding: string
  name: string
  status: string
  publication: string
  kind: string
  inputSchema: Schema
  outputSchema: Schema
  deviceName?: string
  policy: { resource: string; effect: string; risk: string; permissions: string[] }
}
type Call = {
  id: string
  ref: string
  binding: string
  deadline: string
  digest: string
  status: string
  input: unknown
  output: unknown
  usage: unknown
  reason?: string
  externalId?: string
  runId?: string
}
function callable(target: Candidate) {
  return target.status === 'AVAILABLE' && target.kind !== 'MODEL' &&
    (target.publication === 'PUBLISHED' || (target.kind === 'TOOL' && target.publication === 'DEFAULT'))
}

function availability(target: Candidate) {
  return target.publication === 'DEFAULT' ? '默认可用 · 无需发布' : target.publication
}

function Risk({ target }: { target: Candidate }) {
  return (
    <Alert
      type="warning"
      title={'风险 ' + target.policy.risk + ' · ' + target.policy.effect}
      description={
        <div className="delivery">
          目标 {target.ref} · {target.deviceName} {target.policy.resource}
          <br />
          权限 {target.policy.permissions.join('、') || '未列出'} · {target.status} · {availability(target)}
        </div>
      }
    />
  )
}

function Prepare({ target, go }: { target: Candidate; go: Go }) {
  const [values, set] = useState<Record<string, string>>({})
  const { busy, run } = useAction()
  const key = useRef(crypto.randomUUID())
  const fields = inputs(target.inputSchema)
  const publish = () =>
    run(
      'publish',
      async () => {
        await api('capabilities/publications', {
          body: { ref: target.ref, binding: target.binding, revision: 0, enabled: true },
        })
        await cache.invalidateQueries({
          predicate: (q) => String(q.queryKey[0]).startsWith('capabilities/search?'),
        })
      },
      '已发布，可持续调用',
    )
  const prepare = () =>
    run('prepare', async () => {
      let input: unknown
      try {
        input = parseInput(target.inputSchema, values)
      } catch (e) {
        throw e instanceof SyntaxError ? Error('请检查 JSON 或数字格式') : e
      }
      const call = await api<Call>('capabilities/calls', {
        key: key.current,
        body: { ref: target.ref, binding: target.binding, input },
      })
      cache.setQueryData(['capabilities/calls/' + call.id], call)
      go('tasks', 'call-' + call.id)
    })
  return (
    <div className="panel taskNote">
      <Risk target={target} />
      {(fields ?? [['raw', { type: 'object' }] as [string, Schema]]).map(([name, s]) => {
        const label = fields ? name : '完整输入 JSON'
        const props = {
          'aria-label': label,
          disabled: !!busy,
          value: Object.hasOwn(values, name) ? values[name] : '',
          onChange: (event: { target: { value: string } }) => {
            key.current = crypto.randomUUID()
            set({ ...values, [name]: event.target.value })
          },
        }
        return (
          <label key={name}>
            {label} · {s.type}
            {fields && target.inputSchema.required?.includes(name) && ' · 必填'}
            {typeof s.description === 'string' && <p>{s.description}</p>}
            {s.type === 'boolean' || Array.isArray(s.enum) ? (
              <select {...props}>
                <option value="">未选择</option>
                {(s.enum ?? [true, false]).map((v) => (
                  <option key={String(v)} value={String(v)}>
                    {String(v)}
                  </option>
                ))}
              </select>
            ) : s.type === 'array' || s.type === 'object' ? (
              <Input.TextArea {...props} rows={4} placeholder="JSON" />
            ) : (
              <Input {...props} />
            )}
          </label>
        )
      })}
      <details>
        <summary>输入与输出 Schema</summary>
        <strong>输入参数</strong>
        <Delivery value={target.inputSchema} />
        <strong>返回结果</strong>
        <Delivery value={target.outputSchema} />
      </details>
      {callable(target) ? (
        <Button type="primary" loading={!!busy} onClick={prepare}>
          生成调用预览
        </Button>
      ) : target.status === 'AVAILABLE' && target.publication === 'UNPUBLISHED' && target.kind !== 'MODEL' ? (
        <Popconfirm
          title="允许当前账户持续调用此版本？"
          description="停用或目标变更后授权失效。发布本身不会执行操作。"
          okText="确认发布"
          cancelText="返回"
          onConfirm={publish}
        >
          <Button disabled={!!busy}>发布能力</Button>
        </Popconfirm>
      ) : (
        <p>需要可用且已发布的能力。模型仅作为依赖。</p>
      )}
    </div>
  )
}

function useCatalog(term: string, enabled = true) {
  const path = 'capabilities/search?limit=50&q=' + encodeURIComponent(term)
  return useQuery({
    enabled,
    queryKey: [path],
    queryFn: ({ signal }) => api<Candidate[]>(path, { signal }),
    staleTime: 0,
  })
}

export function CallView({ id, go }: { id: string; go: Go }) {
  const path = 'capabilities/calls/' + id
  const q = useQuery({
    queryKey: [path],
    queryFn: ({ signal }) => api<Call>(path, { signal }),
    staleTime: 0,
    refetchInterval: (q) => (['DISPATCHING', 'ACCEPTED'].includes(q.state.data?.status ?? '') ? 3000 : false),
  })
  const call = q.data
  const catalog = useCatalog(call?.ref ?? '', !!call)
  const target = catalog.data?.find((c) => c.ref === call?.ref && c.binding === call?.binding)
  const stale = useExpired(call?.deadline)
  const { busy, run } = useAction()
  if (q.isError) return <Fail query={q} />
  if (!call) return <Spin />
  const decide = (approved: boolean) =>
    run('decision', async () => {
      if (expired(call.deadline)) throw Error('确认已过期')
      try {
        const result = await api<Call>(path + '/decision', { body: { approved, digest: call.digest } })
        cache.setQueryData([path], result)
      } finally {
        await q.refetch()
      }
    })
  return (
    <>
      <Button onClick={() => go('tasks')}>返回任务中心</Button>
      <Header title={'调用 ' + id} sub={call.ref + ' · ' + call.status} />
      <section className="panel taskNote">
        {target ? (
          <Risk target={target} />
        ) : catalog.isPending ? (
          <Spin />
        ) : (
          <p role="alert">无法核实当前目标及风险，不能批准。</p>
        )}
        <strong>实际请求 · 有效期至 {time(call.deadline)}</strong>
        <Delivery value={call.input} schema={target?.inputSchema} />
        <small>参数摘要 {call.digest}</small>
        {call.status === 'WAITING_USER' &&
          (stale ? (
            <p>确认已过期</p>
          ) : (
            <div className="row">
              <Button disabled={!!busy} onClick={() => decide(false)}>
                拒绝调用
              </Button>
              <Button
                type="primary"
                disabled={
                  !target ||
                  catalog.isError ||
                  !callable(target) ||
                  !!busy
                }
                onClick={() => decide(true)}
              >
                确认本次调用
              </Button>
            </div>
          ))}
        {call.output != null && (
          <>
            <strong>交付结果</strong>
            <Delivery value={call.output} schema={target?.outputSchema} />
          </>
        )}
        <strong>调用回执</strong>
        <Delivery value={{ 状态: call.status, 原因: call.reason, 外部编号: call.externalId, 用量: call.usage }} />
        {call.runId && <Button onClick={() => go('tasks', 'run-' + call.runId)}>查看运行与成果</Button>}
        <Button onClick={() => q.refetch()}>重新核对回执</Button>
      </section>
    </>
  )
}

type Config = {
  kind: string
  name: string
  revision: number
  source: string
  operation: string
  enabled: boolean
  ref: string
  state: { draft?: unknown; published?: unknown; check?: unknown; permit?: string }
}
function Proposal({ item }: { item: Config }) {
  const { kind, name, revision, state } = item
  const [check, set] = useState<{ status: string; revision: number; impact: unknown; trial: unknown }>()
  const { busy, run } = useAction()
  const keys = useRef(new Map<string, string>())
  const apply = (operation: string) =>
    run(operation, async () => {
      if (!keys.current.has(operation)) keys.current.set(operation, crypto.randomUUID())
      try {
        const result = await api<NonNullable<typeof check>>('configurations', {
          key: keys.current.get(operation),
          body: { kind, name, expected: revision, operation },
        })
        if (operation === 'TRIAL') set(result)
        if (result.status && result.status !== 'READY') throw Error('操作未完成 · ' + result.status)
      } finally {
        await refresh('configurations')
      }
    })
  const publish = !!state.draft
  return (
    <article className="panel taskNote">
      <strong>
        {kind} · {name} · 修订 {revision}
      </strong>
      <small>
        {item.source} · {item.operation} · {item.ref || '未绑定'} {state.permit && ' · 已授权 ' + state.permit}
      </small>
      <div className="comparison">
        <section>
          当前发布内容
          <Delivery value={state.published ?? '尚未发布'} />
        </section>
        {publish && (
          <section>
            待发布草稿
            <Delivery value={state.draft} />
          </section>
        )}
      </div>
      {state.check != null && <Delivery value={state.check} />}
      {check && (
        <>
          <strong>预检、影响范围与隔离试运行</strong>
          <Delivery value={check} />
        </>
      )}
      <div className="row">
        <Button disabled={!!busy} onClick={() => apply('TRIAL')}>
          核对影响并试运行
        </Button>
        {check?.status === 'READY' &&
          check.revision === revision &&
          (publish || (item.enabled && kind !== 'SKILL' && !item.ref)) && (
            <Popconfirm
              title={publish ? '发布将停用旧执行绑定，新版本需单独绑定。' : '允许使用已发布版本执行任务？'}
              okText="确认"
              cancelText="返回"
              onConfirm={() => apply(publish ? 'PUBLISH' : 'BIND')}
            >
              <Button disabled={!!busy}>{publish ? '发布此修订' : '授权执行绑定'}</Button>
            </Popconfirm>
          )}
      </div>
    </article>
  )
}

export function Workbench({ go, config }: { go: Go; config: boolean }) {
  const [term, search] = useState('')
  const [selected, select] = useState('')
  const [receipt, lookup] = useState('')
  const catalog = useCatalog(term, !config)
  const configs = useQuery({
    queryKey: ['configurations'],
    queryFn: ({ signal }) => api<Config[]>('configurations', { signal }),
    enabled: config,
    staleTime: 0,
  })
  return (
    <>
      <Button onClick={() => go('tasks')}>返回任务中心</Button>
      {config ? (
        <>
          <Header title="配置提案" sub="在 Babata 对话中提出配置要求。发布与执行绑定分开确认。" />
          {configs.isError ? (
            <Fail query={configs} />
          ) : !configs.data ? (
            <Spin />
          ) : !configs.data.length ? (
            <Button onClick={() => go('chat')}>向 Babata 描述需求</Button>
          ) : (
            configs.data.map((c) => <Proposal key={JSON.stringify([c.kind, c.name, c.revision])} item={c} />)
          )}
        </>
      ) : (
        <>
          <Header title="按能力执行" sub="选择默认工具或本账户已发布的版本。预览后核对目标、参数和风险，再决定是否调用。" />
          <div className="row">
            <Input
              aria-label="调用编号"
              placeholder="按调用编号查回执"
              value={receipt}
              onChange={(e) => lookup(e.target.value)}
            />
            <Button disabled={!/^[1-9]\d{0,18}$/.test(receipt)} onClick={() => go('tasks', 'call-' + receipt)}>
              查看回执
            </Button>
          </div>
          <Input.Search
            aria-label="检索能力"
            maxLength={128}
            placeholder="搜索名称或引用"
            onSearch={(v) => {
              select('')
              search(v)
            }}
          />
          {catalog.isError ? (
            <Fail query={catalog} />
          ) : !catalog.data ? (
            <Spin />
          ) : !catalog.data.length ? (
            <p>没有匹配的能力</p>
          ) : (
            catalog.data.map((c) => (
              <section key={c.ref}>
                <button
                  className="item row taskRow"
                  aria-expanded={selected === c.ref}
                  onClick={() => select(selected === c.ref ? '' : c.ref)}
                >
                  <span className="grow">
                    {c.name}
                    <small>{c.ref}</small>
                  </span>
                  {availability(c)}
                </button>
                {selected === c.ref && <Prepare key={c.binding} target={c} go={go} />}
              </section>
            ))
          )}
        </>
      )}
    </>
  )
}
