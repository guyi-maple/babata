import { useEffect, useState } from 'react'
import { Button } from 'antd'
import { useQuery } from '@tanstack/react-query'
import { api, request } from './api'
import { useAction, Fail } from './ui'
import { expired, record, safeLink, structured, type Schema } from './delivery'

export function useExpired(deadline?: string) {
  const [, tick] = useState(0)
  useEffect(() => {
    if (!deadline || expired(deadline)) return
    const timer = window.setInterval(() => {
      if (expired(deadline)) {
        clearInterval(timer)
        tick((n) => n + 1)
      }
    }, 500)
    return () => clearInterval(timer)
  }, [deadline])
  return !deadline || expired(deadline)
}

function cell(value: unknown) {
  const link = typeof value === 'string' && safeLink(value)
  return link ? (
    <a href={link} target="_blank" rel="noopener noreferrer">
      {link}
    </a>
  ) : (
    <bdi>{typeof value === 'string' ? value : JSON.stringify(value, null, 2)}</bdi>
  )
}

export function Delivery({ value, schema, depth = 0 }: { value: unknown; schema?: Schema; depth?: number }) {
  if (!depth && typeof value === 'string' && !schema) value = structured(value)
  if (depth < 3 && record(value) && Object.keys(value).length <= 60) {
    const fields = Object.keys(value)
    if (fields.length)
      return (
        <dl className="delivery">
          {fields.map((k) => (
            <div key={k}>
              <dt>
                <bdi>{k}</bdi>
              </dt>
              <dd>
                <Delivery value={value[k]} schema={schema?.properties?.[k]} depth={depth + 1} />
              </dd>
            </div>
          ))}
        </dl>
      )
  }
  if (Array.isArray(value) && value.length && value.length <= 200 && value.every(record)) {
    const columns = [
      ...new Set([...Object.keys(schema?.items?.properties ?? {}), ...value.flatMap((row) => Object.keys(row))]),
    ]
    if (columns.length && columns.length <= 24)
      return (
        <div className="delivery">
          <table>
            <thead>
              <tr>
                {columns.map((k) => (
                  <th key={k}>
                    <bdi>{k}</bdi>
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {value.map((row, i) => (
                <tr key={i}>
                  {columns.map((k) => (
                    <td key={k}>{Object.hasOwn(row, k) ? cell(row[k]) : '—'}</td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )
  }
  return <div className="delivery">{cell(value)}</div>
}

export type Asset = { bytes?: number; sha256?: string; mediaType?: string; stepId?: string; runId?: string }
export function Attachment({ asset, path, label }: { asset: Asset; path: string; label: string }) {
  const { run, busy } = useAction()
  const download = () =>
    run('download', async () => {
      const response = await request(path, { binary: true })
      const content = await response.blob()
      if (asset.bytes != null && content.size !== asset.bytes) throw Error('附件大小不符')
      if (asset.sha256) {
        const hash = await crypto.subtle.digest('SHA-256', await content.arrayBuffer())
        const hex = Array.from(new Uint8Array(hash), (b) => b.toString(16).padStart(2, '0')).join('')
        if (hex !== asset.sha256) throw Error('附件摘要不符')
      }
      const link = document.createElement('a')
      link.href = URL.createObjectURL(new Blob([content], { type: 'application/octet-stream' }))
      const extensions: Record<string, string> = {
        'image/png': 'png',
        'image/jpeg': 'jpg',
        'video/mp4': 'mp4',
        'application/json': 'json',
        'application/pdf': 'pdf',
        'text/plain': 'txt',
        'text/csv': 'csv',
        'model/stl': 'stl',
      }
      const type = asset.mediaType ?? ''
      link.download =
        label + '-' + (asset.stepId || 'file') + '.' + (Object.hasOwn(extensions, type) ? extensions[type] : 'bin')
      link.click()
      setTimeout(() => URL.revokeObjectURL(link.href), 60000)
    })
  return (
    <div className="delivery">
      <Button loading={!!busy} onClick={download}>
        {label}
      </Button>
      <small>
        {' '}
        {asset.mediaType} {asset.bytes != null && asset.bytes + ' 字节'}{' '}
        {asset.sha256 && 'SHA-256 ' + asset.sha256}
      </small>
    </div>
  )
}

type ProgressData = { recent: { key: string; state: string; asset: Asset }[]; position: unknown; effect: unknown }
export function Progress({ id, namespace }: { id: string; namespace: string }) {
  const [selected, select] = useState('')
  const params = new URLSearchParams({ namespace })
  if (selected) params.set('key', selected)
  const base = 'tasks/' + id + '/progress'
  const path = base + '?' + params
  const q = useQuery({
    queryKey: [path],
    queryFn: ({ signal }) => api<ProgressData>(path, { signal }),
    refetchInterval: 8000,
  })
  if (q.isError) return <Fail query={q} />
  if (!q.data) return null
  const { recent, position, effect } = q.data
  if (!recent.length && record(position) && !Object.keys(position).length) return null
  return (
    <section className="panel taskNote">
      <strong>进度与近期回执 · {namespace}</strong>
      <Delivery value={position} />
      {recent.map(({ key, state, asset }) => (
        <div key={key}>
          <Button type="link" onClick={() => select(selected === key ? '' : key)}>
            {key}
          </Button>{' '}
          · {state}
          {asset.sha256 && (
            <>
              <p>
                来源运行 {asset.runId} · 步骤 {asset.stepId}
              </p>
              <Attachment
                asset={asset}
                label="下载附件"
                path={base + '/asset?' + new URLSearchParams({ namespace, key })}
              />
            </>
          )}
          {key === selected && <Delivery value={effect} />}
        </div>
      ))}
    </section>
  )
}
