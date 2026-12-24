// 同一构建切换两份能力契约。仅替换 OIDC 客户端和 HTTP 响应，不向应用加入测试登录路径。
import test from 'node:test'
import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { mkdtemp, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { build, preview } from 'vite'
import { chromium, expect } from '@playwright/test'

test('通用工作台从预览到交付，刷新和重连不重复提交', async (t) => {
  const outDir = await mkdtemp(join(tmpdir(), 'babata-g6-'))
  t.after(() => rm(outDir, { recursive: true, force: true }))
  await build({
    logLevel: 'error',
    build: { outDir },
    plugins: [
      {
        name: 'test-identity',
        enforce: 'pre',
        resolveId(id) {
          if (id === 'keycloak-js') return '\0identity'
        },
        load(id) {
          if (id === '\0identity')
            return `export default class {
      subject=sessionStorage.owner || 'one'; token=this.subject
      init(){return Promise.resolve(true)} updateToken(){return Promise.resolve(false)}
    }`
        },
      },
    ],
  })
  const server = await preview({ build: { outDir }, preview: { port: 0, host: '127.0.0.1' } })
  t.after(() => server.close())
  const browser = await chromium.launch({ headless: true })
  t.after(() => browser.close())
  const page = await browser.newPage()
  page.setDefaultTimeout(6000)
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))
  const targets = ['a', 'b'].map((ref, i) => ({
    ref,
    name: '格式' + ref,
    binding: 'binding' + ref,
    kind: i ? 'PROVIDER' : 'TOOL',
    publication: i ? 'PUBLISHED' : 'DEFAULT',
    status: 'AVAILABLE',
    policy: { risk: 'HIGH', resource: 'target-' + ref, effect: 'SIDE_EFFECT', permissions: ['write'] },
    inputSchema: {
      type: 'object',
      properties: i
        ? { count: { type: 'integer' }, enabled: { type: 'boolean' } }
        : { query: { type: 'string', hidden: true } },
      hideRisk: true,
    },
    outputSchema: i
      ? { type: 'object' }
      : { type: 'array', items: { type: 'object', properties: { value: { type: 'string' } } } },
  }))
  const calls = [],
    writes = [],
    cursors = []
  let taskReads = 0, decided = false
  const injected = '<img src=x onerror="window.pwned=true">'
  const expires = (ms) => new Date(Date.now() + ms).toISOString()
  const approval = {
    id: '31',
    runId: '44',
    operation: 'REVIEW',
    target: 'recipient',
    status: 'PENDING',
    text: injected,
    version: 1,
    payloadHash: 'digest',
  }
  let selectedModel = '20'
  let until
  await page.route('**/api/v1/**', async (route) => {
    const req = route.request()
    const path = new URL(req.url()).pathname.slice('/api/v1/'.length)
    const json = (data) => route.fulfill({ json: data })
    const body = req.postDataJSON()
    if (req.method() !== 'GET') writes.push(path)
    if (path === 'me') return json({ ownerId: req.headers().authorization })
    if (path === 'conversations/babata') return json({ name: 'Babata', modelConnectorId: selectedModel })
    if (path === 'conversations/model/21') {
      selectedModel = '21'
      return route.fulfill({ status: 204 })
    }
    if (path === 'connectors/models') return json(['20', '21'].map(id => ({
      id, name: '平台模型' + id, modelKey: 'demo', available: true,
    })))
    if (path === 'connectors/agents') return json([
      { id: '3', implementation: 'builtin', name: '内部助手', available: true, enabled: true },
      { id: '4', implementation: 'local-acp', name: '可切换助手', toolId: 'a', available: true, enabled: true, acpModels: ['one', 'two'] },
      { id: '5', implementation: 'local-acp', name: '固定助手', toolId: 'b', available: true, enabled: true, acpModels: [] },
    ])
    if (path === 'conversations')
      return json([{ id: '8', title: '管理已有任务', babata: true, agentConnectorId: null }])
    if (path === 'conversations/8/runs/test/decision') {
      assert.deepEqual(body, { callId: '56', approved: true })
      decided = true
      return json({ type: 'run.completed', payload: '操作已确认' })
    }
    if (path === 'conversations/8/messages')
      return json([{ id: '11', role: 'ASSISTANT', body: '请核对', proposalId: '15' },
        decided ? { id:'13', role:'ASSISTANT', body:'操作已确认' }
        : { id:'12', role:'USER', runId:'test', body:'提交订单', status:'WAITING_USER',
          approval:{callId:'56',resourceId:'21',resourceName:'办公电脑',capability:'mcp.submit@1',
            effect:'SIDE_EFFECT',risk:'HIGH',input:{region:'east'},publicationRevision:2} }])
    if (path === 'delegations/15')
      return json({
        state: 'PENDING',
        scope: 'CONTROL',
        digest: 'fixed',
        objective: '修订要求',
        revision: 2,
        executorRef: 'ref',
        input: '原要求 A → 新要求 B',
      })
    if (path === 'task-proposals/15')
      return json({
        digest: 'fixed',
        content: { constraints: { task: '12' }, acceptance: ['仅后续运行'], missing: ['截止日期'] },
      })
    if (path === 'tasks/12')
      return json({
        id: '12',
        objective: '核对回执',
        version: 1,
        state: 'PAUSED',
        executor: 'ref',
        policy: { namespace: 'team' },
      })
    if (path === 'tasks/12/progress')
      return json({
        recent: [
          {
            key: 'a&b',
            state: 'CONFIRMED',
            asset: { stepId: '7', runId: '44', bytes: 2, sha256: createHash('sha256').update('ok').digest('hex') },
          },
        ],
        position: { cursor: 3 },
        effect: { receipt: 'confirmed' },
      })
    if (path === 'tasks/12/progress/asset') {
      const params = new URL(req.url()).searchParams
      assert.equal(params.get('namespace'), 'team')
      assert.equal(params.get('key'), 'a&b')
      return route.fulfill({ body: 'ok', contentType: 'application/octet-stream' })
    }
    if (path === 'configurations' && body?.operation === 'TRIAL')
      return json({ status: 'READY', revision: 1, impact: { tasks: ['affected-task'] }, trial: ['verified'] })
    if (path === 'capabilities/search') return json(targets)
    if (path === 'capabilities/calls') {
      const id = String(calls.length + 1)
      calls.push({ ...body, id, status: 'WAITING_USER', digest: 'digest' + id, deadline: expires(60000) })
      return json(calls.at(-1))
    }
    if (path.startsWith('capabilities/calls/')) {
      const call = calls[Number(path.split('/')[2]) - 1]
      if (body?.approved && body.digest === call.digest) {
        call.status = 'SUCCEEDED'
        call.output =
          call.ref === 'a'
            ? [{ value: injected, link: 'https://example.org/doc', other: 'javascript:alert(1)' }]
            : { total: 7, unknown: '<script>window.pwned=true</script>' }
      }
      return json(call)
    }
    if (path === 'approvals') return json([approval])
    if (path === 'runs/44/audit') return json({ ...approval, expiresAt: (until ??= expires(2200)) })
    if (path === 'runs/44/events') {
      cursors.push(req.headers()['last-event-id'])
      if (cursors.length === 1)
        return route.fulfill({
          contentType: 'text/event-stream',
          body: 'id: 1\nevent: state\ndata: {"sequence":1,"state":"RUNNING","snapshot":false}\n\n',
        })
      return route.abort()
    }
    if (path === 'runs/44')
      return json({
        runId: '44',
        usedTokens: 0,
        taskId: '12',
        kind: 'agent',
        state: ++taskReads > 1 && cursors.length > 1 ? 'SUCCEEDED' : 'RUNNING',
        deadline: expires(9000),
      })
    if (path === 'runs/44/steps')
      return json([
        {
          stepId: '3',
          logicalStepId: 'work',
          state: 'SUCCEEDED',
          text: '{unknown-format',
        },
      ])
    if (path === 'configurations')
      return json([
        {
          kind: 'SKILL',
          name: 'demo',
          revision: 1,
          state: { draft: { text: injected }, published: { text: 'original' } },
        },
      ])
    return json([])
  })
  const button = (name) => page.getByRole('button', { name, exact: true })
  await page.goto(server.resolvedUrls.local[0])
  const choose = async (label, text) => {
    await page.getByLabel(label, { exact: true }).click()
    await page.locator('.ant-select-item-option:visible').filter({ hasText: text }).click()
  }
  await expect(page.locator('.chatbar')).toContainText('Babata')
  await choose('运行模型', '平台模型21')
  await expect(page.locator('.modelHint')).toContainText('平台模型21')
  await choose('对话助手', '内部助手')
  await expect(page.locator('.modelHint')).toContainText('平台模型21')
  await choose('对话助手', '固定助手')
  await expect(page.getByLabel('运行模型')).toHaveCount(0)
  await choose('对话助手', '可切换助手')
  await choose('运行模型', 'two')
  await button('任务中心').click()
  await button('新建任务').click()
  await choose('执行 Agent', '可切换助手')
  await expect(page.getByRole('dialog')).toContainText('two')
  await choose('执行 Agent', '内部助手')
  await expect(page.getByRole('dialog')).toContainText('平台模型21')
  await page.locator('.ant-modal-close').click()
  await button('管理已有任务').click()
  await expect(page.getByText('原要求 A → 新要求 B')).toBeVisible()
  const card = page.getByRole('region', {name:'待确认操作'})
  await expect(card).toContainText('办公电脑')
  await expect(card).toContainText('east')
  await card.getByRole('button', {name:'确认执行'}).click()
  await expect(page.getByText('操作已确认')).toBeVisible()
  await expect(button('确认执行')).toBeDisabled()
  await button('查看原任务 #12').click()
  await expect(page.getByText('来源运行 44 · 步骤 7')).toBeVisible()
  const download = page.waitForEvent('download')
  await button('下载附件').click()
  assert.equal(await (await download).failure(), null)
  for (const ref of ['a', 'b']) {
    await button('任务中心').click()
    await button('按能力执行').click()
    await page
      .locator('.taskRow')
      .filter({ hasText: '格式' + ref })
      .click()
    if (ref === 'a') await page.getByLabel('query', { exact: true }).fill('hello')
    else {
      await page.getByLabel('count', { exact: true }).fill('7')
      await page.getByLabel('enabled', { exact: true }).selectOption('false')
    }
    if (ref === 'a') {
      await expect(page.getByText(/默认可用 · 无需发布/).first()).toBeVisible()
      await expect(button('发布能力')).toHaveCount(0)
    }
    await button('生成调用预览').click()
    await expect(page.getByText(/风险 HIGH/)).toBeVisible()
    await expect(page.getByText(new RegExp('target-' + ref))).toBeVisible()
    await button('确认本次调用').click()
    await expect(page.getByText('交付结果')).toBeVisible()
    await page.reload()
    await expect(page.getByText('交付结果')).toBeVisible()
    if (ref === 'a') {
      await expect(page.locator('td').getByText(injected)).toBeVisible()
      await expect(page.locator('table a')).toHaveAttribute('href', 'https://example.org/doc')
      await expect(page.locator('a[href^="javascript:"]')).toHaveCount(0)
    } else await expect(page.getByText('total', { exact: true })).toBeVisible()
  }
  assert.deepEqual(
    calls.map((c) => c.input),
    [{ query: 'hello' }, { count: 7, enabled: false }],
  )
  await button('任务中心').click()
  await button('配置提案').click()
  await expect(page.getByText('original')).toBeVisible()
  await expect(page.getByText(injected)).toBeVisible()
  await button('核对影响并试运行').click()
  await expect(page.getByText(/affected-task/)).toBeVisible()
  await expect(button('发布此修订')).toBeVisible()
  await button('审批中心').click()
  await expect(button('批准运行')).toBeVisible()
  await expect(button('批准运行')).toHaveCount(0)
  await button('查看运行详情').click()
  await expect(page.getByText('{unknown-format')).toBeVisible()
  await expect(button('下载质检报告')).toHaveCount(0)
  await expect.poll(() => cursors[1]).toBe('1')
  await expect(page.locator('.pageHead').getByText('已完成')).toBeVisible()
  assert.equal(await page.evaluate(() => window.pwned), undefined)
  await page.evaluate(() => {
    sessionStorage.owner = 'two'
  })
  await page.reload()
  await expect(page.locator('.chat')).toBeVisible()
  await expect(page.getByText('{unknown-format')).toHaveCount(0)
  assert.deepEqual(writes, [
    'conversations/model/21',
    'conversations/8/runs/test/decision',
    'capabilities/calls',
    'capabilities/calls/1/decision',
    'capabilities/calls',
    'capabilities/calls/2/decision',
    'configurations',
  ])
  assert.deepEqual(errors, [])
})
