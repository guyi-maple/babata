import { useRef, useState, type ReactNode } from 'react'
import { App, Button } from 'antd'
import { Copy, RefreshCw } from 'lucide-react'
import type { UseQueryResult } from '@tanstack/react-query'
export function useAction() {
  const { message } = App.useApp()
  const [busy, set] = useState('')
  const guard = useRef(false)
  async function run(name: string, fn: () => Promise<void>, success?: string) {
    if (guard.current) return
    guard.current = true
    set(name)
    try {
      await fn()
      if (success) message.success(success)
    } catch (e) {
      message.error(e instanceof Error ? e.message : '操作失败', 6)
    } finally {
      guard.current = false
      set('')
    }
  }
  return { busy, run }
}
export function Fail({ query }: { query: UseQueryResult<unknown> }) {
  return (
    <div className="empty">
      <p role="alert">{query.error?.message}</p>
      <Button icon={<RefreshCw size={15} />} onClick={() => query.refetch()}>
        重新加载
      </Button>
    </div>
  )
}
export function Header({ title, sub, children }: { title: string; sub: string; children?: ReactNode }) {
  return (
    <header className="pageHead">
      <div>
        <h1>{title}</h1>
        <p>{sub}</p>
      </div>
      {children}
    </header>
  )
}
export function CopyText({ text }: { text: string }) {
  const { message } = App.useApp()
  return (
    <Button
      type="text"
      aria-label="复制"
      size="small"
      icon={<Copy size={14} />}
      onClick={() =>
        navigator.clipboard.writeText(text).then(
          () => message.success('已复制'),
          () => message.error('请手动复制'),
        )
      }
    />
  )
}
export const time = (s: string) =>
  new Date(s).toLocaleString('zh-CN', {
    month: 'numeric',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  })
