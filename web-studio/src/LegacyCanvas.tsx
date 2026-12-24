import { useImperativeHandle, type Ref, useRef, useState } from 'react'
import { Button, InputNumber, Select, Space, Tag } from 'antd'
import {
  FreeLayoutEditor,
  WorkflowNodeRenderer,
  type FreeLayoutPluginContext,
  type WorkflowNodeProps,
} from '@flowgram.ai/free-layout-editor'
import '@flowgram.ai/free-layout-editor/index.css'
import { useList, type AgentConnector } from './api'
import { useAction } from './ui'
import { workflowEntry } from './workflowEntry.ts'

type Block = {
  id: string
  type: string
  ref?: string
  input?: Record<string, string>
  targetHeightMm?: number
}
type Edge = { from: string; to: string; when?: string }
export type Graph = {
  layout?: Record<string, { x: number; y: number }>
  schemaVersion: 1
  entry: string
  nodes: Block[]
  edges: Edge[]
  policy: object
}
export const initial: Graph = {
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
export function LegacyCanvas({
  source,
  ref,
}: {
  source: Graph
  ref: Ref<{ read: (publish: boolean) => Graph }>
}) {
  const [original] = useState(() => ({ ...source, entry: workflowEntry(source) }))
  useImperativeHandle(ref, () => ({ read }))
  const agents = useList<AgentConnector>('connectors/agents')
  const [graph, setGraph] = useState(original)
  const [selected, select] = useState(original.entry)
  const [epoch, reset] = useState(0)
  const editor = useRef<FreeLayoutPluginContext>(null)
  const { run } = useAction()
  const active = graph.nodes.find((n) => n.id === selected)
  const options = [
    { label: '图片 · ComfyUI', value: 'comfy.image@1' },
    { label: '三视图轮廓 · Blender', value: 'blender.hull@1' },
    { label: '双镜头 · 需要作业音轨与字幕', value: 'video.montage@1' },
    { label: '视频 · FFmpeg', value: 'video.compose@1' },
    { label: '浮雕 · Blender', value: 'blender.model@1' },
    ...(agents.data || [])
      .filter((a) => a.available)
      .map((a) => ({ label: a.name, value: 'agent-connector:' + a.id + '@1' })),
  ]
  function load(source: Graph, id?: string) {
    // 旧草稿可能仍引用已删除的模板节点，重开时同步修正入口与选中项。
    const body = { ...source, entry: workflowEntry(source) }
    setGraph(body)
    select(id ?? body.entry)
    reset((n) => n + 1)
  }
  function read(publish = false) {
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
  return (
    <>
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
                position: graph.layout?.[n.id] ?? {
                  x: 150 + (i % 3) * 245,
                  y: 100 + Math.floor(i / 3) * 130,
                },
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
                  const key = ref.startsWith('agent-connector:')
                    ? 'text'
                    : ref.startsWith('comfy')
                      ? 'prompt'
                      : 'artifactId'
                  edit({
                    ref,
                    targetHeightMm: ['blender.model@1','blender.hull@1'].includes(ref) ? active.targetHeightMm : undefined,
                    type: key === 'text' ? 'AGENT' : 'TOOL',
                    input: { [key]: Object.values(active.input ?? {})[0] ?? '${input.text}' },
                  })
                })
              }
            />
            {active.input &&
              Object.entries(active.input).map(([key, value]) => (
                <div key={key}>
                  <small>
                    {{
                      prompt: '图片提示词',
                      text: '发送给 Agent 的文本',
                      artifactId: '上游生成的文件标识',
                      audioId: '录音标识',
                      draft: '待处理草稿',
                    }[key] ?? key}{' '}
                    · 选择输入来源
                  </small>
                  <Select
                    style={{ width: 250, display: 'block' }}
                    aria-label="输入映射"
                    value={value}
                    options={[
                      { value: '${input.text}', label: '运行输入 · 文本' },
                      ...graph.nodes
                        .filter((n) => n !== active)
                        .map((n) => ({
                          value:
                            '${steps.' +
                            n.id +
                            '.output.' +
                            (n.type === 'AGENT' ? 'text' : 'artifactId') +
                            '}',
                          label: n.id + (n.type === 'AGENT' ? ' · 回答文本' : ' · 文件标识'),
                        })),
                    ]}
                    onChange={(v) => edit({ input: { ...active.input, [key]: v } })}
                  />
                </div>
              ))}
            {['blender.model@1','blender.hull@1'].includes(active.ref ?? '') && (
              <label>
                浮雕目标高度（毫米，1–500）
                <InputNumber
                  min={1}
                  max={500}
                  precision={0}
                  value={active.targetHeightMm ?? 160}
                  onChange={(v) => edit({ targetHeightMm: v ?? 160 })}
                />
              </label>
            )}
          </>
        )}
      </Space>
      <div className="flowActions" style={{ margin: '16px 0' }}>
        <Button
          danger
          disabled={!active}
          onClick={() => {
            const body = read()
            load({
              ...body,
              nodes: body.nodes.filter((n) => n.id !== selected),
              edges: body.edges.filter((e) => e.from !== selected && e.to !== selected),
            })
          }}
        >
          删除节点
        </Button>
        {Object.entries({
          maxSteps: ['最多执行步数', 64, 20],
          timeoutSeconds: ['超时时间（秒）', 3600, 3600],
        } as const).map(([key, [title, max, fallback]]) => (
          <label key={key}>
            {title}{' '}
            <InputNumber
              min={1}
              max={max}
              precision={0}
              value={(graph.policy as Record<string, number>)[key] ?? fallback}
              onChange={(v) => setGraph({ ...graph, policy: { ...graph.policy, [key]: v ?? fallback } })}
            />
          </label>
        ))}
      </div>
    </>
  )
}
