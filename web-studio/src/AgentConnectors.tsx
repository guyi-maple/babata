import { useState } from 'react'
import { Alert, Button, Form, Input, Modal, Select, Spin, Tag } from 'antd'
import { Bot, Laptop, Plus } from 'lucide-react'
import { api, refresh, useList, type Agent, type AgentConnector, type Version } from './api'
import { Fail, Header, useAction } from './ui'
import type { Device } from './Devices'
import type { Go } from './Workspace'

const path = 'connectors/agents'

export default function AgentConnectors({ go }: { go: Go }) {
  const instances = useList<AgentConnector>(path, 15000)
  const [open, show] = useState(false)
  const { run, busy } = useAction()
  if (instances.isError) return <Fail query={instances} />
  if (!instances.data) return <Spin />
  return <>
    <Header title="Agent 连接器" sub="发布 Agent 会自动创建连接器。也可以固定指定版本，或连接电脑上的 ACP 工具。">
      <Button type="primary" icon={<Plus size={16} />} onClick={() => show(true)}>添加 Agent 连接器</Button>
    </Header>
    <div className="panel list">
      {!instances.data.length && <div className="empty">尚无连接器。可先在 Agent 工作室发布助手，或在电脑上登记 ACP 工具。</div>}
      {instances.data.map(c => <div key={c.id} className="row item">
        <b className="tile">{c.toolId ? <Laptop /> : <Bot />}</b>
        <div className="grow">
          <strong>{c.name}</strong>
          <p>{c.toolId ? '本地 ACP · ' + c.toolId + ' · 设备 ' + c.deviceConnectorId
            : (c.automatic ? '自动创建' : '内置 Agent') + ' · 版本 ID ' + c.agentVersionId}</p>
        </div>
        {!c.available && <Tag>{!c.enabled ? '已停用' : c.toolId ? '设备或工具不可用' : '历史版本'}</Tag>}
        <Button disabled={!!busy} onClick={() => run(c.id, async () => {
          await api(path + '/' + c.id, { method: 'PUT', body: { enabled: !c.enabled } })
          await refresh(path)
        })}>{c.enabled ? '停用' : '启用'}</Button>
        <Button disabled={!c.available} onClick={() => go('chat', 'new:connector:' + c.id)}>对话</Button>
      </div>)}
    </div>
    <Button type="link" onClick={() => go('agents')}>前往 Agent 工作室</Button>
    {open && <Create close={() => show(false)} />}
  </>
}

function Create({ close }: { close: () => void }) {
  const [form] = Form.useForm()
  const local = Form.useWatch('implementation', form) === 'local-acp'
  const agent = Form.useWatch('agentId', form)
  const device = Form.useWatch('deviceConnectorId', form)
  const agents = useList<Agent>(local ? '' : 'agents')
  const versions = useList<Version>(!local && agent ? 'agents/' + agent + '/versions' : '')
  const devices = useList<Device>(local ? 'connectors/devices' : '', 10000)
  const tools = useList<string>(local && device ? 'connectors/devices/' + device + '/acp-tools' : '', 10000)
  const { run, busy } = useAction()
  const required = [{ required: true }]
  const failed = [agents, versions, devices, tools].find(q => q.isError)
  return <Modal open title="添加 Agent 连接器" onCancel={close} onOk={() => form.submit()} confirmLoading={!!busy} okText="创建连接器">
    <Form layout="vertical" form={form} preserve={false} initialValues={{ implementation: 'builtin' }}
      onFinish={v => run('create', async () => {
        const target = local ? { deviceConnectorId: v.deviceConnectorId, toolId: v.toolId } : { agentVersionId: v.agentVersionId }
        await api(path, { body: { name: v.name, implementation: v.implementation, ...target } })
        await refresh(path)
        close()
      }, '连接器已创建')}>
      <Form.Item name="name" label="连接器名称" rules={[{ required: true, whitespace: true }]}><Input maxLength={160}/></Form.Item>
      <Form.Item name="implementation" label="实现方式"><Select options={[
        { label: '内置 Agent', value: 'builtin' }, { label: '本地 ACP', value: 'local-acp' },
      ]}/></Form.Item>
      {failed && <Fail query={failed}/>}
      {local ? <>
        <Form.Item name="deviceConnectorId" label="目标电脑" rules={required}>
          <Select onChange={() => form.resetFields(['toolId'])} options={devices.data?.filter(d => d.acpAvailable).map(d => ({value:d.id, label:d.name + ' · ' + d.id}))}/>
        </Form.Item>
        <Form.Item name="toolId" label="ACP 工具" rules={required}>
          <Select disabled={!device} options={tools.data?.map(t => ({label:t,value:t}))}/>
        </Form.Item>
        <Alert type="warning" title="仅显示已配对并上报 ACP 工具的在线电脑。对话内容会发送到所选电脑，工具使用本机权限运行。"/>
      </> : <>
        <Form.Item name="agentId" label="内置 Agent" rules={required}>
          <Select onChange={() => form.resetFields(['agentVersionId'])} options={agents.data?.filter(a=>a.currentVersionId).map(a=>({value:a.id,label:a.name}))}/>
        </Form.Item>
        <Form.Item name="agentVersionId" label="发布版本" rules={required}>
          <Select disabled={!agent} options={versions.data?.map(v=>({value:v.id,label:'V'+v.versionNo}))}/>
        </Form.Item>
      </>}
    </Form>
  </Modal>
}
