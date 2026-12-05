/**
 * Portal HTTP 入口客户端（GET /game 返回 JSON，不使用 Protobuf）。
 */
interface IGameAddressResponse {
  ip?: string
  port?: number
}

export async function fetchGameWsUrl(portalBaseUrl = ''): Promise<string> {
  const base = portalBaseUrl.trim().replace(/\/+$/, '')
  const url = base ? `${base}/game` : '/game'
  const response = await fetch(url, { method: 'GET' })
  if (!response.ok) {
    throw new Error(`请求 Portal 失败: HTTP ${response.status}`)
  }
  const { ip, port } = (await response.json()) as IGameAddressResponse
  if (!ip || !port) {
    throw new Error('集群尚未就绪（Portal 未返回可用 Game 节点，请确认 game/center/room 均已启动）')
  }
  // IPv6 字面地址在 URL 中需要方括号。
  const host = ip.includes(':') && !ip.startsWith('[') ? `[${ip}]` : ip
  return `ws://${host}:${port}/ws`
}
