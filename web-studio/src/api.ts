import Keycloak from 'keycloak-js'
import { QueryClient, useQuery } from '@tanstack/react-query'
import { readRun, type Run } from './stream.ts'

const issuer = new URL(import.meta.env.VITE_OIDC_ISSUER || 'http://127.0.0.1:18080/realms/babata')
export const auth = new Keycloak({
  url: issuer.origin + issuer.pathname.split('/realms/')[0],
  realm: issuer.pathname.split('/realms/')[1].replace(/\/$/, ''),
  clientId: 'babata-web',
})
export const cache = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: 15000 } } })
export type Agent = {
  id: string
  name: string
  description: string
  version: number
  currentVersionId?: string
  hasDraft: boolean
}
export type Config = { instructions: string; modelProfileId: string; capabilityRefs: string[] }
export type Version = { id: string; versionNo: number; configuration: Config; publishedAt: string }
export type Provider = { id: string; name: string; baseUrl: string; apiKeyConfigured: boolean; enabled: boolean }
export type Model = {
  id: string
  name: string
  modelName: string
  temperature: number | null
  maxTokens: number | null
  providerId: string
  enabled: boolean
  timeoutSeconds: number
}
export type Tool = {
  id: string
  grantId: string | null
  descriptor: {
    code: string
    description: string
    version: number
    inputSchema: unknown
    outputSchema: unknown
  }
}
export type Chat = { id: string; title: string; agentId: string; agentVersionId: string; updatedAt: string }
export type Msg = { id: string; role: 'USER' | 'ASSISTANT'; body: string; status: string; runId: string }
export type Totals = {
  completedTurns: number
  promptTokens: number
  completionTokens: number
  totalTokens: number
}

export class ApiError extends Error {
  status: number
  constructor(status: number, id?: string) {
    const hint: Record<number, string> = {
      400: '参数无效，请检查输入与模型地址白名单',
      401: '登录已失效，请重新登录',
      403: '授权已失效或调用额度不足',
      404: '资源不存在或授权已失效',
      409: '记录冲突或请求正在执行，请刷新后再试',
      502: '上游服务不可用，请检查网络或服务配置后重试',
    }
    super((hint[status] || '无法连接服务，请确认后端已启动') + (id ? ' · 请求 ' + id : ''))
    this.status = status
  }
}
type Options = { binary?: boolean; method?: 'PUT' | 'POST'; body?: unknown; key?: string; revision?: number; signal?: AbortSignal; stream?: boolean; after?: string }
export async function request(path: string, opts: Options = {}) {
  try {
    await auth.updateToken(35)
  } catch {
    auth.clearToken()
    throw new ApiError(401)
  }
  const headers = new Headers({
    Authorization: 'Bearer ' + auth.token,
    Accept: opts.binary ? "*/*" : opts.stream ? 'text/event-stream' : 'application/json',
  })
  if (opts.body !== undefined) headers.set('Content-Type', 'application/json')
  if (opts.after) headers.set('Last-Event-ID', opts.after)
  if (opts.key) headers.set('Idempotency-Key', opts.key)
  if (opts.revision !== undefined) headers.set('If-Match', '"' + opts.revision + '"')
  const res = await fetch('/api/v1/' + path, {
    headers,
    signal: opts.signal,
    method: opts.method ?? (opts.body === undefined ? 'GET' : path.endsWith('/draft') ? 'PUT' : 'POST'),
    body: JSON.stringify(opts.body),
  })
  if (res.status === 401) auth.clearToken()
  if (!res.ok) throw new ApiError(res.status, res.headers.get('X-Request-Id') || undefined)
  return res
}
export async function api<T = unknown>(path: string, opts?: Options): Promise<T> {
  const res = await request(path, opts)
  return res.status === 204 || (res.status === 202 && !res.headers.get('content-type')) ? (undefined as T) : res.json()
}
export function useList<T>(path: string, poll?: number) {
  return useQuery({
    queryKey: [path],
    enabled: !!path,
    refetchInterval: poll,
    staleTime: poll ? 0 : 15000,
    queryFn: async ({ signal }) => {
      const data: T[] = []
      let cursor: string | null = null
      do {
        const res = await request(
          path + (path.includes('?') ? '&' : '?') + 'limit=100' + (cursor ? '&cursor=' + encodeURIComponent(cursor) : ''),
          { signal },
        )
        data.push(...(await res.json()))
        cursor = res.headers.get('X-Next-Cursor')
      } while (cursor)
      return data
    },
  })
}
export async function stream(
  path: string,
  body: unknown,
  key: string,
  signal: AbortSignal,
  onEvent: (e: Run) => void,
) {
  const res = await request(path + '/stream', { body, key, signal, stream: true })
  if (!res.body || !res.headers.get('Content-Type')?.startsWith('text/event-stream'))
    throw new Error('未收到事件流')
  return readRun(res.body, onEvent)
}
export const refresh = (...paths: string[]) =>
  Promise.all(paths.map((path) => cache.invalidateQueries({ queryKey: [path] })))
export const ref = (tool: Tool) => tool.descriptor.code + '@' + tool.descriptor.version
