import { useState } from 'react'
import { Alert, Button, Form, Input, InputNumber, Modal, Popconfirm, Switch, Spin, Tag } from 'antd'
import { ArrowRight, Boxes, Clock, Search, FlaskConical, KeyRound, Plus } from 'lucide-react'
import { api, refresh, useList, type ModelConnector, type Tool } from './api'
import { Fail, Header, useAction } from './ui'
import type { Go } from './Workspace'

export function Models({ go }: { go: Go }) {
  const models = useList<ModelConnector>('connectors/models')
  const { busy, run } = useAction()
  const [modal, show] = useState('')
  const [editingModel, setEditingModel] = useState<ModelConnector>()
  const [passed, setPassed] = useState<string[]>([])
  if (models.isError) return <Fail query={models} />
  if (!models.data) return <Spin />
  return (
    <>
      <Header title="模型连接器" sub="每个实例连接一个 OpenAI 兼容模型，可供多个 Agent 使用。">
        <Button
          type="primary"
          icon={<Plus size={17} />}
          onClick={() => {
            setEditingModel(undefined)
            show('model')
          }}
        >
          添加连接器
        </Button>
      </Header>
      <div className="panel list">
        {models.data.map((m) => (
          <div className="row item" key={m.id}>
            <b className="tile">
              <Boxes />
            </b>
            <div className="grow">
              <strong>{m.name}</strong>
              <p>
                {m.modelKey} · {m.baseUrl} · {m.timeoutSeconds}s
              </p>
            </div>
            {!m.enabled && <Tag>已停用</Tag>}
            {!m.apiKeyConfigured && <Tag color="orange">请补录 API Key</Tag>}
            {m.enabled && m.apiKeyConfigured && !m.available && <Tag color="orange">地址未获允许</Tag>}
            {passed.includes(m.revisionId) && <Tag color="green">连接正常</Tag>}
            <Button onClick={() => { setEditingModel(m); show('model') }}>编辑</Button>
            <Popconfirm
              disabled={!m.available}
              title="向该模型发送测试请求？"
              description="将实际调用配置的模型，可能产生费用。"
              onConfirm={() =>
                run(
                  m.id,
                  async () => {
                    setPassed((prev) => prev.filter((i) => i !== m.revisionId))
                    await api('connectors/models/' + m.id + '/test', { body: {}, key: crypto.randomUUID() })
                    setPassed((prev) => [...prev, m.revisionId])
                  },
                  '连接测试通过',
                )
              }
            >
              <Button
                icon={<FlaskConical size={15} />}
                disabled={!m.available}
                loading={busy === m.id}
              >
                测试连接
              </Button>
            </Popconfirm>
          </div>
        ))}
        {!models.data.length && <div className="empty">添加连接器后，即可在 Agent 工作室选择模型。</div>}
      </div>
      {!!models.data.length && (
        <Button type="link" onClick={() => go('agents')}>
          前往 Agent 工作室 <ArrowRight size={16} />
        </Button>
      )}
      <Modal
        title={editingModel ? '编辑连接器' : '添加连接器'}
        open={modal === 'model'}
        footer={null}
        destroyOnHidden
        onCancel={() => show('')}
      >
        <Form
          name="model"
          layout="vertical"
          initialValues={editingModel ?? { baseUrl: 'https://api.openai.com/v1', enabled: true, timeoutSeconds: 30 }}
          onFinish={(body) =>
            run(
              'model',
              async () => {
                if (editingModel) {
                  await api('connectors/models/' + editingModel.id, { method: 'PUT', body })
                  setPassed((prev) => prev.filter((id) => id !== editingModel.revisionId))
                } else await api('connectors/models', { body })
                await refresh('connectors/models')
                show('')
              },
              '连接器已保存',
            )
          }
        >
          <Form.Item name="name" label="连接器名称" rules={[{ required: true, whitespace: true }]}>
            <Input placeholder="例如 日常对话" maxLength={80} />
          </Form.Item>
          <Form.Item
            name="baseUrl"
            label="服务地址"
            extra="必须与后端允许的完整地址一致"
            rules={[{ required: true, type: 'url' }]}
          >
            <Input />
          </Form.Item>
          <Form.Item
            name="apiKey"
            label="API Key"
            dependencies={['baseUrl']}
            extra={editingModel?.apiKeyConfigured ? '留空保留原密钥。更改服务地址时请重新输入。' : '密钥加密保存，保存后无法查看。'}
            rules={[({ getFieldValue }) => ({
              required: !editingModel?.apiKeyConfigured || getFieldValue('baseUrl') !== editingModel.baseUrl,
              whitespace: true,
              message: '请输入 API Key',
            })]}
          >
            <Input.Password prefix={<KeyRound size={15} />} autoComplete="new-password" maxLength={4096} />
          </Form.Item>
          <Form.Item name="modelKey" label="模型 ID" rules={[{ required: true, whitespace: true }]}>
            <Input maxLength={200} placeholder="例如 deepseek-chat" />
          </Form.Item>
          <div className="numbers">
            <Form.Item name="temperature" label="温度">
              <InputNumber min={0} max={2} step={0.1} placeholder="默认" />
            </Form.Item>
            <Form.Item name="maxTokens" label="最大 Token">
              <InputNumber min={1} precision={0} placeholder="默认" />
            </Form.Item>
            <Form.Item name="timeoutSeconds" label="超时（秒）">
              <InputNumber min={1} max={300} precision={0} />
            </Form.Item>
          </div>
          <Form.Item name="enabled" label="启用" valuePropName="checked"
            extra="已发布的 Agent 使用发布时的配置。修改后需重新发布 Agent 才会使用新配置。停用会阻止所有版本的新调用。">
            <Switch />
          </Form.Item>
          <Button block type="primary" htmlType="submit" loading={busy === 'model'}>
            保存连接器
          </Button>
        </Form>
      </Modal>
    </>
  )
}

type SearchHit = { title: string; url: string; snippet: string }

function BuiltinTool({ tool }: { tool: Tool }) {
  const search = tool.descriptor.code === 'web.search'
  const { busy, run } = useAction()
  const [value, setValue] = useState(search ? '' : Intl.DateTimeFormat().resolvedOptions().timeZone)
  const [now, setNow] = useState('')
  const [results, setResults] = useState<SearchHit[]>()
  const label = search ? '网络搜索' : '查询当前时间'
  const test = () => run('test', async () => {
    setResults(undefined)
    setNow('')
    const path = 'capabilities/' + tool.id + '/invoke'
    const key = crypto.randomUUID()
    if (search) {
      const data = await api<{ output: { results: SearchHit[] } }>(path, { body: { query: value.trim() }, key })
      setResults(data.output.results)
    } else {
      const body = value.trim() ? { timezone: value.trim() } : {}
      const data = await api<{ output: { dateTime: string; timezone: string } }>(path, { body, key })
      setNow(data.output.dateTime + ' · ' + data.output.timezone)
    }
  })
  return (
    <article className="panel tool" style={{ marginBottom: 16 }}>
      <div className="row">
        <b className="tile">{search ? <Search /> : <Clock />}</b>
        <div className="grow"><strong>{label}</strong><p>{tool.descriptor.code}@{tool.descriptor.version}</p></div>
        <Tag color="green">默认可用</Tag>
      </div>
      <p>{search ? '关键词会发送给必应。请勿输入隐私信息或密钥。' : '使用 IANA 时区，默认填入浏览器时区。留空使用服务器时区。'}</p>
      <form className="row" onSubmit={e => { e.preventDefault(); void test() }}>
        <Input aria-label={search ? '搜索关键词' : '时区'} value={value} disabled={!!busy}
          maxLength={search ? 256 : 80} placeholder={search ? '输入公开搜索关键词' : 'Asia/Shanghai'}
          onChange={e => { setValue(e.target.value); setNow(''); setResults(undefined) }} />
        <Button htmlType="submit" type="primary" loading={!!busy} disabled={search && !value.trim()}>{label}</Button>
      </form>
      {now && <Alert type="success" title={now} />}
      {results?.length === 0 && <p>未找到相关网页</p>}
      {results?.map(hit => <div key={hit.url} style={{ overflowWrap: 'anywhere', marginTop: 14 }}>
        <a href={hit.url} target="_blank" rel="noopener noreferrer">{hit.title}</a>
        <p>{hit.snippet}</p><small>{hit.url}</small>
      </div>)}
    </article>
  )
}

export function Tools() {
  const tools = useList<Tool>('capabilities')
  if (tools.isError) return <Fail query={tools} />
  if (tools.isPending) return <Spin />
  return (
    <>
      <Header title="内置工具" sub="所有 Agent 均可使用下列工具和本人在线设备上报的能力。" />
      {tools.data.map(tool => <BuiltinTool key={tool.id} tool={tool} />)}
    </>
  )
}
