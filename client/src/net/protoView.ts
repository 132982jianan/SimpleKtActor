import type Long from 'long'

// 只在界面边界将 64 位 ID 转成十进制字符串。资产、时间和枚举保留 protobufjs 的原类型。
const idFields = ['applicantId', 'replayId', 'fromPlayerId', 'guildId', 'leaderId', 'msgUid', 'opponentId', 'pendingDrawOfferBy', 'responderId', 'playerId', 'roomId', 'senderId', 'targetId', 'targetPlayerId', 'winnerPlayerId'] as const
const ids = new Set<string>(idFields)
type IdField = typeof idFields[number]

export type ProtoView<T> = T extends Long | Uint8Array ? T
  : T extends readonly (infer E)[] ? ProtoView<E>[]
  : T extends object ? { [K in keyof T]: K extends IdField ? string : ProtoView<T[K]> }
  : T

export function decodeView<T>(type: {
  decode(bytes: Uint8Array): T
  toObject(message: T, options: { defaults: boolean }): Record<string, unknown>
}, bytes: Uint8Array): ProtoView<T> {
  const data = type.toObject(type.decode(bytes), { defaults: true })
  function normalize(record: Record<string, unknown>): void {
    for (const [key, value] of Object.entries(record)) {
      if (ids.has(key)) {
        const id = String(value ?? 0)
        record[key] = id === '0' ? '' : id
      } else if (Array.isArray(value)) {
        for (const entry of value) {
          if (entry && typeof entry === 'object') normalize(entry)
        }
      } else if (value && typeof value === 'object' && Object.getPrototypeOf(value) === Object.prototype) {
        normalize(value as Record<string, unknown>)
      }
    }
  }
  normalize(data)
  return data as ProtoView<T>
}
