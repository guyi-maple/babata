import { createServer } from 'node:http'
createServer(async (req, res) => {
  if (req.url != '/v1/chat/completions' || req.headers.authorization !== 'Bearer test-only')
    return res.writeHead(403).end()
  let raw = ''
  for await (const chunk of req) raw += chunk
  const body = JSON.parse(raw)
  const base = { id: 'test', created: 123, model: body.model }
  const usage = { prompt_tokens: 7, completion_tokens: 2, total_tokens: 9 }
  const message = { role: 'assistant', content: '测试回复' }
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
  send([{ index: 0, delta: message, finish_reason: null }])
  setTimeout(
    () => {
      send([{ index: 0, delta: {}, finish_reason: 'stop' }])
      send([], { usage })
      res.end('data: [DONE]\n\n')
    },
    raw.includes('等待停止') ? 6000 : 200,
  )
}).listen(18999, '127.0.0.1')
