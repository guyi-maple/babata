import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { createServer } from 'node:http'
import { fork } from 'node:child_process'
import { once } from 'node:events'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { setTimeout as delay } from 'node:timers/promises'

test('原生运行时校验、执行、报告、结果和取消', { timeout: 15000 }, async t => {
  const token = 'x'.repeat(32)
  const remote = createServer().listen(0, '127.0.0.1')
  t.after(() => { remote.closeAllConnections(); remote.close() })
  await once(remote, 'listening')
  const dir = mkdtempSync(join(tmpdir(), 'flowgram-'))
  let child, port
  async function start() {
    child = fork(new URL('./server.mjs', import.meta.url), [], {
      env: { PORT: '0', BABATA_FLOWGRAM_OWNER: '1', BABATA_FLOWGRAM_TOKEN: token,
        BABATA_FLOWGRAM_DIRECTORY: dir, BABATA_FLOWGRAM_ORIGINS: 'http://127.0.0.1:' + remote.address().port }
    })
    port = (await once(child, 'message'))[0]
  }
  t.after(() => { child.kill(); rmSync(dir, { recursive: true, force: true }) })
  await start()
  async function api(path, body, status = 200, owner = '1') {
    const response = await fetch('http://127.0.0.1:' + port + path, {
      method: body ? 'POST' : 'GET',
      headers: { authorization: 'Bearer ' + token, 'x-babata-owner': owner, 'content-type': 'application/json' },
      body: JSON.stringify(body)
    })
    assert.equal(response.status, status, path)
    if (status === 200) return response.json()
  }
  await api('/info', undefined, 403, '2')
  assert.equal((await api('/info')).enabled, true)
  const fields = { type: 'object', properties: { n: { type: 'number' } }, required: ['n'] }
  const schema = JSON.stringify({
    nodes: [
      { id: 'start_0', type: 'start', meta: { position: { x: 0, y: 0 } }, data: { outputs: fields } },
      { id: 'end_0', type: 'end', meta: { position: { x: 0, y: 0 } }, data: { inputs: fields, inputsValues: { n: { type: 'ref', content: ['start_0', 'n'] } } } }
    ],
    edges: [{ sourceNodeID: 'start_0', targetNodeID: 'end_0' }]
  })
  const body = { schema, inputs: { n: 42 } }
  assert.deepEqual(await api('/task/validate', body), { valid: true })
  await api('/task/sync', { schema, inputs: {} }, 400)
  const deadline = Date.now() + 30000
  const job = { ...body, runId: '1', deadline }
  const sync = payload => api('/task/sync', payload)
  let result = await sync(job)
  while (result.status === 'processing') {
    await delay(50)
    result = await sync({ runId: job.runId, deadline, query: true })
  }
  assert.equal(result.status, 'succeeded')
  assert.deepEqual(result.report.outputs, body.inputs)
  child.kill()
  await once(child, 'exit')
  await start()
  assert.deepEqual(await sync(job), result)
  await api('/task/run', body, 404)

  // 等到 HTTP 节点实际发出请求，再取消仍在等待响应的运行。
  const graph = JSON.parse(schema)
  graph.nodes.push({ id: 'fetch', type: 'http', meta: { position: { x: 1, y: 0 } }, data: {
    api: { method: 'GET', url: { type: 'template', content: 'http://127.0.0.1:' + remote.address().port } },
    headers: {}, params: {}, body: { bodyType: 'JSON', json: { type: 'template', content: '{}' } },
    timeout: { timeout: 8000, retryTimes: 0 }
  } })
  graph.edges[0].targetNodeID = 'fetch'
  graph.edges.push({ sourceNodeID: 'fetch', targetNodeID: 'end_0' })
  const pending = once(remote, 'request')
  const task = { ...job, runId: '2', schema: JSON.stringify(graph) }
  await sync(task)
  await pending
  assert.equal((await sync({ ...task, cancel: true })).status, 'cancelled')
  assert.equal((await sync(task)).status, 'cancelled')
  const lost = { ...task, runId: '3' }
  const sent = once(remote, 'request')
  await sync(lost)
  await sent
  child.kill()
  await once(child, 'exit')
  await start()
  assert.equal((await sync(lost)).status, 'unconfirmed')
  // 取消先于派发到达时，同号任务也必须保持取消。
  await sync({ runId: '4', deadline, cancel: true })
  assert.equal((await sync({ ...task, runId: '4' })).status, 'cancelled')
  assert.equal((await sync({ ...task, runId: '5', deadline: Date.now() - 1 })).status, 'expired')
  assert.equal((await sync({ runId: '6', deadline, query: true })).status, 'unconfirmed')

  // 未经允许的来源应在真正发出网络请求之前被拒绝。
  let deniedCalls = 0
  const denied = createServer((req, res) => {
    deniedCalls++
    res.end('blocked')
  }).listen(0, '127.0.0.1')
  t.after(() => denied.close())
  await once(denied, 'listening')
  graph.nodes[2].data.api.url.content = 'http://127.0.0.1:' + denied.address().port
  let blocked = await sync({ ...job, runId: '7', schema: JSON.stringify(graph) })
  while (blocked.status === 'processing') {
    await delay(50)
    blocked = await sync({ runId: '7', deadline, query: true })
  }
  assert.equal(blocked.status, 'failed')
  assert.equal(deniedCalls, 0)
  graph.nodes[2].type = 'custom'
  assert.equal((await api('/task/validate', { schema: JSON.stringify(graph), inputs: body.inputs })).valid, false)
})
