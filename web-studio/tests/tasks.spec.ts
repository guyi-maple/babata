import { expect, test, type Page } from '@playwright/test'
import { existsSync, renameSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

const control = process.env.STUDIO_CONTROL
test.skip(!control, '由 StudioE2eIT 提供隔离环境及故障注入')
test.setTimeout(170000)

async function fault(command: 'restart' | 'expire', value = '') {
  const file = join(control!, command)
  writeFileSync(file + '.tmp', value)
  renameSync(file + '.tmp', file)
  await expect.poll(() => existsSync(file), {timeout:45000}).toBe(false)
}

const button = (page:Page, name:string) => page.getByRole('button', { name, exact:true })
async function login(page: Page, name = 'studio') {
  const request = page.waitForRequest(r => r.url().endsWith('/api/v1/me'), {timeout:60000})
  await page.goto('/')
  await button(page,'登录工作台').click()
  await page.locator('#username').fill(name)
  await page.locator('#password').fill(process.env.STUDIO_TEST_PASSWORD!)
  await page.locator('#kc-login').click()
  const token = await (await request).headerValue('authorization')
  if (!token) throw Error('登录失败')
  return async (path:string, data?:unknown, opts:{key?:string; version?:number; code?:number} = {}) => {
    const headers: Record<string,string> = { authorization:token }
    if (opts.key) headers['Idempotency-Key'] = encodeURIComponent(opts.key)
    if (opts.version !== undefined) headers['If-Match'] = String(opts.version)
    const response = await page.request.fetch('/api/v1/' + path, {
      method: data === undefined ? 'GET' : path.endsWith('/draft') ? 'PUT' : 'POST', headers, data,
    })
    expect(opts.code ? response.status() === opts.code : response.ok(), path + ' ' + response.status()).toBeTruthy()
    return (await response.text()) ? response.json() : null
  }
}

async function seed(page: Page) {
  const api = await login(page)
  const name = '验收' + Date.now()
  const connector = await api('connectors/models',{ name, baseUrl:'http://127.0.0.1:18999/v1', apiKey:'test-only-secret', modelKey:'demo', maxTokens:512 })
  await api('conversations/model/' + connector.id, {})
  const agent = await api('agents', { name })
  const publish = async (instructions:string, version:number) => {
    await api('agents/' + agent.id + '/draft', {instructions,
      capabilityRefs:[]}, {version})
    return api('agents/' + agent.id + '/publish', {}, {version:version+1})
  }
  const first = await publish('原始指令',0)
  const instance = await api('connectors/agents', {name: '固定-' + name, implementation: 'builtin', agentVersionId: first.id})
  const ref = 'agent-connector:' + instance.id + '@1'
  return {api, name, agent, ref, publish, agentConnectorId: instance.id}
}

test('任务中心 · 手动、定时、刷新恢复、工具调用和越权拒绝', async ({page,browser}, info) => {
  const {api,name,agent,agentConnectorId} = await seed(page)
  await page.reload()
  const click = (label:string) => button(page,label).click()
  await click('Agent 连接器')
  await click('添加 Agent 连接器')
  const modal = page.getByRole('dialog')
  const pinned = '指定版本-' + agent.id
  await modal.getByLabel('连接器名称').fill(pinned)
  await modal.getByLabel('内部 Agent', {exact:true}).click()
  await page.locator('.ant-select-item-option').filter({hasText:name}).click()
  await modal.getByLabel('发布版本').click()
  await page.locator('.ant-select-item-option').filter({hasText:'V1'}).click()
  await click('创建连接器')
  const instance = page.locator('.row.item').filter({hasText:pinned})
  await instance.getByRole('button', {name:/停\s*用/}).click()
  await expect(instance.getByRole('button', {name:/对\s*话/})).toBeDisabled()
  await instance.getByRole('button', {name:/启\s*用/}).click()
  await expect(instance.getByRole('button', {name:/对\s*话/})).toBeEnabled()
  await click('任务中心')
  await click('新建任务')
  await page.getByLabel('任务目标').fill('浏览器任务'+name)
  await page.getByLabel('执行 Agent').click()
  await page.locator('.ant-select-item-option').filter({hasText:pinned}).click()
  await click('创建任务')
  await page.getByLabel('本次输入').fill('演示时间工具')
  await click('立即运行')
  await expect(page.locator('.taskStep')).toContainText('时间查询成功', {timeout:20000})
  await expect(page.locator('.taskStats')).toContainText('已用 Token')
  await expect(page.locator('.taskStats')).toContainText('不限额')
  await page.reload()
  await expect(page.getByRole('heading',{name:'运行详情'})).toBeVisible({timeout:15000})
  await page.screenshot({path:info.outputPath('run.png')})
  await click('任务详情')
  await expect(page.locator('.taskRow')).toHaveCount(1)
  await click('暂停任务')
  await click('恢复任务')
  await expect(button(page,'立即运行')).toBeVisible()
  const task = (await api('tasks')).find((t:{objective:string}) => t.objective === '浏览器任务'+name)
  const [run] = await api('tasks/' + task.id + '/runs')
  const other = await browser.newPage()
  try {
    const visitor = await login(other, 'visitor')
    await visitor('tasks/' + task.id + '/runs', undefined, {code:404})
    await visitor('runs/' + run.runId, undefined, {code:404})
  } finally { await other.close() }
  const recurring = await api('tasks', {agentConnectorId,objective:'定时验收'+name,options:{cron:'0 0 9 * * *',timezone:'Asia/Shanghai'}})
  await page.reload()
  await click('全部任务')
  await page.getByText('定时验收'+name).click()
  await expect(page.getByText(/下次触发/)).toBeVisible()
  await click('暂停任务')
  await expect(button(page,'恢复任务')).toBeVisible()
  expect((await api('tasks/' + recurring.id)).state).toBe('PAUSED')
})

test('模拟会议 · 等待重启、版本固定、断线续传、移动端审批及取消', async ({page}, info) => {
  const {api,name,ref,publish} = await seed(page)
  const click = (label:string) => button(page,label).click()
  const workflow = await api('workflows', {
    name:'会议' + name, schemaVersion:1, entry:'asr', nodes:[
      {id:'asr',type:'TOOL',ref:'asr.transcribe@1',input:{audioId:'${input.audio}'}},
      {id:'wait',type:'WAIT_EVENT',ref:'USER_INPUT',input:{correlation:'${input.key}'}},
      {id:'summary',type:'AGENT',ref,input:{text:'${steps.asr.output}'}},
      {id:'review',type:'APPROVAL',input:{draft:'${steps.summary.output}'}},
      {id:'publish',type:'TOOL',ref:'mock.write@1',input:{draft:'${steps.summary.output}'}},
    ],edges:[{from:'asr',to:'wait'},{from:'wait',to:'summary'},{from:'summary',to:'review'},
      {from:'review',to:'publish',when:'approved'}],
    policy:{allow:['mock.write@1'],target:'会议室 A'},
  })
  const path = 'workflows/' + workflow.id
  await api(path + '/publish', {}, {version:workflow.version})
  for (const mode of ['approve','reject','expire','tamper','cancel']) {
    const key = name + mode
    const input = {audio:'会议录音',key}
    const [a,b] = await Promise.all([api(path+'/runs',input,{key}),api(path+'/runs',input,{key})])
    expect(a.runId).toBe(b.runId)
    const run = 'runs/' + a.runId
    const state = async () => (await api(run)).state
    const audit = () => api(run + '/audit')
    const signal = () => api('signals',{correlation:key})
    await expect.poll(state).toBe('WAITING_EVENT')
    if (mode === 'approve' || mode === 'cancel') {
      await page.setViewportSize({width:1280,height:860})
      await click('任务中心')
      await page.getByText('会议' + name,{exact:true}).click()
      await page.locator('.taskRow').filter({hasText:a.runId}).click()
      await expect(page.locator('.taskStep').filter({hasText:'wait ·'})).toContainText('已订阅事件')
      await expect(page.locator('.taskStats')).not.toContainText('%')
      if (mode === 'cancel') {
        await click('取消运行')
        await click('确认取消')
        await expect.poll(state).toBe('CANCELLED')
        await signal()
        await signal()
        await page.reload()
        await expect(page.locator('.pageHead')).toContainText('已取消')
        expect(await state()).toBe('CANCELLED')
        expect(await api(run + '/steps')).toHaveLength(2)
        continue
      }
      await publish('新版指令',2)
      await expect.poll(() => page.evaluate(id => Object.keys(sessionStorage).some(
        key => key.startsWith('studio-event:') && key.endsWith(':' + id) && Number(sessionStorage.getItem(key)) > 0,
      ), a.runId)).toBe(true)
      await page.context().setOffline(true)
      await fault('restart')
      await page.context().setOffline(false)
      const resumed = page.waitForRequest(req => req.url().endsWith('/' + run + '/events')
        && Number(req.headers()['last-event-id']) > 0)
      await page.reload()
      await resumed
      await expect(page.locator('.pageHead')).toContainText('等待事件')
      expect((await api(path+'/runs', input, {key})).runId).toBe(a.runId)
    }
    await signal()
    await signal()
    await expect.poll(state,{timeout:25000}).toBe('WAITING_USER')
    const approval = await audit()
    expect(approval.calls).toBe(0)
    expect(approval.text).toBe('测试回复')
    const decision = 'approvals/' + approval.id + '/decision'
    if (mode === 'expire') {
      await fault('expire',approval.id)
      await expect.poll(state).toBe('FAILED')
      await api(decision,{approved:true,payloadHash:approval.payloadHash},{version:approval.version,code:409})
    } else if (mode === 'tamper') {
      await api(decision,{approved:true,payloadHash:'changed'},{version:approval.version,code:409})
      await api(decision,{approved:true,payloadHash:approval.payloadHash,text:'改参'},{version:approval.version,code:400})
      await api(run+'/cancel',{})
    } else {
      await page.setViewportSize({width:390,height:844})
      await click('打开导航')
      await page.locator('.ant-drawer nav').getByText('审批中心').click()
      await expect(page.locator('.review pre')).toHaveText('测试回复')
      await expect(page.locator('.review')).toContainText('会议室 A')
      expect(await page.locator('.review').evaluate(el => el.scrollWidth <= el.clientWidth)).toBeTruthy()
      await page.screenshot({path:info.outputPath(mode+'-mobile.png')})
      const action = mode === 'approve' ? '批准' : '拒绝'
      await click(action + '发布')
      await click('确认' + action)
      await expect.poll(state).toBe(mode === 'approve' ? 'SUCCEEDED' : 'FAILED')
      await expect(page.locator('.pageHead')).toContainText(mode === 'approve' ? '已完成' : '失败')
      await api(decision,{approved:true,payloadHash:approval.payloadHash},{version:approval.version,code:409})
    }
    expect((await audit()).calls).toBe(mode === 'approve' ? 1 : 0)
    const steps = await api(run + '/steps')
    expect(steps).toHaveLength(5)
    expect(steps.find((s:{logicalStepId:string})=>s.logicalStepId==='summary').attemptNo).toBe(1)
  }
})

test('并行分支共享预算，超额停止并保留前一分支结果', async ({page}) => {
  const {api,name,ref} = await seed(page)
  const def = await api('workflows',{
    name:'并行'+name, schemaVersion:1,entry:'fork',nodes:[
      {id:'fork',type:'PARALLEL'},
      {id:'small',type:'AGENT',ref,input:{text:'${input.small}'}},
      {id:'large',type:'AGENT',ref,input:{text:'${input.large}'}},
      {id:'join',type:'JOIN'},
    ],edges:[{from:'fork',to:'small'},{from:'fork',to:'large'},{from:'small',to:'join'},{from:'large',to:'join'}],
    policy:{allow:['mock.write@1'],tokenBudget:4096,maxParallel:2},
  })
  const path = 'workflows/'+def.id
  await api(path+'/publish',{}, {version:def.version})
  const {runId} = await api(path+'/runs',{small:'短输入',large:'预算分支不应调用'.repeat(1000)},{key:name})
  // 图运行预算不足时等待人工处理，保留已成功的分支，禁止自动重投。
  await expect.poll(async () => (await api('runs/'+runId)).state).toBe('WAITING_EVENT')
  await button(page,'任务中心').click()
  await page.getByText('并行'+name,{exact:true}).click()
  await page.locator('.taskRow').filter({hasText:runId}).click()
  await expect(page.locator('.taskStats')).toContainText((4096).toLocaleString())
  await expect(page.locator('.taskStep').filter({hasText:'small ·'})).toContainText('测试回复')
  await expect(page.locator('.taskStep').filter({hasText:'large ·'})).toContainText('Token 预算不足')
  await expect(page.locator('.taskStep').filter({hasText:'join ·'})).toContainText('等待前序步骤')
  expect((await api('runs/'+runId)).usedTokens).toBe(9)
  await button(page,'取消运行').click()
  await button(page,'确认取消').click()
  await expect.poll(async () => (await api('runs/'+runId)).state).toBe('CANCELLED')
})

test('受控重试保留历史，超时发布对账后只调用一次', async ({page}) => {
  const {api,name,agentConnectorId} = await seed(page)
  await page.reload()
  const click = (label:string) => button(page,label).click()
  const create = async (label:string, config:object) => {
    const task = await api('tasks',{agentConnectorId,objective:label+name,...config})
    const path = 'tasks/'+task.id+'/runs'
    const {runId} = await api(path,{text:'模拟正文'},{key:label})
    return {runId,path}
  }
  await click('任务中心')
  await click('新建任务')
  await page.getByLabel('任务目标').fill('失败'+name)
  await page.getByLabel('执行 Agent').click()
  await page.locator('.ant-select-item-option').filter({hasText:name}).filter({hasNotText:'固定-'}).click()
  await page.getByLabel('每次运行 Token 上限').fill('1')
  await click('创建任务')
  await page.getByLabel('本次输入').fill('模拟正文')
  await click('立即运行')
  await expect(page.locator('.taskStep')).toContainText('Token 预算不足')
  const task = (await api('tasks')).find((t:{objective:string}) => t.objective === '失败'+name)
  const failedPath = 'tasks/'+task.id+'/runs'
  const [failed] = await api(failedPath)
  expect((await api('runs/'+failed.runId)).tokenBudget).toBe(1)
  await click('重试运行')
  await expect.poll(async () => (await api(failedPath)).length).toBe(2)
  await expect(page.locator('.pageHead')).toContainText('失败')
  await click('任务详情')
  await expect(page.locator('.taskRow')).toHaveCount(2)
  const write = await create('对账',{options:{target:'模拟信箱',mode:'TIMEOUT'}})
  await click('审批中心')
  await expect(page.locator('.review pre')).toHaveText('模拟正文')
  await click('批准发布')
  await click('确认批准')
  await expect(page.getByText('超时对账 · 回执已确认')).toBeVisible()
  await expect(page.locator('.pageHead')).toContainText('已完成')
  expect((await api('runs/'+write.runId+'/audit')).calls).toBe(1)
})

test('Babata · 澄清、确认、刷新恢复和账户隔离', async ({ page, browser }) => {
  await seed(page)
  await page.reload()
  await button(page, '任务中心').click()
  await button(page, '对话创建任务').click()
  await expect(page.getByText('告诉我你想完成什么，我会生成任务提案，等你确认后执行。也可以按编号查询已有任务。')).toBeVisible()
  const send = async (text: string) => {
    await page.getByLabel('消息', { exact: true }).fill(text)
    await button(page, '发送消息').click()
  }
  await send('帮我整理摘要')
  await expect(page.getByText('请提供需要整理的材料。')).toBeVisible()
  await send('会议决定星期三完成联调')
  const card = page.getByRole('article', { name: '任务提案' })
  await expect(card).toContainText('会议决定星期三完成联调')
  // 断开事件流，验证按任务历史补查后仍能获取最终成果。
  await page.route('**/api/v1/runs/*/events', route => route.abort())
  const recovery = page.waitForRequest(req => /api\/v1\/tasks\/\d+\/runs$/.test(req.url()))
  await button(page, '确认执行').click()
  await recovery
  await page.unroute('**/api/v1/runs/*/events')
  await expect(card).toContainText('已完成', { timeout: 25000 })
  const task = await card.getByRole('button', { name: /^任务 / }).innerText()
  await page.reload()
  await expect(card).toContainText(task)
  await expect(card.locator('.markdown')).toHaveCount(1)
  await button(page, '查看运行与成果').click()
  await expect(page.getByText('已完成').first()).toBeVisible()
  await button(page, '任务详情').click()
  await button(page, '在新对话中管理').click()
  await expect(page.getByLabel('消息', {exact:true})).toHaveValue(new RegExp('#' + task.split(' ').at(-1)))
  const other = await browser.newPage()
  try {
    const visitor = await login(other, 'visitor')
    expect(await visitor('conversations/babata')).toEqual({name:'Babata'})
    await expect(other.getByRole('article', { name: '任务提案' })).toHaveCount(0)
  } finally {
    await other.close()
  }
})
