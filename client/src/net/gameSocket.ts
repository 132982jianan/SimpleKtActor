import { proto } from '../proto/game_proto'
import { CryptClientCodec } from './cryptClientCodec'

export type MsgListener = (msgId: number, body: Uint8Array) => void

/**
 * 游戏 WebSocket 长连接客户端：
 * - 自动执行 RSA/AES 握手
 * - 自动每 10 秒发送 MsgHeartBeatReq 心跳保活
 * - 统一收发静态导出的 proto.ClientMsg
 */
export class GameSocket {
  private ws: WebSocket | null = null
  private codec: CryptClientCodec | null = null
  private heartbeatTimer: number | null = null
  private listeners: Set<MsgListener> = new Set()
  private closeListeners: Set<(reason: string) => void> = new Set()

  public onMessage(listener: MsgListener): () => void {
    this.listeners.add(listener)
    return () => {
      this.listeners.delete(listener)
    }
  }

  public onClose(listener: (reason: string) => void): () => void {
    this.closeListeners.add(listener)
    return () => {
      this.closeListeners.delete(listener)
    }
  }

  public connect(wsUrl: string): Promise<void> {
    this.disconnect()

    return new Promise((resolve, reject) => {
      let settled = false
      const codec = new CryptClientCodec()
      this.codec = codec

      const ws = new WebSocket(wsUrl)
      ws.binaryType = 'arraybuffer'
      this.ws = ws

      ws.onopen = () => {
        try {
          const handshakeFrame = codec.createHandshakeFrame()
          ws.send(handshakeFrame)
        } catch (err) {
          if (!settled) {
            settled = true
            reject(err)
          }
          ws.close()
        }
      }

      ws.onmessage = (event: MessageEvent) => {
        if (!(event.data instanceof ArrayBuffer)) {
          return
        }
        try {
          const chunk = new Uint8Array(event.data)
          const { handshakeJustFinished, payloads } = codec.feedChunk(chunk)
          if (handshakeJustFinished && !settled) {
            settled = true
            this.startHeartbeat()
            resolve()
          }
          for (const rawClientMsg of payloads) {
            const clientMsg = proto.ClientMsg.decode(rawClientMsg)
            const msgId = clientMsg.msgId ?? 0
            const body = clientMsg.body ?? new Uint8Array(0)
            for (const fn of this.listeners) {
              fn(msgId, body)
            }
          }
        } catch (err) {
          if (!settled) {
            settled = true
            reject(err)
          }
          ws.close()
        }
      }

      ws.onerror = () => {
        if (!settled) {
          settled = true
          reject(new Error(`WebSocket 连接失败: ${wsUrl}`))
        }
      }

      ws.onclose = (ev) => {
        this.stopHeartbeat()
        if (!settled) {
          settled = true
          reject(new Error(`WebSocket 在握手完成前关闭 (code=${ev.code})`))
        }
        for (const fn of this.closeListeners) {
          fn(ev.reason || `连接已断开 (code=${ev.code})`)
        }
      }
    })
  }

  public send(msgId: number, bodyBytes: Uint8Array = new Uint8Array(0)): void {
    if (!this.ws || this.ws.readyState !== WebSocket.OPEN || !this.codec?.isHandshakeDone()) {
      throw new Error('网络连接尚未就绪')
    }
    const packet = proto.ClientMsg.encode(
      proto.ClientMsg.create({
        msgId,
        body: bodyBytes,
      }),
    ).finish()
    const frame = this.codec.encodeFrame(packet)
    this.ws.send(frame)
  }

  public disconnect(): void {
    this.stopHeartbeat()
    if (this.ws) {
      const old = this.ws
      this.ws = null
      old.onopen = null
      old.onmessage = null
      old.onerror = null
      old.onclose = null
      if (old.readyState === WebSocket.OPEN || old.readyState === WebSocket.CONNECTING) {
        old.close()
      }
    }
    this.codec = null
  }

  private startHeartbeat(): void {
    this.stopHeartbeat()
    this.heartbeatTimer = window.setInterval(() => {
      if (this.ws && this.ws.readyState === WebSocket.OPEN && this.codec?.isHandshakeDone()) {
        const body = proto.HeartBeatReq.encode(
          proto.HeartBeatReq.create({ clientTime: Date.now() }),
        ).finish()
        this.send(proto.MsgId.MsgHeartBeatReq, body)
      }
    }, 10_000)
  }

  private stopHeartbeat(): void {
    if (this.heartbeatTimer !== null) {
      clearInterval(this.heartbeatTimer)
      this.heartbeatTimer = null
    }
  }
}
