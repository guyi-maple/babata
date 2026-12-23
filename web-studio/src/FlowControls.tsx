import { useState, type ReactNode } from 'react'
import { Button, Checkbox, Input, InputNumber, Select, Switch } from 'antd'
import {
  constant,
  empty,
  rename,
  scalar,
  types,
  unique,
  type Schema,
  type Binding,
  type sources,
} from './flowFields.ts'
export type Choices = ReturnType<typeof sources>
export function Field({ label, hint, children }: { label: string; hint?: string; children: ReactNode }) {
  return (
    <div className="wfField">
      <b>{label}</b>
      {hint && <small>{hint}</small>}
      {children}
    </div>
  )
}
export function Options({
  label,
  value,
  options,
  onChange,
}: {
  label: string
  value?: string
  options: Record<string, string>
  onChange: (v: string) => void
}) {
  return (
    <Select
      aria-label={label}
      value={value}
      options={Object.entries(options).map(([value, label]) => ({ value, label }))}
      onChange={onChange}
    />
  )
}
function KeyName({
  name,
  fields,
  onChange,
}: {
  name: string
  fields: object
  onChange: (v: string) => void
}) {
  const [text, set] = useState(name)
  const ok = text.trim() && (text === name || !Object.hasOwn(fields, text.trim()))
  return (
    <div>
      <small>字段名</small>
      <Input
        aria-label={'字段名 ' + name}
        value={text}
        status={ok ? '' : 'error'}
        onChange={(e) => set(e.target.value)}
        onPressEnter={(e) => e.currentTarget.blur()}
        onBlur={() => {
          if (ok && text.trim() !== name) onChange(text.trim())
          else set(name)
        }}
      />
      {!ok && <small>请填写不重复的字段名</small>}
    </div>
  )
}
export function Value({
  label,
  schema,
  value,
  onChange,
}: {
  label: string
  schema: Schema
  value: any
  onChange: (v: any) => void
}) {
  switch (schema.type) {
    case 'boolean':
      return value == null ? (
        <Select
          aria-label={label}
          placeholder="请选择是否"
          options={[
            { value: 1, label: '是' },
            { value: 0, label: '否' },
          ]}
          onChange={(v) => onChange(!!v)}
        />
      ) : (
        <Switch
          aria-label={label}
          checked={!!value}
          checkedChildren="是"
          unCheckedChildren="否"
          onChange={onChange}
        />
      )
    case 'integer':
    case 'number':
      return (
        <InputNumber
          aria-label={label}
          value={value}
          precision={schema.type === 'integer' ? 0 : undefined}
          onChange={onChange}
        />
      )
    case 'array': {
      const list: any[] = Array.isArray(value) ? value : []
      return (
        <div className="wfGroup">
          {list.map((v, i) => (
            <div key={i} className="wfRow">
              <Value
                label={label + (i + 1)}
                schema={schema.items ?? scalar(v)}
                value={v}
                onChange={(x) => onChange(list.map((item, j) => (i === j ? x : item)))}
              />
              <Button danger onClick={() => onChange(list.filter((_, j) => i !== j))}>
                移除
              </Button>
            </div>
          ))}
          <Button onClick={() => onChange([...list, empty(schema.items?.type ?? 'string')])}>添加一项</Button>
        </div>
      )
    }
    case 'object': {
      const obj = value && typeof value === 'object' ? value : {}
      const fields =
        schema.properties && Object.keys(schema.properties).length ? schema.properties : undefined
      return (
        <div className="wfGroup">
          {Object.keys(fields ?? obj).map((k) => (
            <div className="wfBox" key={k}>
              {fields ? (
                <strong>
                  {k} {fields[k].description}
                </strong>
              ) : (
                <>
                  <KeyName name={k} fields={obj} onChange={(v) => onChange(rename(obj, k, v))} />
                  <div className="wfRow">
                    <Options
                      label="值类型"
                      value={scalar(obj[k]).type}
                      options={types}
                      onChange={(t) => onChange({ ...obj, [k]: empty(t) })}
                    />
                    <Button danger onClick={() => onChange(rename(obj, k, ''))}>
                      删除
                    </Button>
                  </div>
                </>
              )}
              <Value
                label={label + ' ' + k}
                schema={fields?.[k] ?? scalar(obj[k])}
                value={obj[k]}
                onChange={(x) => onChange({ ...obj, [k]: x })}
              />
            </div>
          ))}
          {!fields && <Button onClick={() => onChange({ ...obj, [unique(obj)]: '' })}>添加属性</Button>}
        </div>
      )
    }
    default:
      return <Input aria-label={label} value={value ?? ''} onChange={(e) => onChange(e.target.value)} />
  }
}
export function Reference({
  label,
  value,
  choices,
  update,
}: {
  label: string
  value?: Binding
  choices: Choices
  update: (v: Binding) => void
}) {
  const key = value?.content?.length ? JSON.stringify(value.content) : undefined
  const missing = key && !choices.some((c) => c.value === key)
  return (
    <>
      <Select
        aria-label={label}
        placeholder="选择来源节点和字段"
        value={key}
        options={
          missing
            ? [...choices, { value: key, label: '来源不可用 · ' + value?.content.join(' / ') }]
            : choices
        }
        status={missing ? 'error' : undefined}
        notFoundContent="没有匹配的输出，请先定义字段"
        onChange={(v) => update({ type: 'ref', content: JSON.parse(v) })}
      />
      {missing && <small>请重新选择类型匹配的输出。</small>}
    </>
  )
}
export function Bind({
  label,
  schema,
  value,
  choices,
  update,
  multi = false,
}: {
  label: string
  schema: Schema
  value?: Binding
  choices: Choices
  update: (v: Binding) => void
  multi?: boolean
}) {
  const kind = value?.type ?? 'constant'
  let content = value?.content
  if (kind === 'constant' && ['array', 'object'].includes(schema.type) && typeof content === 'string') {
    try {
      content = JSON.parse(content)
    } catch {
      return (
        <p>
          原值无法拆分。<Button onClick={() => update(constant(empty(schema.type)))}>重设此字段</Button>
        </p>
      )
    }
  }
  return (
    <div className="wfGroup">
      <small>取值方式</small>
      <Options
        label={label + '取值方式'}
        options={{
          constant: '固定值',
          ref: '引用节点输出',
          ...(schema.type === 'string' ? { template: '文本模板' } : {}),
        }}
        value={kind}
        onChange={(type) => update({ type, content: type === 'ref' ? [] : empty(schema.type) })}
      />
      {kind === 'ref' ? (
        <Reference
          label={label}
          value={value}
          choices={choices.filter((o) => o.schema.type === schema.type)}
          update={update}
        />
      ) : kind === 'template' || multi ? (
        <>
          <Input.TextArea
            aria-label={label}
            rows={3}
            value={value?.content}
            onChange={(e) => update({ type: kind, content: e.target.value })}
          />
          {kind === 'template' && <small>用 {'{{start_0.text}}'} 插入节点输出。</small>}
        </>
      ) : (
        <Value label={label} schema={schema} value={content} onChange={(v) => update(constant(v))} />
      )}
    </div>
  )
}
export function Fields({
  data,
  section,
  title,
  hint,
  choices,
  patch,
  start = false,
  mapped = false,
}: {
  data: any
  section: string
  title: string
  hint: string
  choices: Choices
  patch: (v: any) => void
  start?: boolean
  mapped?: boolean
}) {
  const schema: Schema = data[section] ?? { type: 'object' }
  const props = schema.properties ?? {}
  const required = schema.required ?? []
  const valuesKey = section + 'Values'
  const values = data[valuesKey] ?? {}
  function change(properties: object, bindings = values, keys = required) {
    patch({
      [section]: { ...schema, properties, ...(start || schema.required ? { required: keys } : {}) },
      ...(mapped ? { [valuesKey]: bindings } : {}),
    })
  }
  return (
    <Field label={title} hint={hint}>
      {Object.entries(props).map(([key, field]) => {
        function move(next: string) {
          change(
            rename(props, key, next),
            rename(values, key, next),
            required.map((k) => (k === key ? next : k)).filter(Boolean),
          )
        }
        function setType(type: string) {
          const next = {
            ...field,
            type,
            properties: undefined,
            required: undefined,
            items: type === 'array' ? { type: 'string' } : undefined,
          }
          change({ ...props, [key]: next }, { ...values, [key]: constant(empty(type)) })
        }
        return (
          <div key={key} className="wfBox">
            <div className="wfRow">
              <KeyName name={key} fields={props} onChange={move} />
              <Button danger onClick={() => move('')}>
                删除
              </Button>
            </div>
            <Field label="数据类型">
              <Options label={key + '类型'} value={field.type} options={types} onChange={setType} />
            </Field>
            {field.type === 'array' && (
              <Field label="列表元素类型">
                <Options
                  label="列表元素类型"
                  value={field.items?.type}
                  options={{ string: '文本', number: '数字', boolean: '布尔值', object: '对象' }}
                  onChange={(type) => change({ ...props, [key]: { ...field, items: { type } } })}
                />
              </Field>
            )}
            {start && (
              <>
                <Checkbox
                  checked={required.includes(key)}
                  onChange={(e) =>
                    change(
                      props,
                      values,
                      e.target.checked ? [...required, key] : required.filter((k) => k !== key),
                    )
                  }
                >
                  运行时必填
                </Checkbox>
                <Input
                  aria-label={key + '说明'}
                  placeholder="用途说明，运行时展示"
                  value={field.description}
                  onChange={(e) => change({ ...props, [key]: { ...field, description: e.target.value } })}
                />
              </>
            )}
            {mapped && (
              <Bind
                label={'输入映射 ' + key}
                schema={field}
                value={values[key]}
                choices={choices}
                update={(v) => patch({ [valuesKey]: { ...values, [key]: v } })}
              />
            )}
          </div>
        )
      })}
      <Button
        type="dashed"
        onClick={() => {
          const key = unique(props)
          change({ ...props, [key]: { type: 'string' } }, { ...values, [key]: constant('') })
        }}
      >
        添加{title}
      </Button>
    </Field>
  )
}
