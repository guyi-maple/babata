import { useImperativeHandle, useRef, useState, type Ref } from 'react'
import { Button, Select, Space } from 'antd'
import { Code2, Play, Flag, Boxes, Maximize, Network } from 'lucide-react'
import {
  FreeLayoutEditor,
  WorkflowNodeRenderer,
  type FreeLayoutPluginContext,
  type WorkflowNodeProps,
} from '@flowgram.ai/free-layout-editor'
import '@flowgram.ai/free-layout-editor/index.css'
import { locals, loopBlock, sources } from './flowFields.ts'
import {
  assemble,
  type ParentCanvas,
  makeNode,
  position,
  snapshot,
  visual,
  type NativeGraph,
} from './flowgram.ts'
import { useAction } from './ui'
import { NodeParameters } from './NodeParameters'
import './workflow.css'

const labels: Record<string, string> = {
  start: '开始',
  end: '结束',
  code: '代码',
  condition: '条件',
  http: 'HTTP 请求',
  llm: '大模型',
  loop: '循环',
  'block-start': '循环开始',
  'block-end': '循环结束',
  break: '结束循环',
  continue: '跳过本轮',
}
function Step({ node, select }: WorkflowNodeProps & { select: (id: string) => void }) {
  const type = String(node.flowNodeType)
  const Icon = type === 'start' ? Play : type === 'end' ? Flag : type === 'code' ? Code2 : Boxes
  return (
    <WorkflowNodeRenderer node={node}>
      <div onClick={() => select(node.id)} className="flowCard" data-kind={type}>
        <Icon size={18} />
        <strong>{labels[type] ?? type}</strong>
        <small>{node.id}</small>
      </div>
    </WorkflowNodeRenderer>
  )
}

export function NativeCanvas({
  source,
  ref,
  executors,
}: {
  source: NativeGraph
  ref: Ref<{ read: () => NativeGraph }>
  executors?: string[]
}) {
  const [parents, setParents] = useState<ParentCanvas[]>([])
  const parent = parents.at(-1)
  const owner = parent?.graph.document.nodes.find((n) => n.id === parent.id)
  const outer = owner && parent ? [...locals(owner, parent.scope), ...parent.scope] : []
  const [graph, setGraph] = useState(source)
  const [epoch, reset] = useState(0)
  const editor = useRef<FreeLayoutPluginContext>(null)
  const [selected, select] = useState(source.document?.nodes?.[0]?.id)
  const [links, setLinks] = useState(source.document.edges)
  const [kind, setKind] = useState('code')
  const { run } = useAction()
  const enabled = visual(graph)
  const { nodes, edges } = graph.document
  const active = enabled ? nodes.find((n) => n.id === selected) : undefined
  function read() {
    if (!enabled) return graph
    if (!editor.current) throw Error('画布加载中')
    return snapshot(graph, editor.current.document.toJSON())
  }
  useImperativeHandle(ref, () => ({ read: () => assemble(read(), parents) }))
  function enter() {
    if (!active || active.type !== 'loop') return
    const saved = read()
    const scope = [...outer, ...sources(saved.document.nodes, active.id)]
    const block = active.blocks?.length ? active : loopBlock(active.id)
    const child: NativeGraph = {
      schemaVersion: 2,
      layout: 'free',
      document: { nodes: block.blocks ?? [], edges: block.edges ?? [] },
    }
    setParents([...parents, { graph: saved, id: active.id, scope }])
    setKind('condition')
    load(child)
  }
  function back() {
    if (!parent) return
    setParents(parents.slice(0, -1))
    setKind(parents.length === 1 ? 'loop' : 'condition')
    load(assemble(read(), [parent]), parent.id)
  }
  function load(next: NativeGraph, id?: string) {
    setGraph(next)
    setLinks(next.document.edges)
    select(id ?? next.document.nodes[0]?.id)
    reset((v) => v + 1)
  }
  function add() {
    const body = read()
    const list = body.document.nodes
    let i = 0
    const prefix = (parent ? parent.id + '_' : '') + kind + '_'
    while (list.some((n) => n.id === prefix + i)) i++
    const id = prefix + i
    const node = makeNode(kind, id, list.length, active && active.type !== 'end' ? active.id : undefined)
    if (parent) {
      if (kind === 'code') {
        node.data.inputsValues.text = { type: 'ref', content: [parent.id + '_locals', 'item'] }
      }
      // 在已有直连路径中插入普通步骤，分支终点由用户显式指定。
      const direct = body.document.edges.find(
        (e) =>
          e.sourceNodeID === active?.id &&
          list.some((n) => n.id === e.targetNodeID && n.type === 'block-end'),
      )
      if (direct && active && active.type !== 'condition' && !['break', 'continue'].includes(kind)) {
        const end = direct.targetNodeID
        body.document.edges = body.document.edges.map((e) => (e === direct ? { ...e, targetNodeID: id } : e))
        body.document.edges.push({
          sourceNodeID: id,
          targetNodeID: end,
          ...(kind === 'condition' ? { sourcePortID: 'else' } : {}),
        })
      }
      let slot = 1
      while (
        list.some(
          (n) =>
            Math.abs((n.meta?.position?.x ?? 0) - position(slot).x) < 175 &&
            Math.abs((n.meta?.position?.y ?? 0) - position(slot).y) < 90,
        )
      )
        slot++
      node.meta = { position: position(slot) }
    }
    list.push(node)
    load(body, id)
  }
  function remove(id: string) {
    const body = read()
    body.document.nodes = body.document.nodes.filter((n) => n.id !== id)
    body.document.edges = body.document.edges.filter((e) => e.sourceNodeID !== id && e.targetNodeID !== id)
    load(body)
  }
  return (
    <section className="flowPanel panel">
      {parent && (
        <div className="flowTools">
          <Button onClick={() => run('back', async () => back())}>返回上一级</Button>
          <strong>主画布 / {parents.map((p) => p.id).join(' / ')}</strong>
          <small>循环体 · 保存时包含所有层级</small>
        </div>
      )}
      <div className="flowTools">
        {enabled && (
          <>
            <Select
              aria-label="节点类型"
              value={kind}
              onChange={setKind}
              style={{ width: 120 }}
              options={Object.entries(labels)
                .filter(
                  ([type]) =>
                    !type.startsWith('block-') &&
                    !(parent ? ['start', 'end'] : ['break', 'continue']).includes(type),
                )
                .map(([value, label]) => ({ value, label }))}
            />
            <Button type="primary" onClick={() => run('add', async () => add())}>
              添加节点
            </Button>
            <Button
              icon={<Network size={16} />}
              onClick={() =>
                run('layout', async () => {
                  await editor.current?.tools.autoLayout()
                  await editor.current?.tools.fitView()
                })
              }
            >
              自动布局
            </Button>
            <Button icon={<Maximize size={16} />} onClick={() => editor.current?.tools.fitView()}>
              适应画布
            </Button>
          </>
        )}
      </div>
      {enabled ? (
        <div className="flowBody">
          <div className="flowStage">
            <FreeLayoutEditor
              key={epoch}
              ref={editor}
              onContentChange={(ctx, event) => {
                if (event.type === 'ADD_LINE' || event.type === 'DELETE_LINE')
                  setLinks(ctx.document.toJSON().edges)
              }}
              initialData={{
                nodes: nodes.map(({ id, type, meta }, index) => ({
                  id,
                  type,
                  meta: { position: meta?.position ?? position(index) },
                })),
                edges: edges.map(({ sourceNodeID, targetNodeID }) => ({ sourceNodeID, targetNodeID })),
              }}
              nodeRegistries={Array.from(new Set(nodes.map((n) => n.type)), (type) => ({
                type,
                meta: {
                  defaultPorts:
                    type === 'start' || type === 'block-start'
                      ? [{ type: 'output' }]
                      : ['end', 'block-end', 'break', 'continue'].includes(String(type))
                        ? [{ type: 'input' }]
                        : [{ type: 'input' }, { type: 'output' }],
                },
              }))}
              materials={{
                renderDefaultNode: (props: WorkflowNodeProps) => <Step {...props} select={select} />,
              }}
            />
          </div>
          <div className="flowInspector" key={selected}>
            {active ? (
              <>
                <Space>
                  <strong>{labels[String(active.type)] ?? active.type}</strong>
                  <small>{active.id}</small>
                </Space>
                <NodeParameters
                  key={active.id}
                  node={active}
                  outer={outer}
                  enter={() => run('enter', async () => enter())}
                  nodes={nodes}
                  links={links}
                  update={(next) =>
                    setGraph({
                      ...graph,
                      document: { ...graph.document, nodes: nodes.map((n) => (n.id === next.id ? next : n)) },
                    })
                  }
                  route={(key, target) =>
                    run('route', async () => {
                      const body = read()
                      const rest = body.document.edges.filter(
                        (e) => e.sourceNodeID !== active.id || e.sourcePortID !== key,
                      )
                      if (target) {
                        if (
                          rest.some(
                            (e) =>
                              e.sourceNodeID === active.id && e.targetNodeID === target && e.sourcePortID,
                          )
                        )
                          throw Error('每条分支请选择不同的后续节点')
                        const edge = rest.find(
                          (e) => e.sourceNodeID === active.id && e.targetNodeID === target,
                        )
                        if (edge) rest[rest.indexOf(edge)] = { ...edge, sourcePortID: key }
                        else rest.push({ sourceNodeID: active.id, sourcePortID: key, targetNodeID: target })
                      }
                      body.document.edges = rest
                      load(body, active.id)
                    })
                  }
                />
                {links
                  .filter((e) => e.sourceNodeID === active.id)
                  .map((edge) => (
                    <Button
                      key={edge.targetNodeID}
                      onClick={() =>
                        run('unlink', async () => {
                          const body = read()
                          body.document.edges = body.document.edges.filter(
                            (e) => e.sourceNodeID !== active.id || e.targetNodeID !== edge.targetNodeID,
                          )
                          load(body, active.id)
                        })
                      }
                    >
                      断开 → {edge.targetNodeID}
                    </Button>
                  ))}
                {executors && !executors.includes(String(active.type)) && <p>当前运行时未启用此节点。</p>}
                {parent && !['block-end', 'condition', 'break', 'continue'].includes(String(active.type)) && (
                  <Select<string>
                    aria-label="连接后续节点"
                    placeholder="连接后续节点"
                    value={undefined}
                    options={nodes
                      .filter(
                        (n) =>
                          n.id !== active.id &&
                          n.type !== 'block-start' &&
                          !links.some((e) => e.sourceNodeID === active.id && e.targetNodeID === n.id),
                      )
                      .map((n) => ({ value: n.id, label: labels[String(n.type)] + ' · ' + n.id }))}
                    onChange={(target) =>
                      run('link', async () => {
                        const body = read()
                        body.document.edges.push({ sourceNodeID: active.id, targetNodeID: target })
                        load(body, active.id)
                      })
                    }
                  />
                )}
                {!['block-start', 'block-end'].includes(String(active.type)) && (
                  <Button danger onClick={() => run('remove', async () => remove(active.id))}>
                    删除节点
                  </Button>
                )}
              </>
            ) : (
              <p>添加或选择节点以编辑参数</p>
            )}
          </div>
        </div>
      ) : (
        <p className="flowNotice">该文档包含特殊布局、端口或未完成的结构，当前仅支持保留原始文档。</p>
      )}
    </section>
  )
}
