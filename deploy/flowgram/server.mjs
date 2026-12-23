import { createServer } from 'node:http'
import { sync, origins } from './journal.mjs'
import { TaskValidateAPI } from '@flowgram.ai/runtime-js'

// 每个实例专属一个受信任账户。运行时会打印输入、结果和异常，禁止写入共享日志。
const owners = (process.env.BABATA_FLOWGRAM_OWNER ?? '').split(',').map(id => id.trim())
const token = process.env.BABATA_FLOWGRAM_TOKEN
if (owners.some(id => !/^[1-9][0-9]{0,18}$/.test(id)) || !token || token.length < 32) throw Error('Configure owner and a dedicated token (at least 32 characters)')
console.log = console.error = console.warn = () => {}

// 上游结构校验不检查执行器，避免在已产生外部副作用之后才发现未知节点。
const executors = ['start', 'end', 'llm', 'condition', 'loop', 'block-start', 'block-end',
  'http', 'code', 'break', 'continue'].filter(type => origins.length || !['http', 'llm'].includes(type))
async function validate(body) {
  const result = await TaskValidateAPI(body)
  if (!result.valid) return result
  const errors = []
  function visit({ nodes, edges }) {
    const linked = new Set(edges.flatMap(edge => [edge.sourceNodeID, edge.targetNodeID]))
    for (const node of nodes) {
      const decoration = ['comment', 'group'].includes(node.type) && !linked.has(node.id)
      if (!decoration && !executors.includes(node.type)) errors.push('Unsupported node: ' + node.id)
      if (node.blocks) visit({ nodes: node.blocks, edges: node.edges ?? [] })
    }
  }
  visit(JSON.parse(body.schema))
  return errors.length ? { valid: false, errors } : result
}

const server = createServer(async (req, res) => {
  function reply(status, value) {
    res.writeHead(status, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' })
    res.end(value)
  }
  const owner = req.headers['x-babata-owner']
  if (req.headers.authorization !== 'Bearer ' + token || !owners.includes(owner))
    return reply(403)
  try {
    const url = new URL(req.url, 'http://localhost')
    const chunks = []
    let size = 0
    for await (const chunk of req) {
      size += chunk.length
      if (size > 4 * 1024 * 1024) return reply(413)
      chunks.push(chunk)
    }
    const body = size ? JSON.parse(Buffer.concat(chunks).toString()) : {}
    let value
    switch (req.method + ' ' + url.pathname) {
      case 'GET /info':
        value = { enabled: true, name: 'FlowGram', runtime: '@flowgram.ai/runtime-js',
          version: '1.0.16', executors, time: new Date().toISOString() }
        break
      case 'POST /task/validate':
        value = await validate(body)
        break
      case 'POST /task/sync':
        if (!body.cancel && !body.query && !(await validate(body)).valid) return reply(400)
        value = sync(owner, body)
        break
      default:
        return reply(404)
    }
    if (value == null) return reply(404)
    reply(200, JSON.stringify(value))
  } catch (error) {
    reply(error.message?.startsWith('Task capacity reached') ? 429 : 400)
  }
})
server.listen(Number(process.env.PORT ?? 4010), '127.0.0.1', () => process.send?.(server.address().port))
