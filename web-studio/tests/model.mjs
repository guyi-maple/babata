import { createServer } from 'node:http'
createServer(async (req, res) => {
  if (req.url != '/v1/chat/completions' || !['Bearer test-only', 'Bearer test-only-secret'].includes(req.headers.authorization))
    return res.writeHead(403).end()
  let raw = ''
  for await (const chunk of req) raw += chunk
  const body = JSON.parse(raw)
  const base = { id: 'test', created: 123, model: body.model }
  const usage = { prompt_tokens: 7, completion_tokens: 2, total_tokens: 9 }
  const tool = raw.includes('演示时间工具')
  const called = body.messages?.some(m => m.role === 'tool' && String(m.content).includes('epochMillis'))
  const plan = body.messages?.[0]?.content?.split('BABATA_CHOICES=')[1]
  const input = body.messages.at(-1).content
  const content = plan ? JSON.stringify(input === '帮我整理摘要'
    ? { action: 'clarify', text: '请提供需要整理的材料。' }
    : { action: 'delegate', ref: JSON.parse(plan)[0].ref, objective: '整理会议要点', input }) : raw.includes('渲染示例')
    ? '行内 $x^2$\n\n~~~ts\nconst value = 42\n~~~\n\n~~~mermaid\nflowchart LR\nA[开始] --> B[完成]\n~~~'
    : tool && called ? '时间查询成功' : raw.includes('新版指令') ? '新版摘要' : '测试回复'
  const message = { role: 'assistant', content }
  if (raw.includes('模拟模型拒绝')) return res.writeHead(400).end()
  if (!body.stream)
    return res
      .writeHead(200, { 'Content-Type': 'application/json' })
      .end(
        JSON.stringify({
          ...base,
          object: 'chat.completion',
          choices: [{ index: 0, message, finish_reason: 'stop' }],
          usage,
        }),
      )
  res.writeHead(200, { 'Content-Type': 'text/event-stream' })
  const send = (choices, extra = {}) =>
    res.write(
      'data: ' + JSON.stringify({ ...base, object: 'chat.completion.chunk', choices, ...extra }) + '\n\n',
    )
  if (plan && input !== '帮我整理摘要') {
    send([{ index: 0, delta: {role:'assistant', tool_calls:[{index:0,id:'task',type:'function',
      function:{name:'task_request',arguments:content}}]}, finish_reason:'tool_calls' }])
    return res.end('data: [DONE]\n\n')
  }
  if (plan) message.content = '请提供需要整理的材料。'
  if (tool && !called) {
    send([{ index: 0, delta: { role:'assistant', tool_calls:[{index:0, id:'time', type:'function',
      function:{ name:'current_time', arguments:'{}' }}] }, finish_reason:null }])
    send([{ index:0, delta:{}, finish_reason:'tool_calls' }])
    return res.end('data: [DONE]\n\n')
  }
  send([{ index: 0, delta: message, finish_reason: null }])
  setTimeout(
    () => {
      send([{ index: 0, delta: {}, finish_reason: 'stop' }])
      send([], { usage })
      res.end('data: [DONE]\n\n')
    },
    raw.includes('等待停止') ? 6000 : input === '会议决定星期三完成联调' ? 1800 : 200,
  )
}).listen(18999, '127.0.0.1')
