import { closeSync, existsSync, fsyncSync, mkdirSync, openSync, readFileSync, renameSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { Worker } from 'node:worker_threads'

const active = new Map()
const directory = process.env.BABATA_FLOWGRAM_DIRECTORY
if (!directory) throw Error('Configure a persistent private BABATA_FLOWGRAM_DIRECTORY')
mkdirSync(directory, { recursive: true, mode: 0o700 })
export const origins = (process.env.BABATA_FLOWGRAM_ORIGINS ?? '').split(',').filter(Boolean)
  .map(value => new URL(value).origin)

function flushDirectory() {
  const fd = openSync(directory, 'r')
  try { fsyncSync(fd) } finally { closeSync(fd) }
}

// 单进程独占目录。先落盘占位再启动线程，崩溃后绝不自动重复外部调用。
export function sync(owner, body) {
  const { runId, deadline, cancel, schema, inputs } = body
  if (!/^[1-9][0-9]{0,18}$/.test(runId) || !Number.isSafeInteger(deadline)) throw Error('Invalid run')
  const key = owner + '-' + runId
  const file = join(directory, key + '.json')
  const current = active.get(key)
  if (current) {
    if (cancel) current.finish({ status: 'cancelled' })
    return current.value
  }
  if (existsSync(file)) return JSON.parse(readFileSync(file, 'utf8'))
  if (body.query) return { status: 'unconfirmed' }
  if (!cancel && active.size >= 5) throw Error('Task capacity reached')
  const remaining = deadline - Date.now()
  const initial = { status: cancel ? 'cancelled' : remaining <= 0 ? 'expired' : 'unconfirmed' }
  writeFileSync(file, JSON.stringify(initial), { flag: 'wx', mode: 0o600, flush: true })
  flushDirectory()
  if (cancel || remaining <= 0) return initial

  // 线程不继承服务令牌，超时或撤销时终止整个原生图及未完成的本地计算。
  const worker = new Worker(new URL('./execute.mjs', import.meta.url), {
    execArgv: [], env: {}, workerData: { payload: { schema, inputs }, origins },
    resourceLimits: { maxOldGenerationSizeMb: 256 }
  })
  const job = {
    value: { status: 'processing' },
    finish(value) {
      if (!active.delete(key)) return
      clearTimeout(timer)
      void worker.terminate()
      job.value = value
      try {
        writeFileSync(file + '.tmp', JSON.stringify(value), { mode: 0o600, flush: true })
        renameSync(file + '.tmp', file)
        flushDirectory()
      } catch {
        job.value = { status: 'unconfirmed' }
      }
    }
  }
  active.set(key, job)
  const timer = setTimeout(() => job.finish({ status: 'expired' }), Math.min(remaining, 3600000))
  worker.on('message', value => {
    if (!active.has(key)) return
    if (Buffer.byteLength(JSON.stringify(value)) > 8 * 1024 * 1024)
      job.finish({ status: 'report_too_large' })
    else if (value.status === 'processing') job.value = value
    else job.finish(value)
  })
  worker.on('error', () => job.finish({ status: 'unconfirmed' }))
  worker.on('exit', () => job.finish({ status: 'unconfirmed' }))
  return job.value
}
