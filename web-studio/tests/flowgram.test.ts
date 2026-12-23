import { checkParameters, formValues, inputSchema, rename, sources, unique } from '../src/flowFields.ts'
import test from 'node:test'
import assert from 'node:assert/strict'
import { assemble, makeNode, snapshot, template, visual } from '../src/flowgram.ts'

test('画布同步位置、删除和新连线，保留节点表单、边数据及插件配置', () => {
  const original = structuredClone(template)
  original.editor = { zoom: 0.75 }
  original.document.edges[0].data = { label: '保留' }
  const canvas = structuredClone(original.document)
  canvas.nodes[0].meta = { position: { x: 42, y: 13 } }
  canvas.nodes.pop()
  canvas.edges.pop()
  canvas.edges.push({ sourceNodeID: 'code_0', targetNodeID: 'start_0' })
  const saved = snapshot(original, canvas)
  assert.deepEqual(saved.editor, original.editor)
  assert.equal(saved.document.nodes.length, 2)
  assert.deepEqual(saved.document.nodes[0].meta, canvas.nodes[0].meta)
  assert.deepEqual(saved.document.nodes[1].data, original.document.nodes[1].data)
  assert.deepEqual(saved.document.edges, canvas.edges)
  assert.equal(original.document.nodes.length, 3)
})

test('特殊画布保留原生 JSON，避免丢失子图、端口、平行边或悬空连线', () => {
  assert.ok(visual(template))
  assert.equal(visual({ ...template, layout: 'fixed' }), false)
  const graph = structuredClone(template)
  graph.document.nodes[1].blocks = []
  assert.equal(visual(graph), false)
  delete graph.document.nodes[1].blocks
  graph.document.edges[0].sourcePortID = 0
  assert.equal(visual(graph), false)
  delete graph.document.edges[0].sourcePortID
  graph.document.edges.push(graph.document.edges[0])
  assert.equal(visual(graph), false)
  graph.document.edges.pop()
  graph.document.nodes.pop()
  assert.equal(visual(graph), false)
})

test('新增节点按执行器契约生成默认参数，未完成配置时提示具体字段', () => {
  checkParameters(template.document)
  for (const [type, error] of [
    ['llm', '模型名称'],
    ['http', '请求地址'],
    ['condition', '判断字段'],
    ['loop', '遍历列表'],
  ]) {
    const node = makeNode(type, type + '_0', 3)
    assert.throws(() => checkParameters({ nodes: [node], edges: [] }), new RegExp(error))
  }
  const http = makeNode('http', 'http_0', 3)
  assert.deepEqual(http.data.timeout, { timeout: 10000, retryTimes: 0 })
  assert.equal(http.data.api.url.type, 'template')
  assert.equal(http.data.outputs.properties.statusCode.type, 'number')
  const llm = makeNode('llm', 'llm_0', 3)
  assert.deepEqual(llm.data.inputsValues.temperature, { type: 'constant', content: 0.7 })
  assert.equal(llm.data.inputs.properties.temperature.type, 'number')
})

test('运行表单来自指定版本的开始节点，保留字段类型和必填约束', () => {
  const draft = structuredClone(template)
  draft.document.nodes[0].data.outputs = {
    type: 'object',
    properties: { count: { type: 'number' } },
    required: ['count'],
  }
  assert.deepEqual(inputSchema(template).required, ['text'])
  assert.equal(inputSchema(draft).properties?.count.type, 'number')
  assert.deepEqual(inputSchema({ ...draft, layout: 'fixed', execution: template.document }).required, [
    'text',
  ])
  assert.throws(() => checkParameters(draft.document), /code_0.*输入来源/)
  assert.equal(sources(draft.document.nodes, 'code_0')[0].schema.type, 'number')
  assert.deepEqual(rename({ field1: 1, field2: 2 }, 'field1', 'n'), { n: 1, field2: 2 })
  assert.equal(unique({ field1: 1, field3: 3 }), 'field2')
})

test('条件端口和循环子流程在画布重开后保留', () => {
  const loop = makeNode('loop', 'loop_0', 3)
  assert.ok(loop.blocks?.every((n) => n.meta?.position))
  const condition = makeNode('condition', 'condition_0', 4)
  const doc = {
    nodes: [condition, loop],
    edges: [{ sourceNodeID: condition.id, targetNodeID: loop.id, sourcePortID: 'if_1' }],
  }
  const graph = { ...template, document: doc }
  assert.ok(visual(graph))
  const saved = snapshot(graph, {
    nodes: doc.nodes,
    edges: [{ sourceNodeID: condition.id, targetNodeID: loop.id }],
  })
  assert.deepEqual(saved.document, doc)
})

test('已发布输入仅复用同名同类型的值，布尔与列表必填项有可提交的初始值', () => {
  const before = { type: 'object', properties: { a: { type: 'string' }, b: { type: 'string' } } }
  const current = {
    type: 'object',
    properties: {
      a: { type: 'string' },
      b: { type: 'number' },
      c: { type: 'array' },
      d: { type: 'boolean' },
    },
    required: ['c', 'd'],
  }
  assert.deepEqual(formValues(current, before, { a: 'A', b: 'B', removed: true }), {
    a: 'A',
    c: [],
    d: false,
  })
})

function loopFixture() {
  const start = makeNode('start', 'start_0', 0)
  start.data.outputs = { type: 'object', properties: { list: { type: 'array', items: { type: 'string' } } } }
  const loop = makeNode('loop', 'loop_0', 1)
  loop.data.loopFor = { type: 'ref', content: [start.id, 'list'] }
  const graph = {
    ...template,
    document: { nodes: [start, loop], edges: [{ sourceNodeID: start.id, targetNodeID: loop.id }] },
  }
  return { graph, loop, scope: sources(graph.document.nodes, loop.id) }
}

test('循环仅用节点和连线完成过滤，校验断线、循环引用和失效的汇总来源', () => {
  const { graph, loop } = loopFixture()
  assert.deepEqual(
    loop.blocks?.map((n) => n.type),
    ['block-start', 'block-end'],
  )
  const condition = makeNode('condition', 'test', 2)
  condition.data.conditions[0].value.left.content = ['loop_0_locals', 'item']
  const skip = makeNode('continue', 'skip', 3)
  loop.blocks!.push(condition, skip)
  loop.edges = [
    { sourceNodeID: 'loop_0_start', targetNodeID: 'test' },
    { sourceNodeID: 'test', sourcePortID: 'if_1', targetNodeID: 'skip' },
    { sourceNodeID: 'test', sourcePortID: 'else', targetNodeID: 'loop_0_end' },
  ]
  checkParameters(graph.document)
  loop.edges[2].targetNodeID = 'test'
  assert.throws(() => checkParameters(graph.document), /环形连线/)
  loop.edges[2].targetNodeID = 'loop_0_end'
  loop.data.loopOutputs.results.content = ['removed', 'text']
  assert.throws(() => checkParameters(graph.document), /汇总字段/)
  loop.edges = []
  assert.throws(() => checkParameters(graph.document), /连接后续节点/)
})

test('在嵌套循环内保存会回填每层的节点、参数、线和坐标，保持主画布原快照不变', () => {
  const { graph, loop, scope } = loopFixture()
  const inner = makeNode('loop', 'inner', 2)
  inner.data.loopFor = loop.data.loopFor
  const middle = {
    ...template,
    document: {
      nodes: [...loop.blocks!, inner],
      edges: [
        { sourceNodeID: 'loop_0_start', targetNodeID: 'inner' },
        { sourceNodeID: 'inner', targetNodeID: 'loop_0_end' },
      ],
    },
  }
  const http = makeNode('http', 'inner_http', 2)
  http.data.api.url.content = 'https://example.com'
  const child = {
    ...template,
    document: {
      nodes: [...inner.blocks!, http],
      edges: [
        { sourceNodeID: 'inner_start', targetNodeID: http.id },
        { sourceNodeID: http.id, targetNodeID: 'inner_end' },
      ],
    },
  }
  const saved = assemble(child, [
    { graph, id: loop.id, scope },
    { graph: middle, id: inner.id, scope },
  ])
  checkParameters(saved.document)
  const nested = saved.document.nodes[1].blocks![2]
  assert.deepEqual(nested.blocks, child.document.nodes)
  assert.deepEqual(nested.edges, child.document.edges)
  assert.equal(loop.blocks?.length, 2)
})

test('旧版循环中的代码节点和映射原样保留', () => {
  const { graph, loop, scope } = loopFixture()
  const code = makeNode('code', 'loop_0_step', 1)
  code.data.inputsValues.text.content = ['loop_0_locals', 'item']
  loop.data.loopOutputs.results.content = [code.id, 'text']
  loop.blocks!.push(code)
  loop.edges = [
    { sourceNodeID: 'loop_0_start', targetNodeID: code.id },
    { sourceNodeID: code.id, targetNodeID: 'loop_0_end' },
  ]
  const saved = assemble({ ...template, document: { nodes: loop.blocks!, edges: loop.edges } }, [
    { graph, id: loop.id, scope },
  ])
  checkParameters(saved.document)
  assert.deepEqual(saved, graph)
})
