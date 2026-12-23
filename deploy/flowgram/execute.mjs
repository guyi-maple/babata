import { parentPort, workerData } from 'node:worker_threads'

// 请求模板展开后按实际目标检查来源，禁止跟随重定向跳出允许范围。
const transport = globalThis.fetch
globalThis.fetch = (input, options) => {
  const url = new URL(input instanceof Request ? input.url : input)
  if (!workerData.origins.includes(url.origin)) throw Error('Origin denied')
  return transport(input, { ...options, redirect: 'error' })
}
console.log = console.error = console.warn = () => {}
const { TaskRunAPI, TaskReportAPI } = await import('@flowgram.ai/runtime-js')
const task = await TaskRunAPI(workerData.payload)
async function observe() {
  const report = await TaskReportAPI(task)
  const status = report.workflowStatus.terminated ? report.workflowStatus.status : 'processing'
  parentPort.postMessage({ status, report })
  if (status === 'processing') setTimeout(observe, 500)
}
await observe()
