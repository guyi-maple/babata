import { useRef, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Button, Input, Modal, Select, Tag } from 'antd'
import { api, useList } from './api'
import { Header, useAction } from './ui'
import type { Go } from './Workspace'
import { LegacyCanvas, initial, type Graph } from './LegacyCanvas'
import { NativeCanvas } from './NativeCanvas'
import { template, type NativeGraph } from './flowgram.ts'

import { checkParameters, formValues, inputSchema, types, type Schema } from './flowFields.ts'
import { Field, Value } from './FlowControls'

type Body = Graph | NativeGraph
type Draft = { id: string; name: string; body: Body; version: number; published: number }

export default function Workflow({ go }: { go: Go }) {
  const drafts = useList<Draft>('workflows')
  const runtime = useQuery({
    queryKey: ['flowgram/info'],
    queryFn: () => api<{ enabled: boolean; executors?: string[] }>('flowgram/info'),
  })
  const [draft, setDraft] = useState<Draft>()
  const [source, setSource] = useState<Body>(template)
  const [key, reset] = useState(0)
  const [name, setName] = useState('')
  const [text, setText] = useState('')
  const previousSchema = useRef<Schema | undefined>(undefined)
  const [form, setForm] = useState<{ schema: Schema; published: boolean }>()
  const [values, setValues] = useState<Record<string, unknown>>({})
  const legacy = useRef<{ read: (publish: boolean) => Graph }>(null)
  const native = useRef<{ read: () => NativeGraph }>(null)
  const { run, busy } = useAction()
  const isNative = source.schemaVersion === 2
  const disabled = isNative && !runtime.data?.enabled
  function open(row?: Draft, body: Body = row?.body ?? template) {
    setDraft(row)
    setName(row?.name ?? '')
    setSource(body)
    reset((n) => n + 1)
    setText('')
    setValues({})
  }
  async function save(publish = false) {
    const body = isNative ? native.current!.read() : legacy.current!.read(publish)
    if (publish && body.schemaVersion === 2 && body.layout === 'free') checkParameters(body.document)
    if (!name.trim()) throw Error('请填写工作流名称')
    if (body.schemaVersion === 1 && !body.nodes.length) throw Error('请添加节点')
    const row = draft
      ? await api<Draft>('workflows/' + draft.id, { method: 'PUT', revision: draft.version, body })
      : await api<Draft>('workflows', { body: { name: name.trim(), ...body } })
    setDraft(row)
    try {
      if (publish) {
        await api('workflows/' + row.id + '/publish', { revision: row.version, body: {} })
        setDraft(await api<Draft>('workflows/' + row.id))
      }
    } finally {
      await drafts.refetch()
    }
    return row
  }
  async function showInputs(published: boolean) {
    const graph = published
      ? (await api<{ body: NativeGraph }>('workflows/' + draft!.id + '/versions/' + draft!.published)).body
      : native.current!.read()
    if (!published && graph.layout === 'free') checkParameters(graph.document)
    const schema = inputSchema(graph)
    setValues(formValues(schema, previousSchema.current, values))
    previousSchema.current = schema
    setForm({ schema, published })
  }
  async function submit() {
    if (!form) return
    const body = Object.fromEntries(
      Object.keys(form.schema.properties ?? {})
        .filter((k) => values[k] != null)
        .map((k) => [k, values[k]]),
    )
    for (const k of form.schema.required ?? [])
      if (body[k] == null || body[k] === '') throw Error('请填写必填参数 ' + k)
    if (form.published) {
      await start(body)
      setForm(undefined)
      return
    }
    const row = await save()
    const result = await api<{ valid: boolean; errors?: unknown }>(
      'flowgram/workflows/' + row.id + '/validate',
      { body },
    )
    if (!result.valid)
      throw Error(
        '校验失败，请检查连线和输入类型。' + (Array.isArray(result.errors) ? result.errors.join('，') : ''),
      )
    setForm(undefined)
  }
  async function start(body: object) {
    const path = isNative
      ? 'flowgram/workflows/' + draft!.id + '/versions/' + draft!.published + '/runs'
      : 'workflows/' + draft!.id + '/runs'
    const result = await api<{ runId: string }>(path, {
      key: crypto.randomUUID(),
      body,
    })
    go('tasks', 'run-' + result.runId)
  }
  return (
    <>
      <Header title="工作流工作室" sub="拖动端口连接节点，点击节点编辑参数。发布会冻结当前画布。">
        <div className="flowActions">
          <Button disabled={!!busy} onClick={() => open(undefined, initial)}>
            新建工具工作流
          </Button>
          <Button disabled={!!busy} onClick={() => open()}>
            新建工作流
          </Button>
        </div>
      </Header>
      <div className="flowActions">
        <Select
          aria-label="打开草稿"
          placeholder="打开草稿"
          style={{ width: 190 }}
          disabled={!!busy}
          value={draft?.id}
          options={drafts.data
            ?.filter((d) =>
              d.body.schemaVersion === 2
                ? Array.isArray(d.body.document?.nodes)
                : Array.isArray(d.body.nodes),
            )
            .map((d) => ({ value: d.id, label: d.name }))}
          onChange={(id) => open(drafts.data?.find((d) => d.id === id))}
        />
        <Input
          style={{ width: 200 }}
          placeholder="工作流名称"
          maxLength={100}
          value={name}
          disabled={!!draft || !!busy}
          onChange={(e) => setName(e.target.value)}
        />
        <Tag>{isNative ? 'FlowGram v2' : '工具与 Agent v1'}</Tag>
        <Button
          disabled={!!busy}
          onClick={() =>
            run(
              'save',
              async () => {
                await save()
              },
              '草稿已保存',
            )
          }
        >
          保存草稿
        </Button>
        <Button
          type="primary"
          disabled={!!busy}
          onClick={() =>
            run(
              'publish',
              async () => {
                await save(true)
              },
              '已发布新版本',
            )
          }
        >
          校验并发布
        </Button>
        {!!draft?.published && <Tag color="green">已发布 V{draft.published}</Tag>}
      </div>
      {source.schemaVersion === 2 ? (
        <NativeCanvas key={key} ref={native} source={source} executors={runtime.data?.executors} />
      ) : (
        <LegacyCanvas key={key} ref={legacy} source={source} />
      )}
      <div className="flowActions">
        {!isNative && (
          <Input
            style={{ width: 300 }}
            placeholder="运行输入 text"
            value={text}
            onChange={(e) => setText(e.target.value)}
          />
        )}
        {isNative && (
          <Button disabled={disabled || !!busy} onClick={() => run('validate', () => showInputs(false))}>
            保存并校验输入
          </Button>
        )}
        <Button
          disabled={disabled || !draft?.published || (!isNative && !text) || !!busy}
          onClick={() => run('start', () => (isNative ? showInputs(true) : start({ text })))}
        >
          运行已发布版本
        </Button>
        {disabled && !runtime.isPending && (
          <small>
            {runtime.isError ? '无法连接 FlowGram 运行时' : '当前账户未启用运行时'}，仍可保存和发布。
          </small>
        )}
      </div>
      <Modal
        title={form?.published ? '运行已发布版本 V' + draft?.published : '校验草稿输入'}
        open={!!form}
        confirmLoading={!!busy}
        okText={form?.published ? '确认运行' : '保存并校验'}
        onCancel={() => setForm(undefined)}
        onOk={() => run('submit', submit, form?.published ? undefined : '草稿已保存，运行时校验通过')}
      >
        <p>以下参数来自{form?.published ? '已发布版本' : '当前草稿'}的开始节点。请勿输入真实密钥。</p>
        {Object.entries(form?.schema.properties ?? {}).map(([k, schema]) => (
          <Field
            key={k}
            label={
              k +
              ' · ' +
              (types[schema.type] ?? schema.type) +
              (form?.schema.required?.includes(k) ? '（必填）' : '（可选）')
            }
            hint={schema.description}
          >
            <Value
              label={'运行参数 ' + k}
              schema={schema}
              value={values[k]}
              onChange={(v) => setValues({ ...values, [k]: v })}
            />
          </Field>
        ))}
      </Modal>
    </>
  )
}
