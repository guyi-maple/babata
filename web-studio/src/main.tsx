import '@fontsource-variable/noto-sans-sc'
import { lazy, Suspense, useEffect, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { App as AntApp, Button, ConfigProvider, Spin } from 'antd'
import zhCN from 'antd/locale/zh_CN'
import { QueryClientProvider } from '@tanstack/react-query'
import { ArrowRight, ShieldCheck, RotateCw } from 'lucide-react'
import { auth, cache } from './api'
import { Brand } from './Brand'
import './style.css'

const Workspace = lazy(() => import('./Workspace'))

function Orbit() {
  return (
    <svg className="orbit" viewBox="0 0 680 560" aria-hidden="true">
      <defs>
        <radialGradient id="planet" cx=".33" cy=".18" r=".85">
          <stop stopColor="#fff" />
          <stop offset=".24" stopColor="#dfd9ff" />
          <stop offset=".49" stopColor="#b699fc" />
          <stop offset=".72" stopColor="#7556ec" />
          <stop offset=".91" stopColor="#4433b6" />
          <stop offset="1" stopColor="#8b85ff" />
        </radialGradient>
        <linearGradient id="path" x2="1" y2=".1">
          <stop stopColor="#fff" stopOpacity=".25" />
          <stop offset=".58" stopColor="#fff" />
          <stop offset="1" stopColor="#ffdcfb" />
        </linearGradient>
        <radialGradient id="moon" cx=".2" cy=".25" r=".86">
          <stop stopColor="white" />
          <stop offset=".4" stopColor="#b3fff2" />
          <stop offset="1" stopColor="#4a93d4" />
        </radialGradient>
        <filter id="glow">
          <feGaussianBlur stdDeviation="13" />
        </filter>
        <path id="star" d="M0 -27 Q2 -2 24 0 Q2 2 0 27 Q-2 2 -24 0 Q-2 -2 0 -27" fill="white" />
      </defs>
      {Array.from({ length: 68 }, (_, i) => (
        <circle
          key={i}
          cx={(i * 211) % 663}
          cy={((i * i + 19) * 49) % 553}
          r={i % 4 === 0 ? 1.7 : 0.8}
          fill="white"
          opacity=".7"
        />
      ))}
      <g transform="rotate(-25 340 285)">
        {[0, 1, 2, 3, 4].map((i) => (
          <ellipse
            key={i}
            cx="340"
            cy="285"
            rx={240 + i * 36}
            ry={67 + i * 21}
            fill="none"
            stroke="white"
            opacity={0.62 - i * 0.11}
          />
        ))}
        <circle cx="340" cy="285" r="165" fill="#d6c3ff" filter="url(#glow)" />
        <circle cx="340" cy="285" r="156" fill="url(#planet)" />
        <path d="M64 285a276 88 0 0 0 552 0" fill="none" stroke="url(#path)" strokeWidth="7" />
        <path d="M100 285a240 67 0 0 0 480 0" fill="none" stroke="white" strokeWidth="1.5" />
        <circle cx="141" cy="388" r="34" fill="url(#moon)" />
        <circle cx="542" cy="200" r="17" fill="url(#planet)" />
      </g>
      <use href="#star" transform="translate(158 169)" />
      <use href="#star" transform="translate(548 361) scale(.7)" />
      <use href="#star" transform="translate(451 66) scale(.55)" />
    </svg>
  )
}

function Root() {
  const [state, setState] = useState('loading')
  const [error, setError] = useState('')
  useEffect(() => {
    const reset = () => {
      cache.clear()
      sessionStorage.removeItem('babata-session')
      setState('login')
    }
    auth.onAuthLogout = reset
    const returning = sessionStorage.getItem('babata-session') === '1'
    auth
      .init({
        pkceMethod: 'S256',
        checkLoginIframe: false,
        onLoad: returning ? 'check-sso' : undefined,
        redirectUri: location.origin + '/',
        messageReceiveTimeout: 6000,
      })
      .then((ok) => {
        if (ok) {
          sessionStorage.setItem('babata-session', '1')
          setState('ready')
        } else reset()
      })
      .catch(() => {
        reset()
        setError('认证服务连接失败，请确认 Keycloak 正在运行。')
      })
  }, [])
  if (state === 'loading')
    return (
      <div className="center">
        <Spin size="large" />
      </div>
    )
  if (state === 'ready') return <Workspace />
  return (
    <main className="login">
      <section className="art">
        <Brand />
        <Orbit />
        <div className="caption">
          <small>PERSONAL AI WORKSPACE</small>
          <h1>你的智能助手工作台</h1>
          <p>配置模型、打造专属 Agent，随时继续上次的对话。</p>
        </div>
      </section>
      <section className="signin">
        <div>
          <Brand />
          <h2>欢迎使用 Babata</h2>
          <p>登录后访问你的助手、工具与历史会话。</p>
          {error ? (
            <>
              <p role="alert">{error}</p>
              <Button block size="large" icon={<RotateCw size={18} />} onClick={() => location.replace('/')}>
                重新连接
              </Button>
            </>
          ) : (
            <Button
              block
              type="primary"
              size="large"
              loading={state === 'redirect'}
              onClick={() => {
                setState('redirect')
                auth.login({ redirectUri: location.origin + '/' }).catch(() => {
                  setError('无法打开登录页面')
                  setState('login')
                })
              }}
            >
              登录工作台 <ArrowRight size={19} />
            </Button>
          )}
          <div className="secure">
            <ShieldCheck size={16} />
            通过 Keycloak 安全登录
          </div>
        </div>
      </section>
    </main>
  )
}

createRoot(document.getElementById('root')!).render(
  <ConfigProvider
    locale={zhCN}
    theme={{
      token: {
        colorPrimary: '#6752dc',
        borderRadius: 10,
        colorText: '#22243a',
        colorBorder: '#dedfea',
        controlHeight: 38,
        fontFamily: 'inherit',
      },
    }}
  >
    <AntApp message={{ maxCount: 1 }}>
      <QueryClientProvider client={cache}>
        <Suspense
          fallback={
            <div className="center">
              <Spin />
            </div>
          }
        >
          <Root />
        </Suspense>
      </QueryClientProvider>
    </AntApp>
  </ConfigProvider>,
)
