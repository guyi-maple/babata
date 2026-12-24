// 在线表示平台已接收 HELLO，空列表也是有效的能力声明。
export function emptyCapabilityMessage(state: string, lastSeen: string) {
  if (state === 'ONLINE') return '设备已连接，当前没有可供 Agent 调用的工具。'
  return lastSeen ? '设备已离线，上次上报的能力列表为空。' : '客户端首次连接后将上报能力。'
}
