export type Schema = {
  type?: string
  properties?: Record<string, Schema>
  items?: Schema
  required?: string[]
  enum?: unknown[]
  description?: string
}

export function record(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value)
}

// 链接只允许用户主动打开绝对 HTTPS 地址，显示解析后的完整目标。
export function safeLink(text: string) {
  if (!/^https:\/\//i.test(text) || /[\s\\\u0000-\u001f\u007f]/.test(text)) return
  try {
    const url = new URL(text)
    if (!url.username && !url.password) return url.href
  } catch {
    return
  }
}

export function structured(text: string) {
  if (/^\s*[\[{]/.test(text)) {
    try {
      return JSON.parse(text) as unknown
    } catch {
      /* 未知格式保留原文 */
    }
  }
  return text
}

export function inputs(schema: Schema) {
  if (
    schema.required !== undefined &&
    (!Array.isArray(schema.required) || !schema.required.every((k) => typeof k === 'string'))
  )
    return
  if (schema.type !== 'object' || !record(schema.properties)) return
  const fields = Object.entries(schema.properties)
  if (
    fields.length > 50 ||
    fields.some(
      ([key, s]) =>
        !record(s) ||
        typeof s.type !== 'string' ||
        (s.enum !== undefined &&
          (!Array.isArray(s.enum) || s.enum.some((v) => !['string', 'number', 'boolean'].includes(typeof v)))) ||
        !['string', 'integer', 'number', 'boolean', 'array', 'object'].includes(String(s.type)) ||
        ['__proto__', 'constructor', 'prototype'].includes(key),
    )
  )
    return
  return fields
}

export function parseInput(schema: Schema, values: Record<string, string>) {
  const fields = inputs(schema)
  if (!fields) return JSON.parse(values.raw ?? '')
  const body: Record<string, unknown> = Object.create(null)
  for (const [name, field] of fields) {
    const raw = Object.hasOwn(values, name) ? values[name] : ''
    if (!raw && !schema.required?.includes(name)) continue
    if (!raw) throw Error('请填写 ' + name)
    const value = field.type === 'string' ? raw : JSON.parse(raw)
    const valid =
      field.type === 'integer'
        ? Number.isSafeInteger(value)
        : field.type === 'number'
          ? Number.isFinite(value)
          : field.type === 'object'
            ? record(value)
            : field.type === 'array'
              ? Array.isArray(value)
              : typeof value === field.type
    if (!valid || (Array.isArray(field.enum) && !field.enum.includes(value))) throw Error('请检查字段 ' + name)
    body[name] = value
  }
  return body
}

export function expired(deadline: string, now = Date.now()) {
  return !(Date.parse(deadline) > now)
}

export function attachmentPath(step: string, part: string) {
  if (/^[1-9]\d{0,18}$/.test(step) && (part === 'qa' || part === 'asset'))
    return 'steps/' + step + '/attachments/' + part
}
