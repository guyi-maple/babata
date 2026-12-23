import type { WorkflowNodeJSON, WorkflowJSON } from '@flowgram.ai/free-layout-editor'

export type Schema = {
  type: string
  description?: string
  items?: Schema
  properties?: Record<string, Schema>
  required?: string[]
}
export type Binding = { type: string; content: any }
export const types: Record<string, string> = {
  string: '文本',
  number: '数字',
  integer: '整数',
  boolean: '布尔值',
  array: '列表',
  object: '对象',
}
export const scalar = (value: any): Schema => ({
  type: Array.isArray(value) ? 'array' : value === null ? 'null' : typeof value,
})
export const empty = (type: string): any =>
  type === 'object'
    ? {}
    : type === 'array'
      ? []
      : type === 'boolean'
        ? false
        : type === 'number' || type === 'integer'
          ? 0
          : ''
export const constant = (content: any) => ({ type: 'constant', content })
export const literal = (content: string) => ({ type: 'template', content })
export const objectSchema = (fields: Record<string, string> = {}) => ({
  type: 'object',
  properties: Object.fromEntries(Object.entries(fields).map(([key, type]) => [key, { type }])),
})
export const modelFields = {
  modelName: ['模型名称', '服务端支持的模型标识，例如 gpt-4o-mini。'],
  apiHost: ['服务地址', '允许访问的 OpenAI 兼容接口根地址，通常以 /v1 结尾。'],
  apiKey: ['代理凭据', '使用受控代理的非敏感占位值。画布和报告会持久保存，请勿填写真实密钥。'],
  temperature: ['温度', '数值越低，回答越稳定。建议从 0.7 开始。'],
  systemPrompt: ['系统提示词（可选）', '指定角色、回答风格或限制。'],
  prompt: ['用户提示词', '发送给模型的问题或任务。'],
}
export function defaults(type: string) {
  switch (type) {
    case 'http':
      return {
        api: { method: 'GET', url: literal('') },
        timeout: { timeout: 10000, retryTimes: 0 },
        headers: objectSchema(),
        headersValues: {},
        params: objectSchema(),
        paramsValues: {},
        body: { bodyType: 'none' },
        outputs: objectSchema({ body: 'string', statusCode: 'number', headers: 'object' }),
      }
    case 'llm':
      return {
        inputs: objectSchema(
          Object.fromEntries(
            Object.keys(modelFields).map((k) => [k, k === 'temperature' ? 'number' : 'string']),
          ),
        ),
        inputsValues: Object.fromEntries(
          Object.keys(modelFields).map((k) => [k, constant(k === 'temperature' ? 0.7 : '')]),
        ),
        outputs: objectSchema({ result: 'string' }),
      }
    case 'condition':
      return {
        conditions: [
          { key: 'if_1', value: { operator: 'is_not_empty', left: { type: 'ref', content: [] } } },
        ],
      }
    default:
      return {}
  }
}
export function loopBlock(id: string) {
  return {
    blocks: [
      { id: id + '_start', type: 'block-start', meta: { position: { x: 110, y: 120 } }, data: {} },
      { id: id + '_end', type: 'block-end', meta: { position: { x: 550, y: 120 } }, data: {} },
    ],
    edges: [{ sourceNodeID: id + '_start', targetNodeID: id + '_end' }],
    data: {
      loopOutputs: { results: { type: 'ref', content: [id + '_locals', 'item'] } },
      outputs: { type: 'object', properties: { results: { type: 'array', items: { type: 'string' } } } },
    },
  }
}

export type Sources = ReturnType<typeof sources>

// 执行器将当前项和从零开始的序号放在每轮独立的变量空间中。
export function locals(loop: WorkflowNodeJSON, available: Sources) {
  const input = available.find((o) => o.value === JSON.stringify(loop.data?.loopFor?.content))
  return [
    {
      value: JSON.stringify([loop.id + '_locals', 'item']),
      label: '当前项 · ' + loop.id,
      schema: input?.schema.items ?? { type: 'string' },
    },
    {
      value: JSON.stringify([loop.id + '_locals', 'index']),
      label: '当前序号 · ' + loop.id + '（从 0 开始）',
      schema: { type: 'number' },
    },
  ]
}

export function loopResults(loop: WorkflowNodeJSON, available: Sources) {
  return [...locals(loop, available), ...sources(loop.blocks ?? [], '')]
}

// 取值变更时同步更新下游可见的列表元素类型，保留原文档的扩展字段。
export function withResults(
  loop: WorkflowNodeJSON,
  available: Sources,
  outputs: Record<string, Binding>,
): WorkflowNodeJSON {
  const data = loop.data ?? {}
  const options = loopResults(loop, available)
  const properties = Object.fromEntries(
    Object.entries(outputs).map(([key, value]) => {
      const items = options.find((o) => o.value === JSON.stringify(value.content))?.schema
      const previous = data.outputs?.properties?.[key]
      return [key, { ...previous, type: 'array', items: items ?? previous?.items ?? { type: 'string' } }]
    }),
  )
  return {
    ...loop,
    data: { ...data, loopOutputs: outputs, outputs: { ...data.outputs, type: 'object', properties } },
  }
}

export function sources(nodes: WorkflowNodeJSON[], id: string) {
  return nodes
    .filter((n) => n.id !== id)
    .flatMap((n) =>
      Object.entries<Schema>(n.data?.outputs?.properties ?? {}).map(([key, schema]) => ({
        value: JSON.stringify([n.id, key]),
        label: n.id + ' · ' + key + ' (' + (types[schema.type] ?? schema.type) + ')',
        schema,
      })),
    )
}
export function rename<T>(fields: Record<string, T>, key: string, next: string) {
  return Object.fromEntries(
    Object.entries(fields)
      .filter(([k]) => k !== key || next)
      .map(([k, v]) => [k === key ? next : k, v]),
  )
}
export function unique(fields: object, prefix = 'field') {
  let i = 1
  while (Object.hasOwn(fields, prefix + i)) i++
  return prefix + i
}

export function inputSchema(graph: import('./flowgram.ts').NativeGraph): Schema {
  const doc = graph.layout === 'fixed' ? graph.execution : graph.document
  if (!doc) throw Error('该固定布局没有可执行版本')
  const start = doc.nodes.find((n) => n.type === 'start')
  if (!start) throw Error('请先添加开始节点')
  return start.data?.outputs ?? objectSchema()
}

function checkBody({ nodes, edges }: WorkflowJSON, id: string) {
  const starts = nodes.filter((n) => n.type === 'block-start')
  if (starts.length !== 1 || !nodes.some((n) => n.type === 'block-end'))
    throw Error(id + ' · 请保留循环开始和循环结束节点')
  const visiting = new Set<string>(),
    seen = new Set<string>()
  const visit = (node: WorkflowNodeJSON) => {
    if (visiting.has(node.id)) throw Error(id + ' · 循环体中不能有环形连线')
    if (seen.has(node.id)) return
    visiting.add(node.id)
    const next = edges.filter((e) => e.sourceNodeID === node.id)
    const terminal = ['block-end', 'break', 'continue'].includes(String(node.type))
    if (terminal && next.length) throw Error(node.id + ' · 终止节点不能有出线')
    if (!terminal && !next.length) throw Error(node.id + ' · 请连接后续节点')
    for (const edge of next) {
      const target = nodes.find((n) => n.id === edge.targetNodeID)
      if (!target) throw Error(node.id + ' · 连线目标不存在')
      visit(target)
    }
    visiting.delete(node.id)
    seen.add(node.id)
  }
  visit(starts[0])
  const detached = nodes.find((n) => !seen.has(n.id) && n.type !== 'block-end')
  if (detached) throw Error(detached.id + ' · 请连接到循环开始节点')
}

export function checkParameters(
  { nodes, edges }: WorkflowJSON,
  outer: Sources = [],
  seen = new Set<string>(),
) {
  for (const node of nodes) {
    const { type, id } = node
    const d = node.data ?? {}
    const fail = (message: string) => {
      throw Error(id + ' · ' + message)
    }
    if (type === 'http') {
      if (!/^https?:\/\//i.test(d.api?.url?.content ?? '') && !d.api?.url?.content?.includes('{{'))
        fail('请填写完整的 HTTP 或 HTTPS 请求地址')
      if (d.body?.bodyType === 'binary' && !d.body.binary?.content) fail('请填写发送内容')
      if (
        ['x-www-form-urlencoded', 'form-data'].includes(d.body?.bodyType) &&
        !(d.body.bodyType === 'form-data' ? d.body.formData : d.body.xWwwFormUrlencoded)
      )
        fail('请添加表单字段')
      if (d.body?.bodyType === 'raw-text' && !d.body.json?.content) fail('请填写发送内容')
    }
    if (type === 'llm') {
      for (const [k, [label]] of Object.entries(modelFields)) {
        const value = d.inputsValues?.[k]?.content
        if (k !== 'systemPrompt' && (value == null || String(value).trim() === '')) fail('请填写' + label)
      }
    }
    if (type === 'code' && !d.script?.content?.trim()) fail('请填写节点脚本')
    if (seen.has(id)) fail('节点标识重复')
    seen.add(id)
    const options = [...outer, ...sources(nodes, id)]
    if (type === 'loop') {
      if (!options.some((o) => o.value === JSON.stringify(d.loopFor?.content) && o.schema.type === 'array'))
        fail('请选择遍历列表')
      const child = { nodes: node.blocks ?? [], edges: node.edges ?? [] }
      checkBody(child, id)
      checkParameters(child, [...locals(node, options), ...options], seen)
      const results = loopResults(node, options)
      for (const [name, ref] of Object.entries<Binding>(d.loopOutputs ?? {})) {
        if (!results.some((o) => o.value === JSON.stringify(ref.content)))
          fail('请重新选择汇总字段 ' + name + ' 的来源')
      }
    }
    if (type === 'condition') {
      const outgoing = edges.filter((e) => e.sourceNodeID === id)
      for (const rule of d.conditions ?? []) {
        if (!options.some((o) => o.value === JSON.stringify(rule.value?.left?.content)))
          fail('请选择判断字段')
        if (!outgoing.some((e) => e.sourcePortID === rule.key)) fail('请为每条规则选择后续节点')
      }
      if (!outgoing.some((e) => e.sourcePortID === 'else')) fail('请选择否则前往的节点')
      if (outgoing.some((e) => !e.sourcePortID)) fail('请将未分配的连线指定给分支或断开该连线')
    }
    for (const [key, binding] of Object.entries<Binding>(d.inputsValues ?? {})) {
      if (
        binding?.type === 'ref' &&
        binding.content?.length <= 2 &&
        !options.some(
          (o) =>
            o.value === JSON.stringify(binding.content) &&
            o.schema.type === d.inputs?.properties?.[key]?.type,
        )
      )
        fail('请检查 ' + key + ' 的输入来源和类型')
    }
  }
}

// 草稿和已发布版本可能同名不同类型，只复用结构相同的输入。
export function formValues(schema: Schema, previous: Schema | undefined, values: Record<string, unknown>) {
  const entries = Object.entries(schema.properties ?? {}).flatMap(([k, field]) => {
    if (Object.hasOwn(values, k) && JSON.stringify(field) === JSON.stringify(previous?.properties?.[k]))
      return [[k, values[k]]]
    if (schema.required?.includes(k) && ['boolean', 'array', 'object'].includes(field.type))
      return [[k, empty(field.type)]]
    return []
  })
  return Object.fromEntries(entries)
}
