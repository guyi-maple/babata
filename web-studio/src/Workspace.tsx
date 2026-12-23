import { lazy, useState, Suspense } from 'react'
import { Button, Drawer, Dropdown, Spin } from 'antd'
import { useQuery } from '@tanstack/react-query'
import {
  Bot,
  Monitor,
  Mic,
  BriefcaseBusiness,
  ListChecks,
  ShieldCheck,
  Boxes,
  ChevronDown,
  LogOut,
  Menu,
  MessageCircle,
  MessagesSquare,
  Plus,
  Wrench,
} from 'lucide-react'
import { api, auth, useList, type Chat } from './api'
import { Brand } from './Brand'
import { Fail, CopyText } from './ui'

import { ChatView } from './Chat'
const Workflow = lazy(() => import('./Workflow'))
const Meetings = lazy(() => import('./Meetings'))
const Devices = lazy(() => import('./Devices').then(m => ({ default: m.Devices })))
const Recruitment = lazy(() => import('./Devices').then(m => ({ default: m.Recruitment })))
const Tasks = lazy(() => import('./Tasks').then((m) => ({ default: m.Tasks })))
const Approvals = lazy(() => import('./Tasks').then((m) => ({ default: m.Approvals })))
const Models = lazy(() => import('./Settings').then((m) => ({ default: m.Models })))
const Tools = lazy(() => import('./Settings').then((m) => ({ default: m.Tools })))
const Agents = lazy(() => import('./Agents').then((m) => ({ default: m.Agents })))

const nav = [
  ['chat', '对话', MessagesSquare],
  ['tasks', '任务中心', ListChecks],
  ['workflow', '工作流工作室', Boxes],
  ['approvals', '审批中心', ShieldCheck],
  ['devices', '设备中心', Monitor],
  ['meetings', '会议纪要', Mic],
  ['jobs', '求职模拟', BriefcaseBusiness],
  ['agents', 'Agent 工作室', Bot],
  ['models', '模型管理', Boxes],
  ['tools', '工具与授权', Wrench],
] as const
export type Page = (typeof nav)[number][0]
export type Go = (page: Page, id?: string) => void

export default function Workspace() {
  // OIDC 回调会重写地址，仅按登录主体保留页面与数字标识。
  const routeKey = 'studio-route:' + auth.subject
  const [saved, target] = (sessionStorage.getItem(routeKey) || '').split('/')
  const [page, setPage] = useState<Page>(saved === 'devices' || saved === 'meetings' || saved === 'jobs' || saved === 'tasks' || saved === 'approvals' ? saved : 'chat')
  const [id, setId] = useState(/^(task|run)-[1-9][0-9]*$/.test(target) ? target : '')
  const [drawer, open] = useState(false)
  const [seq, setSeq] = useState(0)
  const go: Go = (next, key = '') => {
    if (next === 'devices' || next === 'meetings' || next === 'jobs' || next === 'tasks' || next === 'approvals') sessionStorage.setItem(routeKey, next + '/' + key)
    else sessionStorage.removeItem(routeKey)
    setPage(next)
    setId(key)
    open(false)
    setSeq((n) => n + 1)
  }
  const me = useQuery({ queryKey: ['me'], queryFn: () => api<{ ownerId: string }>('me') })
  const chats = useList<Chat>('conversations')
  const name = String(auth.tokenParsed?.preferred_username || '个人账户')
  const side = (
    <div className="rail">
      <Brand />
      <Button className="newChat" icon={<Plus size={18} />} type="primary" onClick={() => go('chat')}>
        新对话
      </Button>
      <nav>
        {nav.map(([key, label, Icon]) => (
          <button key={key} className={page === key ? 'selected' : ''} onClick={() => go(key)}>
            <Icon />
            {label}
          </button>
        ))}
      </nav>
      <div className="sectionTitle">最近会话</div>
      <div className="recent">
        {chats.data?.map((chat) => (
          <button
            key={chat.id}
            title={chat.title}
            className={chat.id === id && page === 'chat' ? 'selected' : ''}
            onClick={() => go('chat', chat.id)}
          >
            <MessageCircle />
            <span>{chat.title}</span>
          </button>
        ))}
        {chats.isError ? (
          <button onClick={() => chats.refetch()}>重新加载会话</button>
        ) : (
          !chats.isPending && !chats.data?.length && <p>还没有历史会话</p>
        )}
      </div>
      <Dropdown
        trigger={['click']}
        menu={{
          items: [
            {
              key: 'out',
              icon: <LogOut size={16} />,
              label: '退出登录',
              onClick: () => {
                sessionStorage.removeItem('babata-session')
                auth.logout({ redirectUri: location.origin + '/' })
              },
            },
          ],
        }}
      >
        <button className="account">
          <b>{name.slice(0, 1).toUpperCase()}</b>
          <span>
            {name}
            <small>个人工作区</small>
          </span>
          <ChevronDown size={15} />
        </button>
      </Dropdown>
    </div>
  )
  return (
    <div className="layout">
      <aside>{side}</aside>
      <Drawer
        placement="left"
        size={260}
        open={drawer}
        onClose={() => open(false)}
        closable={false}
        styles={{ body: { padding: 0 } }}
      >
        {side}
      </Drawer>
      <main className="main">
        <div className="bar">
          <Button
            className="hamburger"
            aria-label="打开导航"
            type="text"
            icon={<Menu size={21} />}
            onClick={() => open(true)}
          />
          <span>工作台</span>
          <i>/</i>
          {nav.find((n) => n[0] === page)?.[1]}
          {me.data && (
            <div className="who" title={me.data.ownerId}>
              <em /> 账户 {me.data.ownerId.slice(0, 8)}
              <CopyText text={me.data.ownerId} />
            </div>
          )}
        </div>
        <Suspense
          fallback={
            <div className="center">
              <Spin />
            </div>
          }
        >
          {me.isPending ? (
            <div className="center">
              <Spin />
            </div>
          ) : me.isError ? (
            <Fail query={me} />
          ) : page === 'chat' ? (
            <ChatView key={seq} initial={id} go={go} onCreate={setId} />
          ) : (
            <div className="scroll">
              <div className="content" key={seq}>
                {page === 'tasks' ? (
                  <Tasks route={id} go={go} />
                ) : page === 'workflow' ? (
                  <Workflow go={go} />
                ) : page === 'approvals' ? (
                  <Approvals go={go} route={id} />
                ) : page === 'devices' ? (
                  <Devices go={go} />
                ) : page === 'meetings' ? (
                  <Meetings go={go} />
                ) : page === 'jobs' ? (
                  <Recruitment go={go} />
                ) : page === 'models' ? (
                  <Models go={go} />
                ) : page === 'tools' ? (
                  <Tools />
                ) : (
                  <Agents go={go} />
                )}
              </div>
            </div>
          )}
        </Suspense>
      </main>
    </div>
  )
}
