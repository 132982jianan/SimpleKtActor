import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { proto } from '../proto/game_proto'
import { decodeView, type ProtoView } from '../net/protoView'
import { errorCodeText } from '../net/errorText'
import { useGameStore } from './gameStore'
import {
  advanceBulletClient,
  clampSeatAngle,
  evaluateFishPose,
  getDefaultSeatAngle,
  getSeatAnchor,
  type FishPathLike,
} from '../utils/fishPathMath'
import { getFishCannon, getFishSpecies } from '../utils/fishArtCatalog'

export interface RenderFishEntity {
  fishId: string
  speciesId: number
  spawnMotionTimeMs: number
  durationMs: number
  path: FishPathLike
  maxHp: number
  hp: number
  rewardBeans: number
  hitFlash: number
  lastX: number
  lastY: number
}

export interface RenderBulletEntity {
  bulletId: string
  ownerPlayerId: string
  seat: number
  cannonLevel: number
  x: number
  y: number
  vx: number
  vy: number
  bouncesLeft: number
  spawnSceneTimeMs: number
}

export interface FloatingTextEffect {
  x: number
  y: number
  text: string
  color: string
  ageMs: number
  durationMs: number
  big: boolean
}

export interface FlyingCoinEffect {
  startX: number
  startY: number
  targetX: number
  targetY: number
  ageMs: number
  durationMs: number
}

export interface LightningArcEffect {
  originX: number
  originY: number
  targets: Array<{ x: number; y: number }>
  ageMs: number
  durationMs: number
}

export interface RingBurstEffect {
  x: number
  y: number
  maxRadius: number
  color: string
  ageMs: number
  durationMs: number
}

export const useFishStore = defineStore('fish', () => {
  const gameStore = useGameStore()

  // ==================== 场次、房间列表与弹药商店状态 ====================
  const tiers = ref<ProtoView<proto.IFishTierInfo>[]>([])
  const tiersLoading = ref(false)
  const roomsByTier = ref<Record<number, ProtoView<proto.IFishRoomBrief>[]>>({})
  const roomsLoadingTier = ref<number>(0)

  const shopPacks = ref<ProtoView<proto.IFishShopPackInfo>[]>([])
  const shopLoading = ref(false)
  const shopAvailableBullets = ref('0')
  const shopBeans = ref('0')

  // ==================== 房间与座位实时状态 ====================
  const roomId = ref('')
  const tierId = ref(0)
  const tierName = ref('')
  const minCannonLevel = ref(1)
  const maxCannonLevel = ref(2)
  const mySeat = ref(-1)
  const spectatorCount = ref(0)
  const maxSpectators = ref(10)
  const seats = ref<ProtoView<proto.IFishSeatInfo>[]>([])
  const tidePhase = ref(0)
  const tideStyle = ref(1)
  const freezeUntilSceneTimeMs = ref(0)
  const isFrozenNow = ref(false)
  const freezeRemainSec = ref(0)
  const bigKillBanner = ref('')
  const sessionSummary = ref<ProtoView<proto.IFishSessionSummaryPush> | null>(null)
  const autoFire = ref(false)

  // ==================== 非响应式高频 60fps 渲染容器 ====================
  const renderFishes = new Map<string, RenderFishEntity>()
  const renderBullets = new Map<string, RenderBulletEntity>()
  const floatingTexts: FloatingTextEffect[] = []
  const flyingCoins: FlyingCoinEffect[] = []
  const lightningArcs: LightningArcEffect[] = []
  const ringBursts: RingBurstEffect[] = []
  const seatRecoils: number[] = [0, 0, 0, 0]
  const seatLocalAimAngles: number[] = [
    getDefaultSeatAngle(0),
    getDefaultSeatAngle(1),
    getDefaultSeatAngle(2),
    getDefaultSeatAngle(3),
  ]

  // 双场景时钟客户端插值状态
  let clientSceneTimeMs = 0
  let clientMotionTimeMs = 0
  let targetSceneOffsetMs = 0
  let targetMotionOffsetMs = 0
  let lastLocalFirePerf = 0
  let bigKillTimer: number | null = null

  const mySeatInfo = computed(() => {
    if (mySeat.value < 0) return null
    return seats.value.find((s) => s.seat === mySeat.value) || null
  })

  const myCannonLevel = computed(() => mySeatInfo.value?.cannonLevel ?? minCannonLevel.value)

  const myDisplayBullets = computed(() => {
    if (mySeatInfo.value) {
      return String(mySeatInfo.value.bullets ?? '0')
    }
    return String(gameStore.player?.fishBullets ?? shopAvailableBullets.value ?? '0')
  })

  function ensureFourSeats(list: ProtoView<proto.IFishSeatInfo>[]): ProtoView<proto.IFishSeatInfo>[] {
    const map = new Map<number, ProtoView<proto.IFishSeatInfo>>()
    for (const item of list) {
      map.set(item.seat ?? 0, item)
    }
    const result: ProtoView<proto.IFishSeatInfo>[] = []
    for (let i = 0; i < 4; i++) {
      const existing = map.get(i)
      if (existing) {
        result.push(existing)
        if (existing.aimAngle) {
          seatLocalAimAngles[i] = Number(existing.aimAngle)
        }
      } else {
        result.push({
          seat: i,
          playerId: '0',
          nickname: '',
          cannonLevel: minCannonLevel.value,
          aimAngle: getDefaultSeatAngle(i),
          bullets: '0',
          beans: '0',
          online: false,
          disconnectExpireMs: '0',
        } as ProtoView<proto.IFishSeatInfo>)
      }
    }
    return result
  }

  function showBigKillBanner(text: string) {
    bigKillBanner.value = text
    if (bigKillTimer !== null) window.clearTimeout(bigKillTimer)
    bigKillTimer = window.setTimeout(() => {
      bigKillBanner.value = ''
      bigKillTimer = null
    }, 4500)
  }

  function resetRoomVisuals() {
    renderFishes.clear()
    renderBullets.clear()
    floatingTexts.length = 0
    flyingCoins.length = 0
    lightningArcs.length = 0
    ringBursts.length = 0
    seatRecoils.fill(0)
    clientSceneTimeMs = 0
    clientMotionTimeMs = 0
    targetSceneOffsetMs = 0
    targetMotionOffsetMs = 0
    freezeUntilSceneTimeMs.value = 0
    isFrozenNow.value = false
    freezeRemainSec.value = 0
    tidePhase.value = 0
    tideStyle.value = 1
    bigKillBanner.value = ''
    autoFire.value = false
  }

  function resetAll() {
    tiers.value = []
    roomsByTier.value = {}
    roomId.value = ''
    tierId.value = 0
    tierName.value = ''
    mySeat.value = -1
    spectatorCount.value = 0
    seats.value = []
    sessionSummary.value = null
    resetRoomVisuals()
  }

  // ==================== 60fps 渲染时钟与物理步进 ====================
  function stepClientSimulation(dtMs: number) {
    const safeDt = Math.max(0, Math.min(80, dtMs))
    const dtSec = safeDt / 1000

    // 平滑追赶服务端双时钟微调偏移
    if (Math.abs(targetSceneOffsetMs) > 0.5) {
      const pull = targetSceneOffsetMs * Math.min(1, safeDt / 120)
      clientSceneTimeMs += pull
      targetSceneOffsetMs -= pull
    }
    if (Math.abs(targetMotionOffsetMs) > 0.5) {
      const pull = targetMotionOffsetMs * Math.min(1, safeDt / 120)
      clientMotionTimeMs += pull
      targetMotionOffsetMs -= pull
    }

    const frozen = freezeUntilSceneTimeMs.value > clientSceneTimeMs
    clientSceneTimeMs += safeDt
    if (!frozen) {
      clientMotionTimeMs += safeDt
    }
    if (isFrozenNow.value !== frozen) {
      isFrozenNow.value = frozen
    }
    if (frozen) {
      freezeRemainSec.value = Math.max(1, Math.ceil((freezeUntilSceneTimeMs.value - clientSceneTimeMs) / 1000))
    } else if (freezeRemainSec.value !== 0) {
      freezeRemainSec.value = 0
    }

    // 炮台后坐力衰减
    for (let i = 0; i < 4; i++) {
      if (seatRecoils[i] > 0) {
        seatRecoils[i] = Math.max(0, seatRecoils[i] - dtSec * 6.5)
      }
    }

    // 更新鱼位置缓存与受击闪白衰减、清理过期游离鱼
    for (const [fishId, fish] of renderFishes.entries()) {
      const pose = evaluateFishPose(fish.path, fish.spawnMotionTimeMs, fish.durationMs, clientMotionTimeMs)
      fish.lastX = pose.x
      fish.lastY = pose.y
      if (fish.hitFlash > 0) {
        fish.hitFlash = Math.max(0, fish.hitFlash - dtSec * 7.5)
      }
      if (pose.progress >= 1.03) {
        renderFishes.delete(fishId)
      }
    }

    // 推进客户端预测子弹与碰壁反弹水花
    for (const [bulletId, bullet] of renderBullets.entries()) {
      const res = advanceBulletClient(bullet, dtSec, clientSceneTimeMs)
      if (res.bounced) {
        ringBursts.push({
          x: res.bounceX,
          y: res.bounceY,
          maxRadius: 24,
          color: '#7dd3fc',
          ageMs: 0,
          durationMs: 260,
        })
      }
      if (!res.alive) {
        renderBullets.delete(bulletId)
      }
    }

    // 步进粒子特效
    for (let i = floatingTexts.length - 1; i >= 0; i--) {
      floatingTexts[i].ageMs += safeDt
      if (floatingTexts[i].ageMs >= floatingTexts[i].durationMs) {
        floatingTexts.splice(i, 1)
      }
    }
    for (let i = flyingCoins.length - 1; i >= 0; i--) {
      flyingCoins[i].ageMs += safeDt
      if (flyingCoins[i].ageMs >= flyingCoins[i].durationMs) {
        flyingCoins.splice(i, 1)
      }
    }
    for (let i = lightningArcs.length - 1; i >= 0; i--) {
      lightningArcs[i].ageMs += safeDt
      if (lightningArcs[i].ageMs >= lightningArcs[i].durationMs) {
        lightningArcs.splice(i, 1)
      }
    }
    for (let i = ringBursts.length - 1; i >= 0; i--) {
      ringBursts[i].ageMs += safeDt
      if (ringBursts[i].ageMs >= ringBursts[i].durationMs) {
        ringBursts.splice(i, 1)
      }
    }
  }

  function getClockState() {
    return {
      sceneTimeMs: clientSceneTimeMs,
      motionTimeMs: clientMotionTimeMs,
      freezeUntilSceneTimeMs: freezeUntilSceneTimeMs.value,
      isFrozen: freezeUntilSceneTimeMs.value > clientSceneTimeMs,
    }
  }

  function syncServerClock(serverScene: number, serverMotion: number, serverFreeze: number, forceSnap: boolean) {
    freezeUntilSceneTimeMs.value = serverFreeze
    if (forceSnap || clientSceneTimeMs === 0) {
      clientSceneTimeMs = serverScene
      clientMotionTimeMs = serverMotion
      targetSceneOffsetMs = 0
      targetMotionOffsetMs = 0
      return
    }
    const sceneDiff = serverScene - clientSceneTimeMs
    if (Math.abs(sceneDiff) > 150) {
      clientSceneTimeMs = serverScene
      targetSceneOffsetMs = 0
    } else if (Math.abs(sceneDiff) >= 20) {
      targetSceneOffsetMs = sceneDiff
    }
    const motionDiff = serverMotion - clientMotionTimeMs
    if (Math.abs(motionDiff) > 150) {
      clientMotionTimeMs = serverMotion
      targetMotionOffsetMs = 0
    } else if (Math.abs(motionDiff) >= 20) {
      targetMotionOffsetMs = motionDiff
    }
  }

  function ingestFishList(fishes: ProtoView<proto.IFishEntityInfo>[]) {
    for (const item of fishes) {
      const id = String(item.fishId || '')
      if (!id) continue
      const spawnMotion = Number(item.spawnMotionTimeMs || 0)
      const duration = Number(item.durationMs || 10000)
      const pose = evaluateFishPose(item.path, spawnMotion, duration, clientMotionTimeMs)
      renderFishes.set(id, {
        fishId: id,
        speciesId: item.speciesId || 101,
        spawnMotionTimeMs: spawnMotion,
        durationMs: duration,
        path: item.path || { pathType: proto.FishPathType.FishPathLinear, points: [], params: [] },
        maxHp: item.maxHp || 1,
        hp: item.hp || 1,
        rewardBeans: Number(item.rewardBeans || 1),
        hitFlash: 0,
        lastX: pose.x,
        lastY: pose.y,
      })
    }
  }

  // ==================== 客户端上行操作 ====================
  function requestTierList() {
    tiersLoading.value = true
    gameStore.sendProto(proto.MsgId.MsgFishTierListReq)
  }

  function requestRoomList(targetTierId: number) {
    roomsLoadingTier.value = targetTierId
    const body = proto.FishRoomListReq.encode(
      proto.FishRoomListReq.fromObject({ tierId: targetTierId }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgFishRoomListReq, body)
  }

  function joinRoom(targetTierId: number, targetRoomId = '0') {
    const body = proto.FishJoinRoomReq.encode(
      proto.FishJoinRoomReq.fromObject({ tierId: targetTierId, roomId: targetRoomId }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgFishJoinRoomReq, body)
  }

  function leaveRoom() {
    autoFire.value = false
    gameStore.sendProto(proto.MsgId.MsgFishLeaveRoomReq)
  }

  function sitDown(seat = -1) {
    const body = proto.FishSitDownReq.encode(
      proto.FishSitDownReq.fromObject({ seat }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgFishSitDownReq, body)
  }

  function standUp() {
    autoFire.value = false
    gameStore.sendProto(proto.MsgId.MsgFishStandUpReq)
  }

  function switchCannon(cannonLevel: number) {
    const body = proto.FishSwitchCannonReq.encode(
      proto.FishSwitchCannonReq.fromObject({ cannonLevel }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgFishSwitchCannonReq, body)
  }

  function setLocalAimAngle(seat: number, angleRad: number) {
    if (seat >= 0 && seat < 4) {
      seatLocalAimAngles[seat] = clampSeatAngle(seat, angleRad)
    }
  }

  function fireAtAngle(angleRad: number, cannonLevel?: number): boolean {
    if (mySeat.value < 0) return false
    const level = cannonLevel ?? myCannonLevel.value
    const cannon = getFishCannon(level)
    const cooldown = cannon?.fireCooldownMs ?? 200
    const now = performance.now()
    if (now - lastLocalFirePerf < cooldown - 12) {
      return false
    }
    const seatObj = mySeatInfo.value
    if (seatObj && Number(seatObj.bullets || 0) < (cannon?.bulletCost ?? 1)) {
      return false
    }
    lastLocalFirePerf = now
    const clamped = clampSeatAngle(mySeat.value, angleRad)
    seatLocalAimAngles[mySeat.value] = clamped
    seatRecoils[mySeat.value] = 1
    const body = proto.FishFireReq.encode(
      proto.FishFireReq.fromObject({ angle: clamped, cannonLevel: level }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgFishFireReq, body)
    return true
  }

  function requestShopList() {
    shopLoading.value = true
    gameStore.sendProto(proto.MsgId.MsgFishShopListReq)
  }

  function buyBullet(packId: number) {
    const body = proto.FishBuyBulletReq.encode(
      proto.FishBuyBulletReq.fromObject({ packId }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgFishBuyBulletReq, body)
  }

  function clearSessionSummary() {
    sessionSummary.value = null
  }

  // ==================== 服务端下行消息分发 ====================
  function handleIncoming(msgId: number, body: Uint8Array) {
    const M = proto.MsgId
    const E = proto.ErrorCode

    switch (msgId) {
      case M.MsgFishTierListResp: {
        const resp = decodeView(proto.FishTierListResp, body)
        tiersLoading.value = false
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          break
        }
        tiers.value = resp.tiers || []
        shopAvailableBullets.value = String(resp.fishBullets ?? '0')
        shopBeans.value = String(resp.beans ?? '0')
        break
      }

      case M.MsgFishRoomListResp: {
        const resp = decodeView(proto.FishRoomListResp, body)
        roomsLoadingTier.value = 0
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          break
        }
        roomsByTier.value = {
          ...roomsByTier.value,
          [resp.tierId || 0]: resp.rooms || [],
        }
        break
      }

      case M.MsgFishJoinRoomResp: {
        const resp = decodeView(proto.FishJoinRoomResp, body)
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          break
        }
        roomId.value = String(resp.roomId || '')
        tierId.value = resp.tierId || 0
        gameStore.activeGameType = proto.GameType.GameFishing
        gameStore.stage = 'room'
        break
      }

      case M.MsgFishLeaveRoomResp: {
        const resp = decodeView(proto.FishLeaveRoomResp, body)
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          break
        }
        roomId.value = ''
        mySeat.value = -1
        seats.value = []
        resetRoomVisuals()
        gameStore.activeGameType = proto.GameType.GameUnknown
        gameStore.roomChats = []
        gameStore.stage = 'lobby'
        break
      }

      case M.MsgFishSitDownResp: {
        const resp = decodeView(proto.FishSitDownResp, body)
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          break
        }
        mySeat.value = resp.seat ?? -1
        gameStore.showToast(`已入座 ${mySeat.value + 1} 号炮台，点击海域即可开火！`)
        break
      }

      case M.MsgFishStandUpResp: {
        const resp = decodeView(proto.FishStandUpResp, body)
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          break
        }
        mySeat.value = -1
        autoFire.value = false
        gameStore.showToast('已离座转为观战，剩余子弹已安全归还主档')
        break
      }

      case M.MsgFishSwitchCannonResp: {
        const resp = decodeView(proto.FishSwitchCannonResp, body)
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgFishFireResp: {
        const resp = decodeView(proto.FishFireResp, body)
        if (resp.code !== E.ErrOk) {
          if (resp.code === E.FishBulletNotEnough) {
            autoFire.value = false
            gameStore.showToast('子弹不足，点击“买弹”随时补充！', true)
          } else if (resp.code !== E.FishFireTooFast) {
            gameStore.showToast(errorCodeText(resp.code), true)
          }
        }
        break
      }

      case M.MsgFishShopListResp: {
        const resp = decodeView(proto.FishShopListResp, body)
        shopLoading.value = false
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          break
        }
        shopPacks.value = resp.packs || []
        shopAvailableBullets.value = String(resp.fishBullets ?? '0')
        shopBeans.value = String(resp.beans ?? '0')
        break
      }

      case M.MsgFishBuyBulletResp: {
        const resp = decodeView(proto.FishBuyBulletResp, body)
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          break
        }
        shopAvailableBullets.value = String(resp.totalBullets ?? '0')
        shopBeans.value = String(resp.remainBeans ?? '0')
        gameStore.showToast(
          resp.creditedToSeat
            ? `已购入 ${resp.addedBullets} 发子弹并直充炮台！`
            : `已购入 ${resp.addedBullets} 发子弹存入弹药库！`,
        )
        break
      }

      case M.MsgFishRoomSnapshotPush: {
        const snap = decodeView(proto.FishRoomSnapshotPush, body)
        resetRoomVisuals()
        roomId.value = String(snap.roomId || '')
        tierId.value = snap.tierId || 0
        tierName.value = snap.tierName || ''
        minCannonLevel.value = snap.minCannonLevel || 1
        maxCannonLevel.value = snap.maxCannonLevel || 2
        mySeat.value = snap.mySeat ?? -1
        spectatorCount.value = snap.spectatorCount ?? 0
        maxSpectators.value = snap.maxSpectators ?? 10
        tidePhase.value = snap.tidePhase ?? 0
        tideStyle.value = snap.tideStyle ?? 1
        seats.value = ensureFourSeats(snap.seats || [])

        syncServerClock(
          Number(snap.sceneTimeMs || 0),
          Number(snap.motionTimeMs || 0),
          Number(snap.freezeUntilSceneTimeMs || 0),
          true,
        )
        ingestFishList(snap.fishes || [])
        for (const b of snap.bullets || []) {
          const bid = String(b.bulletId || '')
          if (!bid) continue
          renderBullets.set(bid, {
            bulletId: bid,
            ownerPlayerId: String(b.ownerPlayerId || '0'),
            seat: b.seat ?? 0,
            cannonLevel: b.cannonLevel ?? 1,
            x: Number(b.x || 0),
            y: Number(b.y || 0),
            vx: Number(b.vx || 0),
            vy: Number(b.vy || 0),
            bouncesLeft: b.bouncesLeft ?? 0,
            spawnSceneTimeMs: Number(b.spawnSceneTimeMs || 0),
          })
        }
        gameStore.roomChats = snap.recentChats || []
        gameStore.activeGameType = proto.GameType.GameFishing
        gameStore.stage = 'room'
        break
      }

      case M.MsgFishSeatUpdatePush: {
        const push = decodeView(proto.FishSeatUpdatePush, body)
        const updatedSeat = push.seat
        if (!updatedSeat) break
        const idx = updatedSeat.seat ?? 0
        seats.value = seats.value.map((s) => (s.seat === idx ? updatedSeat : s))
        if (updatedSeat.aimAngle) {
          seatLocalAimAngles[idx] = Number(updatedSeat.aimAngle)
        }
        const myId = gameStore.myPlayerId
        if (String(push.affectedPlayerId || '') === myId) {
          if (String(updatedSeat.playerId || '0') === myId) {
            mySeat.value = idx
          } else if (mySeat.value === idx) {
            mySeat.value = -1
            autoFire.value = false
          }
          if (push.reason === proto.FishSeatChangeReason.FishSeatAfkKick) {
            gameStore.showToast('长时间未开火，已为您自动起立转为观战并归还子弹', true)
          }
        }
        break
      }

      case M.MsgFishSpectatorCountPush: {
        const push = decodeView(proto.FishSpectatorCountPush, body)
        spectatorCount.value = push.spectatorCount ?? 0
        maxSpectators.value = push.maxSpectators ?? 10
        break
      }

      case M.MsgFishSpawnBatchPush: {
        const push = decodeView(proto.FishSpawnBatchPush, body)
        ingestFishList(push.fishes || [])
        break
      }

      case M.MsgFishFirePush: {
        const push = decodeView(proto.FishFirePush, body)
        const b = push.bullet
        if (!b) break
        const bid = String(b.bulletId || '')
        const seatIdx = b.seat ?? 0
        if (bid) {
          renderBullets.set(bid, {
            bulletId: bid,
            ownerPlayerId: String(b.ownerPlayerId || '0'),
            seat: seatIdx,
            cannonLevel: b.cannonLevel ?? 1,
            x: Number(b.x || 0),
            y: Number(b.y || 0),
            vx: Number(b.vx || 0),
            vy: Number(b.vy || 0),
            bouncesLeft: b.bouncesLeft ?? 0,
            spawnSceneTimeMs: Number(b.spawnSceneTimeMs || 0),
          })
        }
        if (seatIdx >= 0 && seatIdx < 4) {
          if (seatIdx !== mySeat.value && push.aimAngle) {
            seatLocalAimAngles[seatIdx] = Number(push.aimAngle)
          }
          seatRecoils[seatIdx] = 1
        }
        seats.value = seats.value.map((s) =>
          s.seat === seatIdx
            ? { ...s, bullets: String(push.seatRemainBullets ?? s.bullets ?? '0'), aimAngle: push.aimAngle ?? s.aimAngle }
            : s,
        )
        break
      }

      case M.MsgFishHitBatchPush: {
        const push = decodeView(proto.FishHitBatchPush, body)
        for (const bid of push.removedBulletIds || []) {
          renderBullets.delete(String(bid))
        }
        for (const hit of push.hits || []) {
          const fid = String(hit.fishId || '')
          const fish = renderFishes.get(fid)
          if (fish) {
            fish.hp = Math.max(0, hit.remainHp ?? 0)
            fish.hitFlash = 1
          }
          ringBursts.push({
            x: Number(hit.hitX || 0),
            y: Number(hit.hitY || 0),
            maxRadius: 22,
            color: '#e0f2fe',
            ageMs: 0,
            durationMs: 240,
          })
        }
        break
      }

      case M.MsgFishKillPush: {
        const push = decodeView(proto.FishKillPush, body)
        const fid = String(push.fishId || '')
        renderFishes.delete(fid)

        const kx = Number(push.x || 640)
        const ky = Number(push.y || 360)
        const species = getFishSpecies(push.speciesId || 101)
        const isBig = !!push.broadcastKill || !!species?.isBoss

        ringBursts.push({
          x: kx,
          y: ky,
          maxRadius: isBig ? 95 : 46,
          color: isBig ? '#fde047' : '#5eead4',
          ageMs: 0,
          durationMs: isBig ? 650 : 380,
        })

        for (const reward of push.rewards || []) {
          const beans = Number(reward.beansGained || 0)
          if (beans <= 0) continue
          const isMe = String(reward.playerId || '') === gameStore.myPlayerId
          floatingTexts.push({
            x: kx + (Math.random() - 0.5) * 26,
            y: ky - 8,
            text: `+${beans} 豆`,
            color: isMe ? '#fde047' : '#a7f3d0',
            ageMs: 0,
            durationMs: isBig ? 1450 : 1050,
            big: isBig || isMe,
          })
          const rSeat = reward.seat ?? -1
          if (rSeat >= 0 && rSeat < 4) {
            const anchor = getSeatAnchor(rSeat)
            const coinCount = Math.min(8, Math.max(2, Math.ceil(Math.log2(beans + 1))))
            for (let c = 0; c < coinCount; c++) {
              flyingCoins.push({
                startX: kx + (Math.random() - 0.5) * 34,
                startY: ky + (Math.random() - 0.5) * 34,
                targetX: anchor.x,
                targetY: anchor.y,
                ageMs: -c * 45,
                durationMs: 760,
              })
            }
            seats.value = seats.value.map((s) =>
              s.seat === rSeat
                ? { ...s, beans: String(Number(s.beans || 0) + beans) }
                : s,
            )
          }
        }

        if (push.broadcastKill) {
          const fishName = species?.name || '深海大鱼'
          showBigKillBanner(`恭喜【${push.killerNickname || '渔夫'}】捕获 ${fishName}，总奖 ${push.totalRewardBeans} 豆！`)
        }
        break
      }

      case M.MsgFishSpecialEffectPush: {
        const push = decodeView(proto.FishSpecialEffectPush, body)
        const ox = Number(push.originX || 640)
        const oy = Number(push.originY || 360)

        if (push.effectType === proto.FishSpecialEffectType.FishSpecialLightning) {
          const targets = (push.damageEvents || []).map((ev) => ({
            x: Number(ev.hitX || ox),
            y: Number(ev.hitY || oy),
          }))
          if (targets.length > 0) {
            lightningArcs.push({
              originX: ox,
              originY: oy,
              targets,
              ageMs: 0,
              durationMs: 650,
            })
          }
          showBigKillBanner(`⚡ 闪电电鳗触发连锁电击，波及 ${targets.length} 条海鱼！`)
        } else if (push.effectType === proto.FishSpecialEffectType.FishSpecialFreeze) {
          freezeUntilSceneTimeMs.value = Number(push.freezeUntilSceneTimeMs || 0)
          isFrozenNow.value = true
          ringBursts.push({
            x: ox,
            y: oy,
            maxRadius: 340,
            color: '#7dd3fc',
            ageMs: 0,
            durationMs: 800,
          })
          showBigKillBanner('❄️ 冰冻水母生效！全场鱼群定身 5 秒！')
        } else if (push.effectType === proto.FishSpecialEffectType.FishSpecialBomb) {
          ringBursts.push({
            x: ox,
            y: oy,
            maxRadius: Number(push.radius || 240),
            color: '#fb7185',
            ageMs: 0,
            durationMs: 700,
          })
          showBigKillBanner(`💥 爆裂河豚引爆海底，波及 ${(push.targetFishIds || []).length} 条鱼！`)
        }

        for (const ev of push.damageEvents || []) {
          const fish = renderFishes.get(String(ev.fishId || ''))
          if (fish) {
            fish.hp = Math.max(0, ev.remainHp ?? 0)
            fish.hitFlash = 1
          }
        }
        break
      }

      case M.MsgFishTidePush: {
        const push = decodeView(proto.FishTidePush, body)
        tidePhase.value = push.tidePhase ?? 0
        tideStyle.value = push.tideStyle ?? 1
        if (tidePhase.value === 1) {
          showBigKillBanner('🌊 鱼潮来袭！清场准备迎接高收益编队鱼阵！')
        } else if (tidePhase.value === 2) {
          renderFishes.clear()
        }
        break
      }

      case M.MsgFishTimeSyncPush: {
        const push = decodeView(proto.FishTimeSyncPush, body)
        syncServerClock(
          Number(push.sceneTimeMs || 0),
          Number(push.motionTimeMs || 0),
          Number(push.freezeUntilSceneTimeMs || 0),
          false,
        )
        break
      }

      case M.MsgFishSessionSummaryPush: {
        const push = decodeView(proto.FishSessionSummaryPush, body)
        sessionSummary.value = push
        break
      }
    }
  }

  gameStore.registerMessageListener(handleIncoming)
  gameStore.registerResetListener(resetAll)

  return {
    tiers,
    tiersLoading,
    roomsByTier,
    roomsLoadingTier,
    shopPacks,
    shopLoading,
    shopAvailableBullets,
    shopBeans,
    roomId,
    tierId,
    tierName,
    minCannonLevel,
    maxCannonLevel,
    mySeat,
    spectatorCount,
    maxSpectators,
    seats,
    tidePhase,
    tideStyle,
    freezeUntilSceneTimeMs,
    isFrozenNow,
    freezeRemainSec,
    bigKillBanner,
    sessionSummary,
    autoFire,
    mySeatInfo,
    myCannonLevel,
    myDisplayBullets,
    renderFishes,
    renderBullets,
    floatingTexts,
    flyingCoins,
    lightningArcs,
    ringBursts,
    seatRecoils,
    seatLocalAimAngles,
    stepClientSimulation,
    getClockState,
    requestTierList,
    requestRoomList,
    joinRoom,
    leaveRoom,
    sitDown,
    standUp,
    switchCannon,
    setLocalAimAngle,
    fireAtAngle,
    requestShopList,
    buyBullet,
    clearSessionSummary,
  }
})
