import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { proto } from '../proto/game_proto'
import { decodeView, type ProtoView } from '../net/protoView'
import { errorCodeText } from '../net/errorText'
import { useGameStore } from './gameStore'

export interface SlgBattleRenderFrame {
  battleId: string
  mapId: number
  round: number
  finished: boolean
  centerX: number
  centerY: number
  receivedAtMs: number
  units: ProtoView<proto.ISlgBattleUnitFrame>[]
  events: ProtoView<proto.ISlgBattleEventFrame>[]
}

export const useSlgStore = defineStore('slg', () => {
  const game = useGameStore()

  // ==================== 场景视图状态 ====================
  const inSlg = ref(false)
  const viewMode = ref<'world' | 'city'>('world')
  const loadingCity = ref(false)

  // ==================== 内城全量状态 ====================
  const citySnapshot = ref<ProtoView<proto.ISlgCitySnapshot> | null>(null)
  const currentMapId = ref(1)
  const mapSize = ref(600)
  const serverTimeMs = ref(Date.now())
  const serverTimeOffsetMs = ref(0)

  // ==================== 大地图 AOI 状态 ====================
  const mapObjs = ref<Record<string, ProtoView<proto.ISlgMapObjBrief>>>({})
  const mapTroops = ref<Record<string, ProtoView<proto.ISlgTroopBrief>>>({})
  const troopSyncAtMs = ref<Record<string, number>>({})
  const marchLines = ref<Record<string, ProtoView<proto.ISlgMarchLine>>>({})
  const activeBattles = ref<Record<string, SlgBattleRenderFrame>>({})
  const macroMap = ref<ProtoView<proto.ISlgMacroMapPush> | null>(null)
  const attackWarnings = ref<ProtoView<proto.ISlgAttackWarnPush>[]>([])
  const selectedObjDetail = ref<ProtoView<proto.ISlgMapObjDetail> | null>(null)
  const selectedObjDetailFetchedAtMs = ref(0)
  const lastSearchTarget = ref<ProtoView<proto.ISlgMapObjBrief> | null>(null)
  const searchBeacon = ref<{ objId: string; x: number; y: number; name: string; setAtMs: number } | null>(null)

  // ==================== 联盟战争 / 王座 / 迁服 / KvK ====================
  const guildHelps = ref<ProtoView<proto.ISlgGuildHelpItem>[]>([])
  const guildTechLevels = ref<Record<string, number>>({})
  const guildTechExp = ref<Record<string, number>>({})
  const activeRallies = ref<ProtoView<proto.ISlgRallyInfo>[]>([])
  const wonderInfo = ref<ProtoView<proto.ISlgWonderInfoResp> | null>(null)
  const migratePreview = ref<ProtoView<proto.ISlgMigratePreviewResp> | null>(null)
  const kvkInfo = ref<ProtoView<proto.ISlgKvkInfoResp> | null>(null)
  const bookmarks = ref<ProtoView<proto.ISlgBookmark>[]>([])

  // 相机焦点定位请求（坐标跳转用）
  const cameraJumpTarget = ref<{ x: number; y: number; zoom?: number; nonce: number } | null>(null)

  const resources = computed(() => {
    const snap = citySnapshot.value
    return {
      food: Number(snap?.food ?? 0),
      wood: Number(snap?.wood ?? 0),
      stone: Number(snap?.stone ?? 0),
      gold: Number(snap?.gold ?? 0),
      stamina: Number(snap?.stamina ?? 0),
      power: Number(snap?.attrs?.totalPower ?? 0),
      kills: Number(game.player?.slgPower ?? 0),
    }
  })

  const myCityPos = computed(() => ({
    x: Number(citySnapshot.value?.cityX ?? 300),
    y: Number(citySnapshot.value?.cityY ?? 300),
  }))

  const myActiveTroops = computed(() => {
    const myId = game.myPlayerId
    return Object.values(mapTroops.value).filter(t => String(t.ownerPlayerId) === myId)
  })

  // ==================== 入口与退出 ====================
  function enterSlgWorld() {
    inSlg.value = true
    viewMode.value = 'world'
    game.activeGameType = proto.GameType.GameSlg
    game.stage = 'room'
    requestCityInfo()
    requestKvkInfo()
    requestWonderInfo(0)
    requestBookmarks()
  }

  function leaveSlgToLobby() {
    inSlg.value = false
    game.activeGameType = proto.GameType.GameUnknown
    game.stage = 'lobby'
  }

  function jumpCameraTo(x: number, y: number, zoom?: number) {
    viewMode.value = 'world'
    cameraJumpTarget.value = { x, y, zoom, nonce: Date.now() + Math.random() }
  }

  // ==================== 内城请求 ====================
  function requestCityInfo() {
    loadingCity.value = true
    game.sendProto(proto.MsgId.MsgSlgCityInfoReq, proto.SlgCityInfoReq.encode({}).finish())
  }

  function upgradeBuilding(buildingType: number) {
    game.sendProto(
      proto.MsgId.MsgSlgBuildUpgradeReq,
      proto.SlgBuildUpgradeReq.encode({ buildingType }).finish(),
    )
  }

  function collectResources() {
    game.sendProto(proto.MsgId.MsgSlgResourceCollectReq, proto.SlgResourceCollectReq.encode({ buildingType: 0 }).finish())
  }

  function researchTech(techId: number) {
    game.sendProto(proto.MsgId.MsgSlgTechResearchReq, proto.SlgTechResearchReq.encode({ techId }).finish())
  }

  function trainUnits(unitId: number, count: number) {
    game.sendProto(proto.MsgId.MsgSlgTrainTroopReq, proto.SlgTrainTroopReq.encode({ unitId, count }).finish())
  }

  function healWounded(unitId2CountMap: Record<number, number>) {
    game.sendProto(proto.MsgId.MsgSlgHealWoundedReq, proto.SlgHealWoundedReq.encode({ unitId2CountMap }).finish())
  }

  function speedupQueue(queueId: string, itemId: number, count = 1) {
    game.sendProto(
      proto.MsgId.MsgSlgQueueSpeedupReq,
      proto.SlgQueueSpeedupReq.encode({ queueId, itemId, count }).finish(),
    )
  }

  function upgradeHero(heroId: number, opType: number, itemCount = 1) {
    if (opType === 2) {
      game.sendProto(proto.MsgId.MsgSlgHeroStarUpReq, proto.SlgHeroStarUpReq.encode({ heroId }).finish())
    } else if (opType === 3) {
      game.sendProto(proto.MsgId.MsgSlgHeroSkillUpReq, proto.SlgHeroSkillUpReq.encode({ heroId, skillSlot: 1 }).finish())
    } else {
      game.sendProto(proto.MsgId.MsgSlgHeroUpgradeReq, proto.SlgHeroUpgradeReq.encode({ heroId, bookCount: itemCount }).finish())
    }
  }

  function saveFormation(slotIndex: number, heroIds: number[], unitId2CountMap: Record<number, number>) {
    game.sendProto(
      proto.MsgId.MsgSlgFormationSaveReq,
      proto.SlgFormationSaveReq.encode({
        preset: { slotIndex, name: `编队 ${slotIndex}`, heroIds, unitId2CountMap },
      }).finish(),
    )
  }

  // ==================== 大地图视口与行军请求 ====================
  function subscribeViewport(minX: number, minY: number, maxX: number, maxY: number, zoomLod: number, mapId = 0) {
    game.sendProto(
      proto.MsgId.MsgSlgViewportSubscribeReq,
      proto.SlgViewportSubscribeReq.encode({
        mapId: mapId || currentMapId.value,
        minX: Math.max(0, Math.floor(minX)),
        minY: Math.max(0, Math.floor(minY)),
        maxX: Math.min(mapSize.value - 1, Math.ceil(maxX)),
        maxY: Math.min(mapSize.value - 1, Math.ceil(maxY)),
        zoomLod,
      }).finish(),
    )
  }

  function requestObjDetail(objId: string) {
    if (selectedObjDetail.value && String(selectedObjDetail.value.brief?.objId ?? '') !== objId) {
      selectedObjDetail.value = null
      selectedObjDetailFetchedAtMs.value = 0
    }
    game.sendProto(
      proto.MsgId.MsgSlgObjDetailReq,
      proto.SlgObjDetailReq.encode({ mapId: currentMapId.value, objId: Number(objId) }).finish(),
    )
  }

  function searchMapObj(objType: proto.SlgMapObjType, level = 0) {
    game.sendProto(
      proto.MsgId.MsgSlgMapSearchReq,
      proto.SlgMapSearchReq.encode({ objType, level }).finish(),
    )
  }

  function createMarch(payload: {
    marchType: proto.SlgMarchType
    targetX: number
    targetY: number
    targetObjId?: number
    targetTroopId?: number
    rallyId?: number
    heroIds: number[]
    unitId2CountMap: Record<number, number>
    tradeResMap?: Record<number, number>
  }) {
    game.sendProto(
      proto.MsgId.MsgSlgMarchCreateReq,
      proto.SlgMarchCreateReq.encode({
        marchType: payload.marchType,
        targetX: payload.targetX,
        targetY: payload.targetY,
        targetObjId: payload.targetObjId ?? 0,
        targetTroopId: payload.targetTroopId ?? 0,
        rallyId: payload.rallyId ?? 0,
        heroIds: payload.heroIds,
        unitId2CountMap: payload.unitId2CountMap,
        tradeResMap: payload.tradeResMap ?? {},
      }).finish(),
    )
  }

  function redirectMarch(troopId: string, targetX: number, targetY: number, targetObjId = 0, targetTroopId = 0, campOnArrive = true) {
    game.sendProto(
      proto.MsgId.MsgSlgMarchRedirectReq,
      proto.SlgMarchRedirectReq.encode({
        troopId: Number(troopId),
        targetX,
        targetY,
        targetObjId,
        targetTroopId,
        campOnArrive,
      }).finish(),
    )
  }

  function speedupMarch(troopId: string, itemId = 50011) {
    game.sendProto(
      proto.MsgId.MsgSlgMarchSpeedupReq,
      proto.SlgMarchSpeedupReq.encode({ troopId: Number(troopId), itemId }).finish(),
    )
  }

  function recallMarch(troopId: string) {
    game.sendProto(
      proto.MsgId.MsgSlgMarchRecallReq,
      proto.SlgMarchRecallReq.encode({ troopId: Number(troopId) }).finish(),
    )
  }

  function sendScout(targetX: number, targetY: number, targetObjId = 0) {
    game.sendProto(
      proto.MsgId.MsgSlgScoutReq,
      proto.SlgScoutReq.encode({ targetX, targetY, targetObjId }).finish(),
    )
  }

  function relocateCity(relocateMode: number, targetX = 0, targetY = 0) {
    game.sendProto(
      proto.MsgId.MsgSlgCityRelocateReq,
      proto.SlgCityRelocateReq.encode({ relocateMode, targetX, targetY }).finish(),
    )
  }

  function activatePeaceShield(itemId = 50101) {
    game.sendProto(
      proto.MsgId.MsgSlgPeaceShieldReq,
      proto.SlgPeaceShieldReq.encode({ itemId }).finish(),
    )
  }

  function requestBookmarks() {
    game.sendProto(proto.MsgId.MsgSlgBookmarkOpReq, proto.SlgBookmarkOpReq.encode({ op: 0 }).finish())
  }

  function addBookmark(label: string, x: number, y: number, tag = 1) {
    game.sendProto(
      proto.MsgId.MsgSlgBookmarkOpReq,
      proto.SlgBookmarkOpReq.encode({ op: 1, label, mapId: currentMapId.value, x, y, tag }).finish(),
    )
  }

  function deleteBookmark(id: string) {
    game.sendProto(proto.MsgId.MsgSlgBookmarkOpReq, proto.SlgBookmarkOpReq.encode({ op: 2, id }).finish())
  }

  // ==================== 联盟战争 / 王座 / 迁服 / KvK 请求 ====================
  function requestGuildHelps() {
    game.sendProto(proto.MsgId.MsgSlgGuildHelpListReq, proto.SlgGuildHelpListReq.encode({}).finish())
  }

  function clickGuildHelp(requestHelp: boolean, queueId = '') {
    game.sendProto(
      proto.MsgId.MsgSlgGuildHelpClickReq,
      proto.SlgGuildHelpClickReq.encode({ requestHelp, queueId }).finish(),
    )
  }

  function donateGuildTech(techId: number, resType = 1001) {
    game.sendProto(
      proto.MsgId.MsgSlgGuildTechDonateReq,
      proto.SlgGuildTechDonateReq.encode({ techId, resType }).finish(),
    )
  }

  function buildGuildFlag(objType: proto.SlgMapObjType, x: number, y: number) {
    game.sendProto(
      proto.MsgId.MsgSlgGuildFlagBuildReq,
      proto.SlgGuildFlagBuildReq.encode({ objType, x, y }).finish(),
    )
  }

  function requestRallies() {
    game.sendProto(proto.MsgId.MsgSlgRallyListReq, proto.SlgRallyListReq.encode({}).finish())
  }

  function createRally(targetObjId: number, targetX: number, targetY: number, prepareSec: number, heroIds: number[], unitId2CountMap: Record<number, number>) {
    game.sendProto(
      proto.MsgId.MsgSlgRallyCreateReq,
      proto.SlgRallyCreateReq.encode({ targetObjId, targetX, targetY, prepareSec, heroIds, unitId2CountMap }).finish(),
    )
  }

  function joinRally(rallyId: number, heroIds: number[], unitId2CountMap: Record<number, number>) {
    game.sendProto(
      proto.MsgId.MsgSlgRallyJoinReq,
      proto.SlgRallyJoinReq.encode({ rallyId, heroIds, unitId2CountMap }).finish(),
    )
  }

  function requestWonderInfo(mapId = 0) {
    game.sendProto(
      proto.MsgId.MsgSlgWonderInfoReq,
      proto.SlgWonderInfoReq.encode({ mapId }).finish(),
    )
  }

  function requestMigratePreview() {
    game.sendProto(proto.MsgId.MsgSlgMigratePreviewReq, proto.SlgMigratePreviewReq.encode({}).finish())
  }

  function executeMigrate(targetSectorId: number) {
    game.sendProto(
      proto.MsgId.MsgSlgMigrateServerReq,
      proto.SlgMigrateServerReq.encode({ targetSectorId }).finish(),
    )
  }

  function requestKvkInfo() {
    game.sendProto(proto.MsgId.MsgSlgKvkInfoReq, proto.SlgKvkInfoReq.encode({}).finish())
  }

  function enterKvk() {
    game.sendProto(proto.MsgId.MsgSlgKvkEnterReq, proto.SlgKvkEnterReq.encode({}).finish())
  }

  function exitKvk() {
    game.sendProto(proto.MsgId.MsgSlgKvkExitReq, proto.SlgKvkExitReq.encode({}).finish())
  }

  // ==================== 协议分发监听 ====================
  function checkRespCode(code?: number | null, okMsg?: string): boolean {
    if (code && code !== proto.ErrorCode.ErrOk) {
      game.showToast(errorCodeText(code), true)
      return false
    }
    if (okMsg) {
      game.showToast(okMsg, false)
    }
    return true
  }

  function setCoordBeacon(x: number, y: number, label = '') {
    const cx = Math.max(0, Math.min(mapSize.value - 1, Math.round(x)))
    const cy = Math.max(0, Math.min(mapSize.value - 1, Math.round(y)))
    searchBeacon.value = {
      objId: '',
      x: cx,
      y: cy,
      name: label || `坐标 (${cx},${cy})`,
      setAtMs: Date.now(),
    }
    jumpCameraTo(cx, cy, 1.18)
  }

  function clearSearchBeacon() {
    searchBeacon.value = null
  }

  function clearMapCaches() {
    mapObjs.value = {}
    mapTroops.value = {}
    marchLines.value = {}
    activeBattles.value = {}
    selectedObjDetail.value = null
    searchBeacon.value = null
  }

  function onMessage(msgId: number, body: Uint8Array) {
    const M = proto.MsgId
    switch (msgId) {
      case M.MsgSlgCityInfoResp: {
        loadingCity.value = false
        const resp = decodeView(proto.SlgCityInfoResp, body)
        if (!checkRespCode(resp.code)) return
        if (resp.city) {
          citySnapshot.value = resp.city
          const nextMap = Number(resp.city.currentMapId || resp.city.sectorId || 1)
          if (nextMap !== currentMapId.value) {
            currentMapId.value = nextMap
            clearMapCaches()
          }
          if (!cameraJumpTarget.value && resp.city.cityX && resp.city.cityY) {
            jumpCameraTo(Number(resp.city.cityX), Number(resp.city.cityY), 1.05)
          }
        }
        break
      }
      case M.MsgSlgCityUpdatePush: {
        const push = decodeView(proto.SlgCityUpdatePush, body)
        if (push.city) {
          const prev = citySnapshot.value
          const nextMap = Number(push.city.currentMapId || push.city.sectorId || currentMapId.value)
          const nextX = Number(push.city.cityX ?? 0)
          const nextY = Number(push.city.cityY ?? 0)
          const prevX = Number(prev?.cityX ?? 0)
          const prevY = Number(prev?.cityY ?? 0)
          const prevMap = Number(prev?.currentMapId || prev?.sectorId || currentMapId.value)
          const wasBurningOrDamaged =
            Boolean(prev) &&
            (Number(prev?.burnEndTimeMs ?? 0) > Date.now() || Number(prev?.wallHp ?? 0) < Number(prev?.maxWallHp ?? 0))
          const flewAway =
            prevX > 0 &&
            prevY > 0 &&
            nextX > 0 &&
            nextY > 0 &&
            prevMap === nextMap &&
            (prevX !== nextX || prevY !== nextY) &&
            wasBurningOrDamaged &&
            Number(push.city.burnEndTimeMs ?? 0) === 0
          citySnapshot.value = push.city
          currentMapId.value = nextMap
          if (flewAway) {
            jumpCameraTo(nextX, nextY, 1.1)
            game.showToast(`城墙已攻破！您的主城被迫随机迁城至 (${nextX}, ${nextY})！`, true)
          }
        }
        break
      }
      case M.MsgSlgQueueFinishPush: {
        const push = decodeView(proto.SlgQueueFinishPush, body)
        if (push.city) {
          citySnapshot.value = push.city
        }
        break
      }
      case M.MsgSlgBuildUpgradeResp: {
        const resp = decodeView(proto.SlgBuildUpgradeResp, body)
        if (checkRespCode(resp.code, '建筑升级队列已启动') && resp.city) {
          citySnapshot.value = resp.city
        }
        break
      }
      case M.MsgSlgResourceCollectResp: {
        const resp = decodeView(proto.SlgResourceCollectResp, body)
        if (checkRespCode(resp.code)) {
          if (resp.city) citySnapshot.value = resp.city
          game.showToast(`已收获 粮+${resp.gainedFood ?? 0} 木+${resp.gainedWood ?? 0} 石+${resp.gainedStone ?? 0} 金+${resp.gainedGold ?? 0}`, false)
        }
        break
      }
      case M.MsgSlgTechResearchResp: {
        const resp = decodeView(proto.SlgTechResearchResp, body)
        if (checkRespCode(resp.code, '科技研究已启动') && resp.city) {
          citySnapshot.value = resp.city
        }
        break
      }
      case M.MsgSlgTrainTroopResp: {
        const resp = decodeView(proto.SlgTrainTroopResp, body)
        if (checkRespCode(resp.code, '兵营征兵队列已启动') && resp.city) {
          citySnapshot.value = resp.city
        }
        break
      }
      case M.MsgSlgHealWoundedResp: {
        const resp = decodeView(proto.SlgHealWoundedResp, body)
        if (checkRespCode(resp.code, '医院治疗已启动') && resp.city) {
          citySnapshot.value = resp.city
        }
        break
      }
      case M.MsgSlgQueueSpeedupResp: {
        const resp = decodeView(proto.SlgQueueSpeedupResp, body)
        if (checkRespCode(resp.code, '队列加速成功') && resp.city) {
          citySnapshot.value = resp.city
        }
        break
      }
      case M.MsgSlgHeroUpgradeResp: {
        const resp = decodeView(proto.SlgHeroUpgradeResp, body)
        if (checkRespCode(resp.code, '英雄经验升级成功')) requestCityInfo()
        break
      }
      case M.MsgSlgHeroStarUpResp: {
        const resp = decodeView(proto.SlgHeroStarUpResp, body)
        if (checkRespCode(resp.code, '英雄升星突破成功')) requestCityInfo()
        break
      }
      case M.MsgSlgHeroSkillUpResp: {
        const resp = decodeView(proto.SlgHeroSkillUpResp, body)
        if (checkRespCode(resp.code, '英雄技能强化成功')) requestCityInfo()
        break
      }
      case M.MsgSlgFormationSaveResp: {
        const resp = decodeView(proto.SlgFormationSaveResp, body)
        checkRespCode(resp.code, '预设编队已保存')
        break
      }
      case M.MsgSlgViewportSubscribeResp: {
        const resp = decodeView(proto.SlgViewportSubscribeResp, body)
        if (checkRespCode(resp.code) && resp.mapId) {
          currentMapId.value = Number(resp.mapId)
        }
        break
      }
      case M.MsgSlgViewportSnapshotPush: {
        const snap = decodeView(proto.SlgViewportSnapshotPush, body)
        const nextMapId = Number(snap.mapId || currentMapId.value)
        const mapChanged = nextMapId !== currentMapId.value
        currentMapId.value = nextMapId
        mapSize.value = Number(snap.mapSize || 600)
        const srvMs = Number(snap.serverTimeMs || Date.now())
        serverTimeMs.value = srvMs
        serverTimeOffsetMs.value = srvMs - Date.now()

        // 平滑合并视口快照，避免无极缩放途中瞬间清空屏幕实体引起闪烁；切图时直接全量替换
        const nextObjs: Record<string, ProtoView<proto.ISlgMapObjBrief>> = mapChanged ? {} : { ...mapObjs.value }
        for (const o of snap.objs ?? []) {
          nextObjs[String(o.objId)] = o
        }
        // 控制缓存上限，超出 480 个实体时仅保留本次快照
        const finalObjs = Object.keys(nextObjs).length > 480
          ? Object.fromEntries((snap.objs ?? []).map(o => [String(o.objId), o]))
          : nextObjs

        const nowTs = Date.now()
        const nextTroops: Record<string, ProtoView<proto.ISlgTroopBrief>> = {}
        const nextTroopSync: Record<string, number> = {}
        for (const t of snap.troops ?? []) {
          const tid = String(t.troopId)
          nextTroops[tid] = t
          nextTroopSync[tid] = nowTs
        }
        const nextLines: Record<string, ProtoView<proto.ISlgMarchLine>> = {}
        for (const l of snap.lines ?? []) {
          nextLines[String(l.troopId)] = l
        }
        mapObjs.value = finalObjs
        mapTroops.value = nextTroops
        troopSyncAtMs.value = nextTroopSync
        marchLines.value = nextLines
        break
      }
      case M.MsgSlgMapDeltaPush: {
        const delta = decodeView(proto.SlgMapDeltaPush, body)
        const nowTs = Date.now()
        const srvMs = Number(delta.serverTimeMs || nowTs)
        serverTimeMs.value = srvMs
        serverTimeOffsetMs.value = srvMs - nowTs
        const objs = { ...mapObjs.value }
        for (const id of delta.leaveObjIds ?? []) delete objs[String(id)]
        for (const o of delta.enterObjs ?? []) objs[String(o.objId)] = o
        mapObjs.value = objs

        const troops = { ...mapTroops.value }
        const syncMap = { ...troopSyncAtMs.value }
        for (const id of delta.leaveTroopIds ?? []) {
          delete troops[String(id)]
          delete syncMap[String(id)]
        }
        for (const t of delta.enterTroops ?? []) {
          const tid = String(t.troopId)
          troops[tid] = t
          syncMap[tid] = nowTs
        }
        mapTroops.value = troops
        troopSyncAtMs.value = syncMap

        const lines = { ...marchLines.value }
        for (const id of delta.leaveLineIds ?? []) delete lines[String(id)]
        for (const l of delta.enterLines ?? []) lines[String(l.troopId)] = l
        marchLines.value = lines
        break
      }
      case M.MsgSlgBattleFramePush: {
        const frame = decodeView(proto.SlgBattleFramePush, body)
        const bId = String(frame.battleId)
        const next = { ...activeBattles.value }
        if (frame.finished) {
          next[bId] = {
            battleId: bId,
            mapId: Number(frame.mapId ?? currentMapId.value),
            round: Number(frame.round ?? 0),
            finished: true,
            centerX: Number(frame.centerX ?? 0),
            centerY: Number(frame.centerY ?? 0),
            receivedAtMs: Date.now(),
            units: frame.units ?? [],
            events: frame.events ?? [],
          }
          setTimeout(() => {
            const cleaned = { ...activeBattles.value }
            delete cleaned[bId]
            activeBattles.value = cleaned
          }, 1200)
        } else {
          next[bId] = {
            battleId: bId,
            mapId: Number(frame.mapId ?? currentMapId.value),
            round: Number(frame.round ?? 0),
            finished: false,
            centerX: Number(frame.centerX ?? 0),
            centerY: Number(frame.centerY ?? 0),
            receivedAtMs: Date.now(),
            units: frame.units ?? [],
            events: frame.events ?? [],
          }
        }
        activeBattles.value = next
        break
      }
      case M.MsgSlgMacroMapPush: {
        macroMap.value = decodeView(proto.SlgMacroMapPush, body)
        break
      }
      case M.MsgSlgAttackWarnPush: {
        const warn = decodeView(proto.SlgAttackWarnPush, body)
        if (warn.active) {
          attackWarnings.value = [
            warn,
            ...attackWarnings.value.filter(w => String(w.attackerTroopId) !== String(warn.attackerTroopId)),
          ].slice(0, 5)
          game.showToast(`警报：${warn.attackerName} 正向 (${warn.targetX},${warn.targetY}) 发起进攻！`, true)
        } else {
          attackWarnings.value = attackWarnings.value.filter(
            w => String(w.attackerTroopId) !== String(warn.attackerTroopId),
          )
        }
        break
      }
      case M.MsgSlgObjDetailResp: {
        const resp = decodeView(proto.SlgObjDetailResp, body)
        if (checkRespCode(resp.code) && resp.detail) {
          selectedObjDetail.value = resp.detail
          selectedObjDetailFetchedAtMs.value = Date.now()
        }
        break
      }
      case M.MsgSlgMapSearchResp: {
        const resp = decodeView(proto.SlgMapSearchResp, body)
        if (!checkRespCode(resp.code)) return
        if (resp.found && resp.target) {
          const targetId = String(resp.target.objId)
          const tx = Number(resp.target.x)
          const ty = Number(resp.target.y)
          lastSearchTarget.value = resp.target
          mapObjs.value = { ...mapObjs.value, [targetId]: resp.target }
          searchBeacon.value = {
            objId: targetId,
            x: tx,
            y: ty,
            name: String(resp.target.name || ''),
            setAtMs: Date.now(),
          }
          jumpCameraTo(tx, ty, 1.18)
          game.showToast(`雷达定位：${resp.target.name} (${tx},${ty})`, false)
        } else {
          game.showToast('周边暂无匹配目标', true)
        }
        break
      }
      case M.MsgSlgMarchCreateResp: {
        const resp = decodeView(proto.SlgMarchCreateResp, body)
        if (checkRespCode(resp.code, '部队已出征！') && resp.troop) {
          const tid = String(resp.troop.troopId)
          mapTroops.value = { ...mapTroops.value, [tid]: resp.troop }
          troopSyncAtMs.value = { ...troopSyncAtMs.value, [tid]: Date.now() }
        }
        break
      }
      case M.MsgSlgMarchRedirectResp: {
        const resp = decodeView(proto.SlgMarchRedirectResp, body)
        if (checkRespCode(resp.code, '部队已改道/切换战术') && resp.troop) {
          const tid = String(resp.troop.troopId)
          mapTroops.value = { ...mapTroops.value, [tid]: resp.troop }
          troopSyncAtMs.value = { ...troopSyncAtMs.value, [tid]: Date.now() }
        }
        break
      }
      case M.MsgSlgMarchSpeedupResp: {
        const resp = decodeView(proto.SlgMarchSpeedupResp, body)
        if (checkRespCode(resp.code, '行军加速生效') && resp.troop) {
          const tid = String(resp.troop.troopId)
          mapTroops.value = { ...mapTroops.value, [tid]: resp.troop }
          troopSyncAtMs.value = { ...troopSyncAtMs.value, [tid]: Date.now() }
        }
        break
      }
      case M.MsgSlgMarchRecallResp: {
        const resp = decodeView(proto.SlgMarchRecallResp, body)
        if (checkRespCode(resp.code, '部队已开始返城') && resp.troop) {
          const tid = String(resp.troop.troopId)
          mapTroops.value = { ...mapTroops.value, [tid]: resp.troop }
          troopSyncAtMs.value = { ...troopSyncAtMs.value, [tid]: Date.now() }
        }
        break
      }
      case M.MsgSlgScoutResp: {
        const resp = decodeView(proto.SlgScoutResp, body)
        checkRespCode(resp.code, '高速斥候已出发侦查')
        break
      }
      case M.MsgSlgCityRelocateResp: {
        const resp = decodeView(proto.SlgCityRelocateResp, body)
        if (checkRespCode(resp.code, `迁城成功！新坐标 (${resp.newX},${resp.newY})`)) {
          jumpCameraTo(Number(resp.newX), Number(resp.newY), 1.1)
          requestCityInfo()
        }
        break
      }
      case M.MsgSlgPeaceShieldResp: {
        const resp = decodeView(proto.SlgPeaceShieldResp, body)
        if (checkRespCode(resp.code, '和平护盾已开启')) {
          requestCityInfo()
        }
        break
      }
      case M.MsgSlgBookmarkOpResp: {
        const resp = decodeView(proto.SlgBookmarkOpResp, body)
        if (checkRespCode(resp.code)) {
          bookmarks.value = resp.bookmarks ?? []
        }
        break
      }
      case M.MsgSlgGuildHelpListResp: {
        const resp = decodeView(proto.SlgGuildHelpListResp, body)
        if (checkRespCode(resp.code)) {
          guildHelps.value = resp.items ?? []
        }
        break
      }
      case M.MsgSlgGuildHelpClickResp: {
        const resp = decodeView(proto.SlgGuildHelpClickResp, body)
        if (checkRespCode(resp.code, resp.helpedCount ? `成功帮助了 ${resp.helpedCount} 个盟友队列！` : '已向联盟发出加速求助')) {
          requestGuildHelps()
        }
        break
      }
      case M.MsgSlgGuildTechDonateResp: {
        const resp = decodeView(proto.SlgGuildTechDonateResp, body)
        if (checkRespCode(resp.code, '联盟科技捐献成功')) {
          guildTechLevels.value = (resp.guildTechLevels ?? {}) as Record<string, number>
          guildTechExp.value = (resp.guildTechExp ?? {}) as Record<string, number>
        }
        break
      }
      case M.MsgSlgGuildFlagBuildResp: {
        const resp = decodeView(proto.SlgGuildFlagBuildResp, body)
        checkRespCode(resp.code, '联盟领地建筑已放置')
        break
      }
      case M.MsgSlgRallyListResp: {
        const resp = decodeView(proto.SlgRallyListResp, body)
        if (checkRespCode(resp.code)) {
          activeRallies.value = resp.rallies ?? []
        }
        break
      }
      case M.MsgSlgRallyCreateResp: {
        const resp = decodeView(proto.SlgRallyCreateResp, body)
        if (checkRespCode(resp.code, '联盟集结已发起！')) {
          requestRallies()
        }
        break
      }
      case M.MsgSlgRallyJoinResp: {
        const resp = decodeView(proto.SlgRallyJoinResp, body)
        if (checkRespCode(resp.code, '已派出部队驰援集结！')) {
          requestRallies()
        }
        break
      }
      case M.MsgSlgWonderInfoResp: {
        const resp = decodeView(proto.SlgWonderInfoResp, body)
        if (checkRespCode(resp.code)) {
          wonderInfo.value = resp
        }
        break
      }
      case M.MsgSlgMigratePreviewResp: {
        const resp = decodeView(proto.SlgMigratePreviewResp, body)
        if (checkRespCode(resp.code)) {
          migratePreview.value = resp
        }
        break
      }
      case M.MsgSlgMigrateServerResp: {
        const resp = decodeView(proto.SlgMigrateServerResp, body)
        if (checkRespCode(resp.code, `永久迁服成功！已热切至 ${resp.newSectorId} 服`)) {
          currentMapId.value = Number(resp.newMapId || resp.newSectorId || 1)
          clearMapCaches()
          jumpCameraTo(Number(resp.newX), Number(resp.newY), 1.05)
          requestCityInfo()
        }
        break
      }
      case M.MsgSlgMigrateSuccessPush: {
        const push = decodeView(proto.SlgMigrateSuccessPush, body)
        currentMapId.value = Number(push.toSectorId || currentMapId.value)
        clearMapCaches()
        jumpCameraTo(Number(push.newX), Number(push.newY), 1.05)
        game.showToast(`已成功迁移至【${push.toSectorName}】！`, false)
        break
      }
      case M.MsgSlgKvkInfoResp: {
        const resp = decodeView(proto.SlgKvkInfoResp, body)
        if (checkRespCode(resp.code)) {
          kvkInfo.value = resp
        }
        break
      }
      case M.MsgSlgKvkEnterResp: {
        const resp = decodeView(proto.SlgKvkEnterResp, body)
        if (checkRespCode(resp.code, '已传送进入跨服 KvK 战场！')) {
          currentMapId.value = Number(resp.kvkMapId || 10001)
          clearMapCaches()
          jumpCameraTo(Number(resp.newX), Number(resp.newY), 1.05)
          requestCityInfo()
          requestKvkInfo()
        }
        break
      }
      case M.MsgSlgKvkExitResp: {
        const resp = decodeView(proto.SlgKvkExitResp, body)
        if (checkRespCode(resp.code, '已安全返回本服大地图')) {
          currentMapId.value = Number(resp.homeMapId || 1)
          clearMapCaches()
          jumpCameraTo(Number(resp.homeX), Number(resp.homeY), 1.05)
          requestCityInfo()
          requestKvkInfo()
        }
        break
      }
      case M.MsgSlgKvkStatePush: {
        const push = decodeView(proto.SlgKvkStatePush, body)
        if (push.notice) {
          game.showToast(push.notice, false)
        }
        requestKvkInfo()
        break
      }
    }
  }

  game.registerMessageListener(onMessage)
  game.registerResetListener(() => {
    inSlg.value = false
    citySnapshot.value = null
    clearMapCaches()
    attackWarnings.value = []
    macroMap.value = null
    kvkInfo.value = null
    migratePreview.value = null
  })

  return {
    inSlg,
    viewMode,
    loadingCity,
    citySnapshot,
    currentMapId,
    mapSize,
    serverTimeMs,
    serverTimeOffsetMs,
    mapObjs,
    mapTroops,
    troopSyncAtMs,
    marchLines,
    activeBattles,
    macroMap,
    attackWarnings,
    selectedObjDetail,
    selectedObjDetailFetchedAtMs,
    lastSearchTarget,
    searchBeacon,
    setCoordBeacon,
    clearSearchBeacon,
    guildHelps,
    guildTechLevels,
    guildTechExp,
    activeRallies,
    wonderInfo,
    migratePreview,
    kvkInfo,
    bookmarks,
    cameraJumpTarget,
    resources,
    myCityPos,
    myActiveTroops,
    enterSlgWorld,
    leaveSlgToLobby,
    jumpCameraTo,
    requestCityInfo,
    upgradeBuilding,
    collectResources,
    researchTech,
    trainUnits,
    healWounded,
    speedupQueue,
    upgradeHero,
    saveFormation,
    subscribeViewport,
    requestObjDetail,
    searchMapObj,
    createMarch,
    redirectMarch,
    speedupMarch,
    recallMarch,
    sendScout,
    relocateCity,
    activatePeaceShield,
    requestBookmarks,
    addBookmark,
    deleteBookmark,
    requestGuildHelps,
    clickGuildHelp,
    donateGuildTech,
    buildGuildFlag,
    requestRallies,
    createRally,
    joinRally,
    requestWonderInfo,
    requestMigratePreview,
    executeMigrate,
    requestKvkInfo,
    enterKvk,
    exitKvk,
  }
})
