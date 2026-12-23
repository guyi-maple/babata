import { useRef, useState } from 'react'
import { Button, Input, Select, Space, Tag } from 'antd'
import {
  FreeLayoutEditor,
  WorkflowNodeRenderer,
  type FreeLayoutPluginContext,
  type WorkflowNodeProps,
} from '@flowgram.ai/free-layout-editor'
import '@flowgram.ai/free-layout-editor/index.css'
import { api, useList, type Agent } from './api'
import { Header, useAction } from './ui'
import { workflowEntry } from './workflowEntry.ts'
import type { Go } from './Workspace'

type Block = { id: string; type: string; ref?: string; input?: Record<string, string>; targetHeightMm?: number }
type Edge = { from: string; to: string; when?: string }
type Graph = {
  layout?: Record<string, { x: number; y: number }>
  schemaVersion: number
  entry: string
  nodes: Block[]
  edges: Edge[]
  policy: object
}
type Draft = { id: string; name: string; body: Graph; version: number; published: number }
const initial: Graph = {
  schemaVersion: 1,
  entry: 'concept',
  policy: { maxSteps: 20, timeoutSeconds: 600 },
  nodes: [
    { id: 'concept', type: 'TOOL', ref: 'comfy.image@1', input: { prompt: '${input.text}' } },
    {
      id: 'clip',
      type: 'TOOL',
      ref: 'video.compose@1',
      input: { artifactId: '${steps.concept.output.artifactId}' },
    },
  ],
  edges: [{ from: 'concept', to: 'clip' }],
}
const pretty = (data: unknown) => JSON.stringify(data, null, 2)

export default function Workflow({ go }: { go: Go }) {
  const drafts = useList<Draft>('workflows')
  const agents = useList<Agent>('agents')
  const [draft, setDraft] = useState<Draft>()
  const [name, setName] = useState('')
  const [graph, setGraph] = useState(initial)
  const [code, setCode] = useState(pretty(initial))
  const [text, setText] = useState('')
  const [selected, select] = useState('concept')
  const [epoch, reset] = useState(0)
  const editor = useRef<FreeLayoutPluginContext>(null)
  const { run, busy } = useAction()
  const active = graph.nodes.find((n) => n.id === selected)
  const options = [
    { label: '图片 · ComfyUI', value: 'comfy.image@1' },
    { label: '视频 · FFmpeg', value: 'video.compose@1' },
    { label: '浮雕 · Blender', value: 'blender.model@1' },
    ...(agents.data || [])
      .filter((a) => a.currentVersionId)
      .map((a) => ({ label: a.name, value: 'agent:' + a.id + '@' + a.currentVersionId })),
  ]
  function load(source: Graph, id?: string) {
    // 旧草稿可能仍引用已删除的模板节点，重开时同步修正 JSON 与选中项。
    const body = { ...source, entry: workflowEntry(source) }
    setGraph(body)
    setCode(pretty(body))
    select(id ?? body.entry)
    reset((n) => n + 1)
  }
  function read(publish = false) {
    if (code !== pretty(graph)) throw Error('请先应用 JSON 修改')
    const canvas = editor.current!.document.toJSON()
    const nodes = graph.nodes.filter((n) => canvas.nodes.some((v) => v.id === n.id))
    const edges = canvas.edges.map(
      ({ sourceNodeID: from, targetNodeID: to }) =>
        graph.edges.find((e) => e.from === from && e.to === to) ?? { from, to },
    )
    const layout = Object.fromEntries(canvas.nodes.map((n) => [n.id, n.meta?.position ?? { x: 0, y: 0 }]))
    const body = { ...graph, nodes, edges, layout }
    return { ...body, entry: workflowEntry(body, publish) }
  }
  function edit(patch: Partial<Block>) {
    const body = read()
    load({ ...body, nodes: body.nodes.map((n) => (n.id === selected ? { ...n, ...patch } : n)) }, selected)
  }
  function open(row?: Draft) {
    setDraft(row)
    setName(row?.name ?? '')
    load(row?.body ?? initial)
  }
  async function save(publish: boolean) {
    const body = read(publish)
    if (!name.trim() || !body.nodes.length) throw Error('请填写名称并添加节点')
    const row = draft
      ? await api<Draft>('workflows/' + draft.id, { method: 'PUT', revision: draft.version, body })
      : await api<Draft>('workflows', { body: { name, ...body } })
    open(row)
    await drafts.refetch()
    if (publish) {
      await api('workflows/' + row.id + '/publish', { revision: row.version, body: {} })
      open(await api<Draft>('workflows/' + row.id))
      await drafts.refetch()
    }
  }
  return (
    <>
      <Header title="工作流工作室" sub="拖动端口连接节点，点击节点设置能力与输入映射。">
        <Button onClick={() => open()}>新建工作流</Button>
      </Header>
      <Space wrap>
        <Select
          aria-label="打开草稿"
          placeholder="打开草稿"
          style={{ width: 190 }}
          value={draft?.id}
          options={drafts.data?.filter((d) => d.body.nodes).map((d) => ({ value: d.id, label: d.name }))}
          onChange={(id) => open(drafts.data?.find((d) => d.id === id))}
        />
        <Input
          placeholder="工作流名称"
          value={name}
          disabled={!!draft}
          onChange={(e) => setName(e.target.value)}
        />
        <Button disabled={!!busy} onClick={() => run('save', () => save(false), '草稿已保存')}>
          保存草稿
        </Button>
        <Button type="primary" disabled={!!busy} onClick={() => run('publish', () => save(true), '已发布新版本')}>
          校验并发布
        </Button>
        {!!draft?.published && <Tag color="green">已发布 V{draft.published}</Tag>}
      </Space>
      <div
        className="panel"
        style={{
          margin: '18px 0',
          padding: 0,
          overflow: 'hidden',
          height: 350,
          position: 'relative',
          background: '#f5f6fc',
        }}
      >
        <FreeLayoutEditor
          ref={editor}
          key={epoch}
          initialData={{
            nodes: graph.nodes.map((n, i) => ({
              id: n.id,
              type: 'step',
              meta: {
                position: graph.layout?.[n.id] ?? { x: 150 + (i % 3) * 245, y: 100 + Math.floor(i / 3) * 130 },
              },
            })),
            edges: graph.edges.map((e) => ({ sourceNodeID: e.from, targetNodeID: e.to })),
          }}
          nodeRegistries={[{ type: 'step', meta: { defaultPorts: [{ type: 'input' }, { type: 'output' }] } }]}
          materials={{
            renderDefaultNode: ({ node }: WorkflowNodeProps) => (
              <WorkflowNodeRenderer node={node}>
                <div
                  onClick={() => select(node.id)}
                  style={{
                    background: 'white',
                    padding: '14px 20px',
                    borderRadius: 12,
                    border: '1px solid #9684ef',
                    cursor: 'pointer',
                  }}
                >
                  <strong>{node.id}</strong>
                  <br />
                  <small>{graph.nodes.find((n) => n.id === node.id)?.ref ?? '节点'}</small>
                </div>
              </WorkflowNodeRenderer>
            ),
          }}
        />
      </div>
      <Space wrap>
        <Button
          onClick={() =>
            run('add', async () => {
              const body = read()
              const id = 'step' + Date.now()
              load({ ...body, nodes: [...body.nodes, { ...initial.nodes[0], id }] }, id)
            })
          }
        >
          添加节点
        </Button>
        {active && (
          <>
            <Tag>{active.id}</Tag>
            <Select
              style={{ width: 200 }}
              value={active.ref}
              options={options}
              onChange={(ref) =>
                run('edit', async () => {
                  const key = ref.startsWith('agent:') ? 'text' : ref.startsWith('comfy') ? 'prompt' : 'artifactId'
                  edit({
                    ref,
                    targetHeightMm: ref === 'blender.model@1' ? active.targetHeightMm : undefined,
                    type: key === 'text' ? 'AGENT' : 'TOOL',
                    input: { [key]: Object.values(active.input ?? {})[0] ?? '${input.text}' },
                  })
                })
              }
            />
            {active.input && (
              <Input
                key={epoch + active.id}
                style={{ width: 290 }}
                aria-label="输入映射"
                defaultValue={Object.values(active.input)[0]}
                onBlur={(e) => {
                  const key = Object.keys(active.input!)[0]
                  if (e.target.value !== active.input![key])
                    run('edit', async () => edit({ input: { [key]: e.target.value } }))
                }}
              />
            )}
          </>
        )}
      </Space>
      <details style={{ margin: '22px 0' }}>
        <summary>高级设置 · 工作流 JSON</summary>
        <Input.TextArea rows={12} value={code} onChange={(e) => setCode(e.target.value)} />
        <Button
          onClick={() =>
            run('apply', async () => {
              const data = JSON.parse(code)
              if (
                !Array.isArray(data.nodes) ||
                !Array.isArray(data.edges) ||
                !data.nodes.every((n: Block) => typeof n?.id === 'string')
              )
                throw Error('图格式无效')
              load(data)
            })
          }
        >
          应用 JSON
        </Button>
        <Button onClick={() => run('sync', async () => load(read()))}>读取画布连线</Button>
      </details>
      <Space>
        <Input placeholder="运行输入 text" value={text} onChange={(e) => setText(e.target.value)} />
        <Button
          disabled={!draft?.published || !text || !!busy}
          onClick={() =>
            run('start', async () => {
              const result = await api<{ runId: string }>('workflows/' + draft!.id + '/runs', {
                key: crypto.randomUUID(),
                body: { text },
              })
              go('tasks', 'run-' + result.runId)
            })
          }
        >
          运行已发布版本
        </Button>
      </Space>
    </>
  )
}
