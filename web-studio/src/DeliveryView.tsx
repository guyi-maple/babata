import { useEffect, useState } from 'react'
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
