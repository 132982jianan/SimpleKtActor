import { defineStore } from 'pinia'
import { ref } from 'vue'
import { proto } from '../proto/game_proto'
import { decodeView, type ProtoView } from '../net/protoView'
import { errorCodeText } from '../net/errorText'
import { useGameStore } from './gameStore'

export interface BallRenderEntity {
  entityId: string
  type: number
  ownerId: string
  ownerName: string
  colorIndex: number
  isBot: boolean
  // 渲染插值坐标与半径
  renderX: number
  renderY: number
  renderRadius: number
  // 服务端权威坐标、速度与半径
  serverX: number
  serverY: number
  vx: number
  vy: number
  serverRadius: number
  mass: number
  shielded: boolean
  lastUpdateMs: number
  spinSeed: number
}

export interface BallVisualParticle {
  x: number
  y: number
  vx: number
  vy: number
  radius: number
  color: string
  ageMs: number
  durationMs: number
}

export interface BallFloatPopup {
  x: number
  y: number
  text: string
  color: string
  ageMs: number
  durationMs: number
}

export const useBallStore = defineStore('ball', () => {
  const gameStore = useGameStore()

  // ==================== 场次与匹配状态 ====================
  const tiers = ref<ProtoView<proto.IBallTierInfo>[]>([])
  const tiersLoading = ref(false)
  const freeRewardUsedToday = ref(0)
  const freeRewardDailyLimit = ref(5)
  const pendingBallBoostMass = ref(0)
  const boostVoucherCount = ref(0)

  const matching = ref(false)
  const matchingTierId = ref(0)
  const matchingTierName = ref('')
  const matchingQueueCount = ref(0)
  const matchingWaitRemainSec = ref(0)

  // ==================== 房内实时 HUD 状态 ====================
  const roomId = ref('')
  const tierId = ref(0)
  const tierName = ref('')
  const mapSize = ref(4000)
  const remainSec = ref(180)
  const myPlayerId = ref('')
  const isDead = ref(false)
  const respawnEndClientMs = ref(0)
  const killerName = ref('')
  const myRank = ref(1)
  const myTotalMass = ref(20)
  const myKillCount = ref(0)
  const myCellCount = ref(1)
  const totalPlayers = ref(30)
  const topRanks = ref<ProtoView<proto.IBallRankEntry>[]>([])
  const leaderDot = ref<{ x: number; y: number } | null>(null)
  const virusDots = ref<Array<{ x: number; y: number }>>([])
  const lastSplitClientMs = ref(0)
  const lastEjectClientMs = ref(0)

  const roomChats = ref<ProtoView<proto.IChatMessage>[]>([])
  const gameOverData = ref<ProtoView<proto.IBallGameOverPush> | null>(null)

  // 非响应式高频渲染实体池（60fps Canvas 直接读取，零 Vue Proxy 开销）
  const entityMap = new Map<string, BallRenderEntity>()
  const particles: BallVisualParticle[] = []
  const popups: BallFloatPopup[] = []

  let lastMoveSentAt = 0
  let lastDirX = 0
  let lastDirY = 0
  let lastSpeedRatio = -1

  function requestTierList() {
    tiersLoading.value = true
    gameStore.sendProto(proto.MsgId.MsgBallTierListReq, proto.BallTierListReq.encode({}).finish())
  }

  function startMatch(targetTierId: number, useBoostVoucher: boolean) {
    const tier = tiers.value.find((t) => t.tierId === targetTierId)
    matchingTierName.value = tier?.tierName ?? `场次 ${targetTierId}`
    gameStore.sendProto(
      proto.MsgId.MsgBallMatchStartReq,
      proto.BallMatchStartReq.encode({ tierId: targetTierId, useBoostVoucher }).finish(),
    )
  }

  function cancelMatch() {
    gameStore.sendProto(proto.MsgId.MsgBallMatchCancelReq, proto.BallMatchCancelReq.encode({}).finish())
  }

  function sendMoveDir(dirX: number, dirY: number, speedRatio: number) {
    if (!roomId.value || gameOverData.value) return
    const now = performance.now()
    const changed =
      Math.abs(dirX - lastDirX) > 0.03 ||
      Math.abs(dirY - lastDirY) > 0.03 ||
      Math.abs(speedRatio - lastSpeedRatio) > 0.06
    if (!changed && now - lastMoveSentAt < 250) return
    if (now - lastMoveSentAt < 48) return
    lastMoveSentAt = now
    lastDirX = dirX
    lastDirY = dirY
    lastSpeedRatio = speedRatio
    gameStore.sendProto(
      proto.MsgId.MsgBallMoveDirReq,
      proto.BallMoveDirReq.encode({
        roomId: roomId.value as never,
        dirX,
        dirY,
        speedRatio,
      }).finish(),
    )
  }

  function sendSplit() {
    if (!roomId.value || isDead.value || gameOverData.value) return
    lastSplitClientMs.value = performance.now()
    gameStore.sendProto(
      proto.MsgId.MsgBallSplitReq,
      proto.BallSplitReq.encode({ roomId: roomId.value as never }).finish(),
    )
  }

  function sendEject() {
    if (!roomId.value || isDead.value || gameOverData.value) return
    lastEjectClientMs.value = performance.now()
    gameStore.sendProto(
      proto.MsgId.MsgBallEjectReq,
      proto.BallEjectReq.encode({ roomId: roomId.value as never }).finish(),
    )
  }

  function leaveRoom() {
    if (!roomId.value) {
      exitToLobby()
      return
    }
    gameStore.sendProto(
      proto.MsgId.MsgBallLeaveRoomReq,
      proto.BallLeaveRoomReq.encode({ roomId: roomId.value as never }).finish(),
    )
  }

  function requestRoomChatHistory() {
    gameStore.sendProto(
      proto.MsgId.MsgChatHistoryReq,
      proto.ChatHistoryReq.encode({ channel: proto.ChatChannel.ChatRoom }).finish(),
    )
  }

  function sendRoomChat(content: string) {
    const trimmed = content.trim()
    if (!trimmed) return
    gameStore.sendProto(
      proto.MsgId.MsgChatSendReq,
      proto.ChatSendReq.encode({ channel: proto.ChatChannel.ChatRoom, content: trimmed }).finish(),
    )
  }

  function exitToLobby() {
    entityMap.clear()
    particles.length = 0
    popups.length = 0
    roomId.value = ''
    gameOverData.value = null
    isDead.value = false
    roomChats.value = []
    gameStore.activeGameType = proto.GameType.GameUnknown
    gameStore.stage = 'lobby'
  }

  function resetAll() {
    matching.value = false
    matchingTierId.value = 0
    matchingQueueCount.value = 0
    matchingWaitRemainSec.value = 0
    entityMap.clear()
    particles.length = 0
    popups.length = 0
    roomId.value = ''
    gameOverData.value = null
    isDead.value = false
    roomChats.value = []
  }

  function upsertEntityFromView(v: ProtoView<proto.IBallEntityView>, nowPerf: number) {
    const id = String(v.entityId ?? '')
    if (!id) return
    const existing = entityMap.get(id)
    const x = v.x ?? 0
    const y = v.y ?? 0
    const radius = v.radius ?? 10
    if (existing) {
      existing.serverX = x
      existing.serverY = y
      existing.vx = v.vx ?? 0
      existing.vy = v.vy ?? 0
      existing.serverRadius = radius
      existing.mass = v.mass ?? 1
      existing.shielded = !!v.shielded
      existing.lastUpdateMs = nowPerf
    } else {
      entityMap.set(id, {
        entityId: id,
        type: v.type ?? 0,
        ownerId: String(v.ownerId ?? '0'),
        ownerName: v.ownerName ?? '',
        colorIndex: v.colorIndex ?? 0,
        isBot: !!v.isBot,
        renderX: x,
        renderY: y,
        renderRadius: radius,
        serverX: x,
        serverY: y,
        vx: v.vx ?? 0,
        vy: v.vy ?? 0,
        serverRadius: radius,
        mass: v.mass ?? 1,
        shielded: !!v.shielded,
        lastUpdateMs: nowPerf,
        spinSeed: (Number(id) % 360) * 0.01745,
      })
    }
  }

  function refreshMyCellStats() {
    const selfId = myPlayerId.value || gameStore.myPlayerId
    if (!selfId) return
    let count = 0
    let mass = 0
    for (const ent of entityMap.values()) {
      if (ent.type === proto.BallEntityType.BallEntityCell && ent.ownerId === selfId) {
        count++
        mass += ent.mass
      }
    }
    myCellCount.value = count
    if (count > 0) {
      myTotalMass.value = mass
      isDead.value = false
    }
  }

  function spawnEatFx(ev: ProtoView<proto.IBallEatEvent>) {
    const x = ev.x ?? 0
    const y = ev.y ?? 0
    const eventType = ev.eventType ?? 1
    const color = eventType === 2 ? '#4ade80' : eventType === 3 ? '#22d3ee' : '#fbbf24'
    const count = eventType === 2 ? 18 : 10
    for (let i = 0; i < count; i++) {
      const ang = (Math.PI * 2 * i) / count + Math.random() * 0.4
      const spd = 90 + Math.random() * 190
      particles.push({
        x,
        y,
        vx: Math.cos(ang) * spd,
        vy: Math.sin(ang) * spd,
        radius: 3 + Math.random() * 4,
        color,
        ageMs: 0,
        durationMs: 420 + Math.random() * 200,
      })
    }
    const gained = ev.gainedMass ?? 0
    if (gained > 0) {
      popups.push({
        x,
        y: y - 18,
        text: eventType === 2 ? `💥 炸刺 +${gained}` : `+${gained}`,
        color,
        ageMs: 0,
        durationMs: 850,
      })
    }
  }

  gameStore.registerResetListener(resetAll)

  gameStore.registerMessageListener((msgId, body) => {
    switch (msgId) {
      case proto.MsgId.MsgBallTierListResp: {
        tiersLoading.value = false
        const resp = decodeView(proto.BallTierListResp, body)
        if (resp.code !== proto.ErrorCode.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          return
        }
        tiers.value = resp.tiers ?? []
        freeRewardUsedToday.value = resp.freeRewardUsedToday ?? 0
        freeRewardDailyLimit.value = resp.freeRewardDailyLimit ?? 5
        pendingBallBoostMass.value = resp.pendingBallBoostMass ?? 0
        boostVoucherCount.value = Number(resp.boostVoucherCount ?? 0)
        break
      }
      case proto.MsgId.MsgBallMatchStartResp: {
        const resp = decodeView(proto.BallMatchStartResp, body)
        if (resp.code !== proto.ErrorCode.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          return
        }
        matching.value = true
        matchingTierId.value = resp.tierId ?? 0
        matchingQueueCount.value = resp.queueCount ?? 1
        matchingWaitRemainSec.value = resp.waitRemainSec ?? 4
        gameStore.showToast('已加入球球大作战匹配，即将开战！')
        break
      }
      case proto.MsgId.MsgBallMatchCancelResp: {
        const resp = decodeView(proto.BallMatchCancelResp, body)
        if (resp.code !== proto.ErrorCode.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          return
        }
        matching.value = false
        matchingTierId.value = 0
        const refunded = Number(resp.refundedBeans ?? 0)
        gameStore.showToast(refunded > 0 ? `已取消匹配，退还 ${refunded} 欢乐豆` : '已取消球球匹配')
        break
      }
      case proto.MsgId.MsgBallMatchSuccessPush: {
        const push = decodeView(proto.BallMatchSuccessPush, body)
        const nextRoomId = String(push.roomId ?? '')
        const sameRoomAlreadyLoaded = nextRoomId !== '' && roomId.value === nextRoomId && entityMap.size > 0
        matching.value = false
        roomId.value = nextRoomId
        tierId.value = push.tierId ?? 1
        tierName.value = push.tierName ?? '球球大作战'
        mapSize.value = push.mapSize ?? 4000
        remainSec.value = push.roundDurationSec ?? 180
        myPlayerId.value = gameStore.myPlayerId
        gameOverData.value = null
        if (!sameRoomAlreadyLoaded) {
          isDead.value = false
          entityMap.clear()
          particles.length = 0
          popups.length = 0
          roomChats.value = []
        }
        gameStore.activeGameType = proto.GameType.GameBall
        gameStore.stage = 'room'
        requestRoomChatHistory()
        break
      }
      case proto.MsgId.MsgBallRoomSnapshotPush: {
        const snap = decodeView(proto.BallRoomSnapshotPush, body)
        const nowPerf = performance.now()
        matching.value = false
        roomId.value = String(snap.roomId ?? '')
        tierId.value = snap.tierId ?? 1
        tierName.value = snap.tierName ?? '球球大作战'
        mapSize.value = snap.mapSize ?? 4000
        remainSec.value = snap.remainSec ?? 180
        myPlayerId.value = String(snap.myPlayerId ?? gameStore.myPlayerId)
        isDead.value = !!snap.isDead
        respawnEndClientMs.value = snap.isDead ? performance.now() + (snap.respawnRemainMs ?? 3000) : 0
        myKillCount.value = snap.myKillCount ?? 0
        myRank.value = snap.myRank ?? 1
        totalPlayers.value = snap.totalPlayers ?? 30
        topRanks.value = snap.topRanks ?? []
        virusDots.value = (snap.virusDots ?? []).map((d) => ({ x: d.x ?? 0, y: d.y ?? 0 }))
        gameOverData.value = null

        entityMap.clear()
        for (const ent of snap.entities ?? []) {
          upsertEntityFromView(ent, nowPerf)
        }
        refreshMyCellStats()
        gameStore.activeGameType = proto.GameType.GameBall
        gameStore.stage = 'room'
        break
      }
      case proto.MsgId.MsgBallAoiSyncPush: {
        const sync = decodeView(proto.BallAoiSyncPush, body)
        if (String(sync.roomId ?? '') !== roomId.value) return
        const nowPerf = performance.now()
        remainSec.value = sync.remainSec ?? remainSec.value

        for (const leaveId of sync.leaveEntityIds ?? []) {
          entityMap.delete(String(leaveId))
        }
        for (const enter of sync.enterEntities ?? []) {
          upsertEntityFromView(enter, nowPerf)
        }
        for (const delta of sync.updateCells ?? []) {
          const ent = entityMap.get(String(delta.entityId ?? ''))
          if (ent) {
            ent.serverX = delta.x ?? ent.serverX
            ent.serverY = delta.y ?? ent.serverY
            ent.vx = delta.vx ?? 0
            ent.vy = delta.vy ?? 0
            ent.serverRadius = delta.radius ?? ent.serverRadius
            ent.mass = delta.mass ?? ent.mass
            ent.shielded = !!delta.shielded
            ent.lastUpdateMs = nowPerf
          }
        }
        for (const ev of sync.eatEvents ?? []) {
          spawnEatFx(ev)
        }
        refreshMyCellStats()
        break
      }
      case proto.MsgId.MsgBallRankSyncPush: {
        const push = decodeView(proto.BallRankSyncPush, body)
        if (String(push.roomId ?? '') !== roomId.value) return
        remainSec.value = push.remainSec ?? remainSec.value
        topRanks.value = push.topRanks ?? []
        myRank.value = push.myRank ?? myRank.value
        myTotalMass.value = push.myTotalMass ?? myTotalMass.value
        myKillCount.value = push.myKillCount ?? myKillCount.value
        totalPlayers.value = push.totalPlayers ?? totalPlayers.value
        leaderDot.value = push.leaderDot ? { x: push.leaderDot.x ?? 0, y: push.leaderDot.y ?? 0 } : null
        virusDots.value = (push.virusDots ?? []).map((d) => ({ x: d.x ?? 0, y: d.y ?? 0 }))
        break
      }
      case proto.MsgId.MsgBallPlayerDeadPush: {
        const push = decodeView(proto.BallPlayerDeadPush, body)
        if (String(push.roomId ?? '') !== roomId.value) return
        isDead.value = true
        killerName.value = push.killerName || '神秘巨球'
        respawnEndClientMs.value = performance.now() + (push.respawnDelayMs ?? 3000)
        myCellCount.value = 0
        break
      }
      case proto.MsgId.MsgBallGameOverPush: {
        const push = decodeView(proto.BallGameOverPush, body)
        gameOverData.value = push
        break
      }
      case proto.MsgId.MsgBallSplitResp: {
        const resp = decodeView(proto.BallSplitResp, body)
        if (resp.code !== proto.ErrorCode.ErrOk && resp.code !== proto.ErrorCode.BallSplitCooldown) {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }
      case proto.MsgId.MsgBallEjectResp: {
        const resp = decodeView(proto.BallEjectResp, body)
        if (resp.code !== proto.ErrorCode.ErrOk && resp.code !== proto.ErrorCode.BallEjectCooldown) {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }
      case proto.MsgId.MsgBallLeaveRoomResp: {
        exitToLobby()
        break
      }
      case proto.MsgId.MsgChatHistoryResp: {
        if (gameStore.activeGameType !== proto.GameType.GameBall) return
        const resp = decodeView(proto.ChatHistoryResp, body)
        if (resp.code === proto.ErrorCode.ErrOk && resp.channel === proto.ChatChannel.ChatRoom) {
          roomChats.value = resp.messages ?? []
        }
        break
      }
      case proto.MsgId.MsgChatMessagePush: {
        if (gameStore.activeGameType !== proto.GameType.GameBall) return
        const push = decodeView(proto.ChatMessagePush, body)
        if (push.message && push.message.channel === proto.ChatChannel.ChatRoom) {
          roomChats.value.push(push.message)
          if (roomChats.value.length > 50) {
            roomChats.value.shift()
          }
        }
        break
      }
    }
  })

  return {
    tiers,
    tiersLoading,
    freeRewardUsedToday,
    freeRewardDailyLimit,
    pendingBallBoostMass,
    boostVoucherCount,
    matching,
    matchingTierId,
    matchingTierName,
    matchingQueueCount,
    matchingWaitRemainSec,
    roomId,
    tierId,
    tierName,
    mapSize,
    remainSec,
    myPlayerId,
    isDead,
    respawnEndClientMs,
    killerName,
    myRank,
    myTotalMass,
    myKillCount,
    myCellCount,
    totalPlayers,
    topRanks,
    leaderDot,
    virusDots,
    lastSplitClientMs,
    lastEjectClientMs,
    roomChats,
    gameOverData,
    entityMap,
    particles,
    popups,
    requestTierList,
    startMatch,
    cancelMatch,
    sendMoveDir,
    sendSplit,
    sendEject,
    leaveRoom,
    requestRoomChatHistory,
    sendRoomChat,
    exitToLobby,
  }
})
