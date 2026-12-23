import test from 'node:test'
import assert from 'node:assert/strict'
import { workflowEntry } from '../src/workflowEntry.ts'

const nodes = [{ id: 'second' }, { id: 'first' }]
const edges = [{ from: 'first', to: 'second' }]

test('删除默认节点后从连线推导入口，不依赖节点顺序或旧入口', () => {
  assert.equal(workflowEntry({ nodes, edges, entry: 'concept' }), 'first')
  assert.equal(workflowEntry({ nodes, edges, entry: 'second' }, true), 'first')
  assert.equal(workflowEntry({ nodes: [nodes[0]], edges: [], entry: 'concept' }, true), 'second')
})

test('允许编辑断开的草稿，发布时拒绝多入口和无入口', () => {
  const disconnected = { nodes, edges: [], entry: 'concept' }
  assert.equal(workflowEntry(disconnected), '')
  assert.throws(() => workflowEntry(disconnected, true), /多个入口/)
  assert.throws(() => workflowEntry({ nodes, edges: [...edges, { to: 'first' }], entry: 'first' }, true), /循环/)
})
