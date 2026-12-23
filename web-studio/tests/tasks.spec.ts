import { spawn } from "node:child_process"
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
  const provider = await api('model-providers', { name, baseUrl:'http://127.0.0.1:18999/v1', apiKey:'test-only-secret' })
  const profile = await api('model-profiles',{ providerId:provider.id, name, modelName:'demo', maxTokens:512 })
  await api('capabilities/mock-write/enable', {})
  const agent = await api('agents', { name })
  const publish = async (instructions:string, version:number) => {
    await api('agents/' + agent.id + '/draft', {modelProfileId:profile.id, instructions,
      capabilityRefs:['mock.write@1']}, {version})
    return api('agents/' + agent.id + '/publish', {}, {version:version+1})
  }
  const first = await publish('原始指令',0)
  const ref = 'agent:' + agent.id + '@' + first.id
  return {api, name, agent, ref, publish}
}

test('任务中心 · 手动、定时、刷新恢复、工具调用和越权拒绝', async ({page,browser}, info) => {
  const {api,name,agent} = await seed(page)
  await page.reload()
  const click = (label:string) => button(page,label).click()
  await click('任务中心')
  await click('新建任务')
  await page.getByLabel('任务目标').fill('浏览器任务'+name)
  await page.getByLabel('执行 Agent').click()
  await page.locator('.ant-select-item-option').filter({hasText:name}).click()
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
  const recurring = await api('tasks', {agentId:agent.id,objective:'定时验收'+name,options:{cron:'0 0 9 * * *',timezone:'Asia/Shanghai'}})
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
  await expect.poll(async () => (await api('runs/'+runId)).state).toBe('FAILED')
  await button(page,'任务中心').click()
  await page.getByText('并行'+name,{exact:true}).click()
  await page.locator('.taskRow').filter({hasText:runId}).click()
  await expect(page.locator('.taskStats')).toContainText((4096).toLocaleString())
  await expect(page.locator('.taskStep').filter({hasText:'small ·'})).toContainText('测试回复')
  await expect(page.locator('.taskStep').filter({hasText:'large ·'})).toContainText('Token 预算不足')
  await expect(page.locator('.taskStep').filter({hasText:'join ·'})).toContainText('等待前序步骤')
  expect((await api('runs/'+runId)).usedTokens).toBe(9)
})

test('受控重试保留历史，超时发布对账后只调用一次', async ({page}) => {
  const {api,name,agent} = await seed(page)
  await page.reload()
  const click = (label:string) => button(page,label).click()
  const create = async (label:string, config:object) => {
    const task = await api('tasks',{agentId:agent.id,objective:label+name,...config})
    const path = 'tasks/'+task.id+'/runs'
    const {runId} = await api(path,{text:'模拟正文'},{key:label})
    return {runId,path}
  }
  await click('任务中心')
  await click('新建任务')
  await page.getByLabel('任务目标').fill('失败'+name)
  await page.getByLabel('执行 Agent').click()
  await page.locator('.ant-select-item-option').filter({hasText:name}).click()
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

test('电脑配对、搜索去重、审批模拟回复与撤销', async ({page}) => {
  test.skip(!process.env.P3_WORKER, '需要本地 Go 客户端')
  const api = await login(page, 'visitor')
  const click = (name:string) => button(page,name).click()
  await click('设备中心')
  await click('配对电脑')
  const ticket = await page.locator('.pairCode code').innerText()
  const worker = spawn(process.env.P3_WORKER!, ['-local-test','-server','http://127.0.0.1:18089',
    '-browser','device-browser.mjs'], { env:{...process.env,XDG_CONFIG_HOME:control} })
  try {
    worker.stdin.end('测试电脑\n' + ticket + '\nYES\n')
    await page.keyboard.press('Escape')
    await expect(page.getByText('在线',{exact:true})).toBeVisible()
    await click('授权模拟站点')
    await click('确认授权')
    await click('进入求职模拟')
    await click('新建搜索')
    await page.getByLabel('沟通策略').click()
    await page.locator('.ant-select-item-option').filter({hasText:'逐次审批模拟发送'}).click()
    await click('开始模拟搜索')
    await expect(page.locator('section .device')).toHaveCount(5)
    await page.reload()
    const msg = page.locator('article.device').filter({hasText:'请介绍开发方向'})
    await msg.getByText('编辑并送审').click()
    await click('提交审批')
    await expect(page.locator('.review pre')).toContainText('Java')
    await click('批准发布')
    await click('确认批准')
    await expect(page.locator('.pageHead')).toContainText('已完成')
    await expect(page.locator('.taskNote')).toContainText('实际调用 1 次')
    await click('设备中心')
    await click('撤销设备')
    await click('确认撤销')
    await expect(page.getByText('已撤销',{exact:true})).toBeVisible()
    expect((await api('recruitment')).commands).toHaveLength(2)
  } finally { worker.kill() }
})

test('手机会议 · 断线重启后续传、核对纪要与审批',async ({page},info)=>{
  const api=await login(page,'visitor')
  const ticket=await api('devices/pair-tickets',{})
  let cred=await api('device-link',{ticket:ticket.ticket,name:'隔离测试手机'})
  const deviceId=cred.deviceId
  const click=(label:string)=>button(page,label).click()
  const connect=async ()=>{
    const ws=new WebSocket('ws://127.0.0.1:18089/api/v1/device-ws')
    let connectionId=''
    const send=(type:string,payload:object)=>ws.send(JSON.stringify({protocolVersion:1,deviceId,
      connectionId,type,payload,msgId:crypto.randomUUID(),sentAt:new Date().toISOString()}))
    let command:any
    let ack=false
    ws.onmessage=e=>{
      const frame=JSON.parse(e.data)
      if(frame.type==='WELCOME') connectionId=frame.connectionId
      if(frame.type==='COMMAND'){
        command=frame.payload
        send('COMMAND_ACK',{commandId:command.commandId,fenceToken:command.fenceToken,recordingId:command.input.recordingId})
      }
      if(frame.type==='EVENT_ACK') ack=true
    }
    ws.onopen=()=>send('HELLO',{access:cred.access,tag:'phone',cursor:'WAL',version:'1',capabilities:['meeting.record@1']})
    await expect.poll(()=>!!connectionId).toBeTruthy()
    const upload=async (data:object)=>{
      await expect.poll(()=>ack).toBeTruthy()
      const result=await page.request.post('/api/v1/device-upload',{headers:{'X-Device-Session':connectionId},
        data:{...data,deviceId,commandId:command.commandId,fenceToken:command.fenceToken,recordingId:command.input.recordingId}})
      expect(result.status()).toBe(200)
      return result.json()
    }
    return {ws,upload}
  }
  const first=await connect()
  await api('devices/'+deviceId+'/allow-recording',{})
  await click('会议纪要')
  await click('请求录音')
  await page.getByLabel('参与者').fill('样例会议')
  await click('发送请求')
  const data=Buffer.alloc(4194404)
  const hash=Buffer.from(await crypto.subtle.digest('SHA-256',data)).toString('hex')
  const body={action:'prepare',size:data.length,sha256:hash,start:new Date().toISOString(),end:new Date().toISOString()}
  const plan=await first.upload(body)
  expect((await fetch(plan.missing['0'],{method:'PUT',body:data.subarray(0,plan.partSize)})).ok).toBeTruthy()
  first.ws.close()
  await fault('restart')
  cred=await api('device-refresh',{refresh:cred.refresh})
  const second=await connect()
  const remaining=await second.upload(body)
  expect(Object.keys(remaining.missing)).toEqual(['1'])
  expect((await fetch(remaining.missing['1'],{method:'PUT',body:data.subarray(plan.partSize)})).ok).toBeTruthy()
  await second.upload({...body,action:'complete'})
  second.ws.close()
  await page.reload()
  await expect(page.getByText('待核对',{exact:true})).toBeVisible({timeout:30000})
  await page.setViewportSize({width:390,height:844})
  await page.locator('summary').filter({hasText:'转写原文'}).click()
  await expect(page.locator("details").getByText(/#1 · 0 秒/)).toBeVisible()
  await page.screenshot({path:info.outputPath('meeting.png')})
  await click('提交审批')
  await click('批准发布')
  await click('确认批准')
  await expect(page.getByText(/模拟回执 mock/)).toBeVisible({timeout:30000})
  await api('devices/'+deviceId+'/revoke',{})
})
