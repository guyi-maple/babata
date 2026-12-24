import { useState, useEffect } from 'react'
import { auth, cache, request } from './api'
import { readUpdates } from './taskState'

export function useUpdates(id: string, done: boolean) {
  const [offline, setOffline] = useState(false)
  useEffect(() => {
    if (done) return
    const controller = new AbortController()
    const signal = controller.signal
    const cursor = 'studio-event:' + auth.subject + ':' + id
    let timer: number
    let reconnect = false
    async function connect() {
      try {
        const last = Number(sessionStorage.getItem(cursor) || '0')
        const res = await request('runs/' + id + '/events', { stream: true, signal, after: String(last) })
        if (!res.body) throw Error()
        // 即使重连后暂时没有新事件，也以服务端快照补查，不重发命令。
        if (reconnect) void cache.invalidateQueries({queryKey:['run',id]})
        setOffline(false)
        await readUpdates(res.body, last, e => {
          sessionStorage.setItem(cursor, String(e.sequence))
          void cache.invalidateQueries({ queryKey: ['run', id] })
        })
      } catch {
        if (!signal.aborted) setOffline(true)
      }
      reconnect = true
      if (!signal.aborted) timer = window.setTimeout(connect, 1800)
    }
    void connect()
    return () => { controller.abort(); clearTimeout(timer) }
  }, [id, done])
  return offline && !done
}
