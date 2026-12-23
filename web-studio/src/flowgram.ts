import { defaults, loopBlock, withResults } from './flowFields.ts'
import type { WorkflowJSON, WorkflowNodeJSON } from '@flowgram.ai/free-layout-editor'

export type NativeGraph = {
  schemaVersion: 2
  layout: 'free' | 'fixed'
  document: WorkflowJSON
  editor?: object
  execution?: WorkflowJSON
}

const fields = { type: 'object', properties: { text: { type: 'string' } } }
const reference = (id: string) => ({ text: { type: 'ref', content: [id, 'text'] } })

export function position(index: number) {
  return { x: 115 + (index % 3) * 225, y: 135 + Math.floor(index / 3) * 140 }
}

export function makeNode(type: string, id: string, index: number, upstream = 'start_0'): WorkflowNodeJSON {
  const meta = { position: position(index) }
  if (type === 'loop') return { id, type, meta, ...loopBlock(id) }
  const inputs = { inputs: fields, inputsValues: reference(upstream) }
  const data =
    type === 'start'
      ? { outputs: { ...fields, required: ['text'] } }
      : type === 'end'
        ? inputs
        : type === 'code'
          ? {
              ...inputs,
              outputs: fields,
              script: {
                language: 'javascript',
                content: 'async function main({ params }) {\n  return { text: params.text.trim() }\n}',
              },
            }
          : defaults(type)
  return { id, type, meta, data }
}

export const template: NativeGraph = {
  schemaVersion: 2,
  layout: 'free',
  document: {
    nodes: [
      makeNode('start', 'start_0', 0),
      makeNode('code', 'code_0', 1),
      makeNode('end', 'end_0', 2, 'code_0'),
    ],
    edges: [
      { sourceNodeID: 'start_0', targetNodeID: 'code_0' },
      { sourceNodeID: 'code_0', targetNodeID: 'end_0' },
    ],
  },
}

// 固定布局、子画布和自定义端口需要对应插件，避免默认端口覆盖原始连线。
export function visual(graph: NativeGraph) {
  const { nodes, edges } = graph.document
  if (graph.layout !== 'free' || !Array.isArray(nodes) || !Array.isArray(edges)) return false
  const ids = new Map(nodes.map((n) => [n?.id, n?.type]))
  const pairs = new Set(edges.map((e) => JSON.stringify([e?.sourceNodeID, e?.targetNodeID])))
  return (
    ids.size === nodes.length &&
    pairs.size === edges.length &&
    nodes.every(
      (n) =>
        typeof n?.id === 'string' &&
        n.id.trim() &&
        typeof n.type === 'string' &&
        n.type.trim() &&
        (n.type === 'loop' || (n.blocks === undefined && n.edges === undefined)) &&
        (!n.meta?.position || [n.meta.position.x, n.meta.position.y].every(Number.isFinite)),
    ) &&
    edges.every(
      (e) =>
        ids.has(e?.sourceNodeID) &&
        ids.has(e?.targetNodeID) &&
        e.sourceNodeID !== e.targetNodeID &&
        (e.sourcePortID == null || ids.get(e.sourceNodeID) === 'condition') &&
        e.targetPortID == null &&
        ids.get(e.sourceNodeID) !== 'end' &&
        ids.get(e.targetNodeID) !== 'start',
    )
  )
}

// 只合并画布实际管理的位置和拓扑，保留未知插件字段和业务表单。
export function snapshot(graph: NativeGraph, canvas: WorkflowJSON): NativeGraph {
  const doc = graph.document
  const positions = new Map(canvas.nodes.map((n) => [n.id, n.meta?.position]))
  const nodes = doc.nodes
    .filter((n) => positions.has(n.id))
    .map((n) => ({ ...n, meta: { ...n.meta, position: positions.get(n.id) } }))
  const edges = canvas.edges.map(
    ({ sourceNodeID, targetNodeID }) =>
      doc.edges.find((e) => e.sourceNodeID === sourceNodeID && e.targetNodeID === targetNodeID) ?? {
        sourceNodeID,
        targetNodeID,
      },
  )
  return { ...graph, document: { ...doc, nodes, edges } }
}

export type ParentCanvas = { graph: NativeGraph; id: string; scope: import('./flowFields.ts').Sources }

// 保存时从当前画布逐层回填 blocks 和 edges，避免用户必须先返回主画布。
export function assemble(child: NativeGraph, parents: ParentCanvas[]) {
  return parents.reduceRight((current, { graph, id, scope }) => {
    const nodes = graph.document.nodes.map((n) => {
      if (n.id !== id) return n
      const loop = { ...n, blocks: current.document.nodes, edges: current.document.edges }
      return loop.data?.loopOutputs ? withResults(loop, scope, loop.data.loopOutputs) : loop
    })
    return { ...graph, document: { ...graph.document, nodes } }
  }, child)
}
