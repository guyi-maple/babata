import { useState } from 'react'
import { Alert, Button, Input, Modal, Popconfirm, QRCode, Spin, Tag } from 'antd'
import { Monitor, Plus } from 'lucide-react'
import { api, refresh, request, useList } from './api'
import { CopyText, Fail, Header, time, useAction } from './ui'
import { labels } from './taskState'
import { emptyCapabilityMessage } from './deviceState'
import './devices.css'

const path = 'connectors/devices'

export type Device = {
  enabled: boolean
  available: boolean
  acpAvailable: boolean
  capabilities: { scope: string }[]
  tag: string
  id: string
  name: string
  state: string
  lastSeen: string
  allowedSites?: string[]
  sitesLocked?: boolean
  pendingSites?: string[]
  siteError?: boolean
}
type Ticket = { ticket: string; expiresAt: string }
const status = (value: string) => (
  <Tag
    color={
      ['SUCCEEDED', 'ONLINE'].includes(value)
        ? 'green'
        : ['FAILED', 'UNCONFIRMED', 'REVOKED'].includes(value)
          ? 'red'
          : 'default'
    }
  >
    {labels[value] || value}
  </Tag>
)

function SiteRules({ device }: { device: Device }) {
  const [draft, edit] = useState<string>()
  const { busy, run } = useAction()
  if (!device.allowedSites || device.state === 'REVOKED') return null
  const rules = draft?.split(/\r?\n/).map(line => line.trim()).filter(Boolean) ?? []
  const invalid = rules.findIndex(rule => {
    if (new TextEncoder().encode(rule).length > 256) return true
    try {
      if (rule.startsWith('re:') || rule.startsWith('^')) {
        const pattern = rule.replace(/^re:/, '')
        if (!pattern.trim()) return true
        new RegExp(pattern)
        return false
      }
      const url = new URL(rule)
      return !/^https?:\/\/[^/?#]+\/?$/.test(rule) || !!url.username || !!url.password
    } catch {
      return true
    }
  })
  const error = rules.length > 32 ? '最多设置 32 条规则' :
    invalid >= 0 ? '请检查第 ' + (invalid + 1) + ' 条规则，单条最多 256 字节' :
    new Set(rules).size !== rules.length ? '请移除重复规则' : ''
  const save = () => run('sites', async () => {
    await request('devices/' + device.id + '/sites', { body: { allowedSites: rules } })
    edit(undefined)
    await refresh(path)
  }, '已提交，等待设备确认')
  return (
    <section className="siteRules">
      <div className="row">
        <strong className="grow">允许访问的网站</strong>
        {device.sitesLocked ? <Tag color="gold">强安全模式 · 只读</Tag> :
          <Button size="small" onClick={() => edit((device.pendingSites ?? device.allowedSites ?? []).join('\n'))}>编辑</Button>}
      </div>
      {device.allowedSites.length ? <ul>{device.allowedSites.map(rule => <li key={rule}><code>{rule}</code></li>)}</ul> :
        <p>允许访问所有 HTTP 和 HTTPS 网站</p>}
      {device.pendingSites && <p>等待设备{device.state === 'OFFLINE' ? '重连' : '确认'} · {device.pendingSites.join('、') || '允许全部网站'}</p>}
      {device.siteError && <Alert type="error" title="设备未能应用设置，已保留原列表。请检查正则和客户端存储。" />}
      {device.sitesLocked ? <p>由本机 -site 参数指定，只能在客户端修改。</p> : (
        <Modal title={'允许访问的网站 · ' + device.name} open={draft !== undefined}
          onCancel={() => edit(undefined)} onOk={save} okText="保存并下发"
          confirmLoading={!!busy} okButtonProps={{ disabled: !!error }}>
          <p>每行一个站点源或正则表达式，包含协议和可选端口，不含路径。以 re: 或 ^ 开头的规则完整匹配站点源。</p>
          <Input.TextArea aria-label="网站列表" rows={7} value={draft} onChange={event => edit(event.target.value)}
            placeholder={'https://www.baidu.com\nre:https://(www|top)[.]baidu[.]com'} />
          {error ? <Alert type="error" title={error} /> :
            !rules.length && <Alert type="warning" title="列表为空，设备将允许访问所有网站。" />}
          <p>规则变更时会重建隔离浏览器，当前页面将关闭。离线设备会在重连后接收设置。</p>
        </Modal>
      )}
    </section>
  )
}

export function Devices() {
  const devices = useList<Device>(path, 2500)
  const [ticket, setTicket] = useState<Ticket>()
  const { busy, run } = useAction()
  const pair = () =>
    run('pair', async () => setTicket(await api<Ticket>('devices/pair-tickets', { body: {} })))
  const toggle = (device: Device) =>
    run(device.id, async () => {
      await request(path + '/' + device.id, { method: 'PUT', body: { enabled: !device.enabled } })
      await refresh(path, 'connectors/agents', path + '/' + device.id + '/acp-tools')
    })
  const revoke = (id: string) =>
    run(id, async () => {
      await request('devices/' + id + '/revoke', { body: {} })
      await refresh(path, 'connectors/agents', path + '/' + id + '/acp-tools')
    })
  return (
    <>
      <Header title="设备连接器" sub="配对后请核对设备和能力再启用。启用后，内置 Agent 可调用该设备声明的普通工具，本地 ACP 工具可供绑定。">
        <Button type="primary" icon={<Plus size={16} />} loading={busy === 'pair'} onClick={pair}>
          配对设备
        </Button>
      </Header>
      {devices.isError ? (
        <Fail query={devices} />
      ) : !devices.data ? (
        <Spin />
      ) : !devices.data.length ? (
        <div className="panel empty">
          <Monitor />
          <h3>还没有配对的设备</h3>
          <p>启动设备客户端，输入一次性配对码并在本机确认。</p>
        </div>
      ) : (
        <div className="cards">
          {devices.data.map((d) => (
            <article className="panel device" key={d.id}>
              <div className="row">
                <Monitor size={20} />
                <strong className="grow">{d.name}</strong>
                {!d.enabled && d.state !== 'REVOKED' && <Tag>已停用</Tag>}
                {status(d.state)}
              </div>
              <p>
                {d.tag} · ID {d.id} · 最近连接 · {d.lastSeen ? time(d.lastSeen) : '等待客户端连接'}
              </p>
              {!d.capabilities.length && d.state !== 'REVOKED' && (
                <p>{emptyCapabilityMessage(d.state, d.lastSeen)}</p>
              )}
              {d.state !== 'REVOKED' && d.capabilities.map(({ scope }) => (
                <div className="row" key={scope}>
                  <span className="grow">{scope}</span>
                  {d.available && <Tag color="green">可用</Tag>}
                </div>
              ))}
              {d.enabled && <SiteRules device={d} />}
              {d.state !== 'REVOKED' && (
                <div className="row">
                  <Button disabled={!!busy} onClick={() => toggle(d)}>
                    {d.enabled ? '停用' : '启用'}
                  </Button>
                  <Popconfirm
                    title="撤销后需要重新配对"
                    okText="确认撤销"
                    onConfirm={() => revoke(d.id)}
                  >
                    <Button danger type="text" loading={busy === d.id}>
                      撤销设备
                    </Button>
                  </Popconfirm>
                </div>
              )}
            </article>
          ))}
        </div>
      )}
      <Modal
        title="配对设备"
        open={!!ticket}
        footer={null}
        onCancel={() => setTicket(undefined)}
        destroyOnHidden
      >
        {ticket && (
          <div className="pairCode">
            <QRCode value={ticket.ticket} />
            <p>手机端输入服务地址和配对码。桌面端输入设备名、配对码并确认 YES。</p>
            <code>{ticket.ticket}</code>
            <CopyText text={ticket.ticket} />
            <p>仅限本人使用一次，{time(ticket.expiresAt)} 失效。</p>
          </div>
        )}
      </Modal>
    </>
  )
}
