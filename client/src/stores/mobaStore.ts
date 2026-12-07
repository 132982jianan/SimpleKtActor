import { defineStore } from 'pinia'
import { computed, ref, shallowRef } from 'vue'
import { proto } from '../proto/game_proto'
import { decodeView, type ProtoView } from '../net/protoView'
import { errorCodeText } from '../net/errorText'
import { useGameStore } from './gameStore'
import { MobaSimulation } from '../moba/sim/MobaSimulation'
import type { FrameCmdInput, FrameDataInput, MatchInitInput } from '../moba/sim/MobaSimTypes'

export type MobaUiPhase = 'idle' | 'custom_lobby' | 'hero_select' | 'loading' | 'battle'

export const useMobaStore = defineStore('moba', () => {
  const gameStore = useGameStore()

  // ==================== 入口模式与匹配态 ====================
  const modes = ref<ProtoView<proto.IMobaModeItem>[]>([])
  const botRewardRemaining = ref(3)
  const pvpQueueSize = ref(0)
  const matching = ref(false)
  const modeInfoLoading = ref(false)
  const entryActionLoading = ref<'' | 'bot' | 'custom_create' | 'custom_join' | 'pvp'>('')

  // ==================== 好友约战与全局邀请弹窗 ====================
  const customLobby = ref<ProtoView<proto.IMobaCustomLobbyInfo> | null>(null)
  const incomingInvite = ref<ProtoView<proto.IMobaCustomInvitePush> | null>(null)

  // ==================== 房间、选人、加载与 20Hz 帧同步战斗态 ====================
  const phase = ref<MobaUiPhase>('idle')
  const roomId = ref('')
  const modeType = ref<number>(proto.MobaModeType.MobaModeBot)
  const mySeat = ref(0)
  const myTeam = ref(1)

  const selectDeadlineMs = ref(0)
  const selectAllies = ref<ProtoView<proto.IMobaSelectSeatInfo>[]>([])

  const loadDeadlineMs = ref(0)
  const loadSeats = ref<ProtoView<proto.IMobaLoadSeatInfo>[]>([])

  const simulation = shallowRef<MobaSimulation | null>(null)
  const currentFrameIndex = ref(0)
  const serverFrameIndex = ref(0)
  const catchingUp = ref(false)
  const catchupProgressPct = ref(0)
  const desyncDetected = ref(false)
  const resultReported = ref(false)

  const surrenderState = ref<ProtoView<proto.IMobaSurrenderPush> | null>(null)
  const gameOverData = ref<ProtoView<proto.IMobaGameOverPush> | null>(null)
  const roomChats = ref<ProtoView<proto.IChatMessage>[]>([])
  const teamChats = ref<ProtoView<proto.IChatMessage>[]>([])
  const seatStatusMap = ref<Record<number, { online: boolean; aiTakeover: boolean }>>({})

  // ==================== 72h 回放状态 ====================
  const replayList = ref<ProtoView<proto.IMobaReplaySummary>[]>([])
  const replayLoading = ref(false)
  const replayError = ref('')
  const selectedReplay = ref<ProtoView<proto.IMobaReplaySummary> | null>(null)
  const replayPlayResp = ref<ProtoView<proto.IMobaReplayPlayResp> | null>(null)

  // 非响应式高频帧缓冲（避免 Vue Proxy 开销）
  const pendingFrameQueue: FrameDataInput[] = []
  let catchupTargetFrame = 0
  let catchupNextFrom = 0
  let catchupHistoryDone = false
  const catchupSparseMap = new Map<number, FrameDataInput>()

  const isActiveInMoba = computed(() => phase.value !== 'idle')

  function resetBattleState() {
    phase.value = 'idle'
    roomId.value = ''
    customLobby.value = null
    selectAllies.value = []
    loadSeats.value = []
    simulation.value = null
    currentFrameIndex.value = 0
    serverFrameIndex.value = 0
    catchingUp.value = false
    catchupProgressPct.value = 0
    desyncDetected.value = false
    resultReported.value = false
    surrenderState.value = null
    gameOverData.value = null
    roomChats.value = []
    teamChats.value = []
    seatStatusMap.value = {}
    pendingFrameQueue.length = 0
    catchupSparseMap.clear()
  }

  function resetAll() {
    matching.value = false
    entryActionLoading.value = ''
    incomingInvite.value = null
    replayList.value = []
    selectedReplay.value = null
    replayPlayResp.value = null
    resetBattleState()
  }

  // ==================== 客户端请求 API ====================

  function requestModeInfo() {
    modeInfoLoading.value = true
    gameStore.sendProto(proto.MsgId.MsgMobaModeInfoReq, proto.MobaModeInfoReq.encode({}).finish())
  }

  function startBotGame(aiDifficulty: proto.MobaAiDifficulty) {
    entryActionLoading.value = 'bot'
    gameStore.sendProto(
      proto.MsgId.MsgMobaStartBotReq,
      proto.MobaStartBotReq.encode({ aiDifficulty }).finish(),
    )
  }

  function startPvpMatch() {
    entryActionLoading.value = 'pvp'
    gameStore.sendProto(proto.MsgId.MsgMobaMatchStartReq, proto.MobaMatchStartReq.encode({}).finish())
  }

  function cancelPvpMatch() {
    gameStore.sendProto(proto.MsgId.MsgMobaMatchCancelReq, proto.MobaMatchCancelReq.encode({}).finish())
  }

  function createCustomLobby(aiDifficulty: proto.MobaAiDifficulty = proto.MobaAiDifficulty.MobaAiNormal) {
    entryActionLoading.value = 'custom_create'
    gameStore.sendProto(
      proto.MsgId.MsgMobaCustomCreateReq,
      proto.MobaCustomCreateReq.encode({ aiDifficulty }).finish(),
    )
  }

  function inviteFriendToCustom(targetPlayerId: string) {
    gameStore.sendProto(
      proto.MsgId.MsgMobaCustomInviteReq,
      proto.MobaCustomInviteReq.encode({ targetPlayerId: targetPlayerId as any }).finish(),
    )
  }

  function joinCustomLobby(lobbyId: string) {
    entryActionLoading.value = 'custom_join'
    incomingInvite.value = null
    gameStore.sendProto(
      proto.MsgId.MsgMobaCustomJoinReq,
      proto.MobaCustomJoinReq.encode({ lobbyId: lobbyId as any }).finish(),
    )
  }

  function leaveCustomLobby() {
    gameStore.sendProto(proto.MsgId.MsgMobaCustomLeaveReq, proto.MobaCustomLeaveReq.encode({}).finish())
  }

  function switchCustomSeat(targetSeat: number) {
    gameStore.sendProto(
      proto.MsgId.MsgMobaCustomSwitchSeatReq,
      proto.MobaCustomSwitchSeatReq.encode({ targetSeat }).finish(),
    )
  }

  function updateCustomSetting(
    action: proto.MobaCustomSettingAction,
    opts?: { aiDifficulty?: proto.MobaAiDifficulty; targetPlayerId?: string },
  ) {
    gameStore.sendProto(
      proto.MsgId.MsgMobaCustomSettingReq,
      proto.MobaCustomSettingReq.encode({
        action,
        aiDifficulty: opts?.aiDifficulty ?? proto.MobaAiDifficulty.MobaAiUnknown,
        targetPlayerId: (opts?.targetPlayerId ?? '0') as any,
      }).finish(),
    )
  }

  function startCustomMatch() {
    gameStore.sendProto(proto.MsgId.MsgMobaCustomStartReq, proto.MobaCustomStartReq.encode({}).finish())
  }

  function pickHero(heroId: number, lockIn: boolean, summonerD = 0, summonerF = 0) {
    gameStore.sendProto(
      proto.MsgId.MsgMobaPickHeroReq,
      proto.MobaPickHeroReq.encode({ heroId, lockIn, summonerD, summonerF }).finish(),
    )
  }

  function reportLoadProgress(progress: number, ready: boolean) {
    gameStore.sendProto(
      proto.MsgId.MsgMobaLoadProgressReq,
      proto.MobaLoadProgressReq.encode({ progress, ready }).finish(),
    )
  }

  function sendFrameCmd(cmd: Omit<FrameCmdInput, 'seat'>) {
    if (phase.value !== 'battle' || catchingUp.value || gameOverData.value) {
      return
    }
    gameStore.sendProto(
      proto.MsgId.MsgMobaFrameInputReq,
      proto.MobaFrameInputReq.encode({
        cmds: [
          {
            seat: mySeat.value,
            cmdType: cmd.cmdType,
            param1: Math.trunc(cmd.param1),
            param2: Math.trunc(cmd.param2),
            param3: Math.trunc(cmd.param3),
          },
        ],
      }).finish(),
    )
  }

  function reportStateHash(frameIdx: number, hash: number) {
    gameStore.sendProto(
      proto.MsgId.MsgMobaStateHashReq,
      proto.MobaStateHashReq.encode({ frameIndex: frameIdx, stateHash: hash >>> 0 }).finish(),
    )
  }

  function requestSyncFrames(fromFrame: number, batchSize = 1200) {
    gameStore.sendProto(
      proto.MsgId.MsgMobaSyncFramesReq,
      proto.MobaSyncFramesReq.encode({ fromFrame, batchSize }).finish(),
    )
  }

  function sendSurrender(agree: boolean) {
    gameStore.sendProto(
      proto.MsgId.MsgMobaSurrenderReq,
      proto.MobaSurrenderReq.encode({ agree }).finish(),
    )
  }

  function reportBattleResult(sim: MobaSimulation) {
    if (resultReported.value || sim.winnerTeam === 0) {
      return
    }
    resultReported.value = true
    const stats = sim.getBattleStats()
    gameStore.sendProto(
      proto.MsgId.MsgMobaReportResultReq,
      proto.MobaReportResultReq.encode({
        winnerTeam: sim.winnerTeam,
        endFrame: Math.max(0, sim.frameIndex),
        endReason: sim.endReason || proto.MobaEndReason.MobaEndNexusDestroyed,
        finalStateHash: sim.computeStateHash() >>> 0,
        stats,
      }).finish(),
    )
  }

  function sendMobaChat(channel: proto.ChatChannel, content: string) {
    const trimmed = content.trim()
    if (!trimmed) {
      return
    }
    gameStore.sendProto(
      proto.MsgId.MsgChatSendReq,
      proto.ChatSendReq.encode({ channel, content: trimmed }).finish(),
    )
  }

  function requestReplayList() {
    replayLoading.value = true
    replayError.value = ''
    selectedReplay.value = null
    replayPlayResp.value = null
    gameStore.sendProto(proto.MsgId.MsgMobaReplayListReq, proto.MobaReplayListReq.encode({}).finish())
  }

  function openReplay(summary: ProtoView<proto.IMobaReplaySummary>) {
    selectedReplay.value = summary
    replayLoading.value = true
    replayError.value = ''
    replayPlayResp.value = null
    gameStore.sendProto(
      proto.MsgId.MsgMobaReplayPlayReq,
      proto.MobaReplayPlayReq.encode({ replayId: summary.replayId as any }).finish(),
    )
  }

  function openReplayById(replayId: string) {
    replayLoading.value = true
    replayError.value = ''
    replayPlayResp.value = null
    gameStore.sendProto(
      proto.MsgId.MsgMobaReplayPlayReq,
      proto.MobaReplayPlayReq.encode({ replayId: replayId as any }).finish(),
    )
  }

  function closeReplay() {
    selectedReplay.value = null
    replayPlayResp.value = null
    replayError.value = ''
    replayLoading.value = false
  }

  function exitMobaToLobby() {
    resetBattleState()
    gameStore.activeGameType = proto.GameType.GameUnknown
    gameStore.stage = 'lobby'
  }

  // ==================== 逻辑核初始化与追帧消费 ====================

  function toMatchInitInput(protoInit: ProtoView<proto.IMobaMatchInitInfo>): MatchInitInput {
    return {
      roomId: String(protoInit.roomId ?? '0'),
      replayId: String(protoInit.replayId ?? '0'),
      modeType: Number(protoInit.modeType ?? 1),
      aiDifficulty: Number(protoInit.aiDifficulty ?? 2),
      matchSeed: Number(protoInit.matchSeed ?? 1),
      tickMs: Number(protoInit.tickMs ?? 50),
      seats: (protoInit.seats ?? []).map((s) => ({
        seat: Number(s.seat ?? 0),
        team: Number(s.team ?? 1),
        roleSlot: Number(s.roleSlot ?? 1),
        isBot: Boolean(s.isBot),
        playerId: String(s.playerId ?? '0'),
        nickname: String(s.nickname ?? 'AI'),
        heroId: Number(s.heroId ?? 101),
        summonerD: Number(s.summonerD ?? 1),
        summonerF: Number(s.summonerF ?? 2),
      })),
    }
  }

  function startSimulationFromInit(protoInit: ProtoView<proto.IMobaMatchInitInfo>, isReconnect: boolean, targetFrame = 0) {
    const init = toMatchInitInput(protoInit)
    roomId.value = init.roomId
    modeType.value = init.modeType
    simulation.value = new MobaSimulation(init)
    currentFrameIndex.value = -1
    serverFrameIndex.value = targetFrame
    pendingFrameQueue.length = 0
    catchupSparseMap.clear()
    desyncDetected.value = false
    resultReported.value = false
    gameOverData.value = null
    surrenderState.value = null
    phase.value = 'battle'
    gameStore.activeGameType = proto.GameType.GameMoba
    gameStore.stage = 'room'

    if (isReconnect && targetFrame > 0) {
      catchingUp.value = true
      catchupProgressPct.value = 0
      catchupTargetFrame = targetFrame
      catchupNextFrom = 0
      catchupHistoryDone = false
      requestSyncFrames(0, 1200)
    } else {
      catchingUp.value = false
      catchupHistoryDone = true
    }
  }

  // 在 60fps 渲染循环中调用：追帧模式每帧步进 80 逻辑帧；正常模式逐帧消费服务端下发帧
  function drainSimulationFrames(maxStepsThisRender: number): number {
    const sim = simulation.value
    if (!sim || phase.value !== 'battle') {
      return 0
    }

    if (catchingUp.value) {
      let stepped = 0
      const budget = 160
      // 历史分页全部拉完后，后续实时推送帧均已落在 catchupSparseMap 中，可直接追平至最新 catchupTargetFrame
      const safeLimit = catchupHistoryDone
        ? catchupTargetFrame
        : Math.min(catchupTargetFrame, catchupNextFrom - 1)
      while (stepped < budget && sim.frameIndex < safeLimit && sim.winnerTeam === 0) {
        const nextIdx = sim.frameIndex + 1
        const sparse = catchupSparseMap.get(nextIdx)
        sim.stepFrame(sparse ?? { frameIndex: nextIdx, cmds: [] }, false)
        currentFrameIndex.value = sim.frameIndex
        stepped++
      }
      if (catchupTargetFrame > 0) {
        catchupProgressPct.value = Math.min(99, Math.round((Math.max(0, sim.frameIndex) / catchupTargetFrame) * 100))
      }
      // 追平至服务端最新实时帧后无缝切回实时 20Hz
      if (catchupHistoryDone && (sim.frameIndex >= catchupTargetFrame || sim.winnerTeam !== 0)) {
        catchingUp.value = false
        catchupProgressPct.value = 100
        catchupSparseMap.clear()
      }
      return stepped
    }

    let stepped = 0
    while (pendingFrameQueue.length > 0 && stepped < maxStepsThisRender) {
      const nextFrame = pendingFrameQueue.shift()!
      if (nextFrame.frameIndex <= sim.frameIndex) {
        continue
      }
      // 补齐偶发空帧间隔
      while (sim.frameIndex + 1 < nextFrame.frameIndex) {
        sim.stepFrame({ frameIndex: sim.frameIndex + 1, cmds: [] }, false)
      }
      sim.stepFrame(nextFrame, true)
      currentFrameIndex.value = sim.frameIndex
      stepped++

      // 每 2 秒（40 帧）上报状态哈希
      if (sim.frameIndex > 0 && sim.frameIndex % 40 === 0) {
        reportStateHash(sim.frameIndex, sim.computeStateHash())
      }
      // 检测到终局（推水晶或 25min 强判）立即上报服务端
      if (sim.winnerTeam !== 0 && !resultReported.value) {
        reportBattleResult(sim)
        break
      }
    }
    return stepped
  }

  // ==================== 下行协议监听注册 ====================

  function handleMessage(msgId: number, body: Uint8Array) {
    const M = proto.MsgId
    switch (msgId) {
      case M.MsgMobaModeInfoResp: {
        modeInfoLoading.value = false
        const resp = decodeView(proto.MobaModeInfoResp, body)
        if (resp.code === proto.ErrorCode.ErrOk) {
          modes.value = resp.modes ?? []
          botRewardRemaining.value = Number(resp.botRewardRemaining ?? 0)
          pvpQueueSize.value = Number(resp.pvpQueueSize ?? 0)
        }
        break
      }
      case M.MsgMobaStartBotResp: {
        entryActionLoading.value = ''
        const resp = decodeView(proto.MobaStartBotResp, body)
        if (resp.code !== proto.ErrorCode.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }
      case M.MsgMobaMatchStartResp: {
        entryActionLoading.value = ''
        const resp = decodeView(proto.MobaMatchStartResp, body)
        if (resp.code === proto.ErrorCode.ErrOk) {
          matching.value = true
          pvpQueueSize.value = Number(resp.queueSize ?? 1)
          gameStore.showToast(`已进入 5v5 真人匹配队列 (${pvpQueueSize.value}/10)`)
        } else {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }
      case M.MsgMobaMatchCancelResp: {
        const resp = decodeView(proto.MobaMatchCancelResp, body)
        if (resp.code === proto.ErrorCode.ErrOk) {
          matching.value = false
          gameStore.showToast('已取消 5v5 匹配，入场豆已全额退还')
        } else {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }
      case M.MsgMobaCustomCreateResp: {
        entryActionLoading.value = ''
        const resp = decodeView(proto.MobaCustomCreateResp, body)
        if (resp.code === proto.ErrorCode.ErrOk && resp.lobby) {
          customLobby.value = resp.lobby
          roomId.value = String(resp.lobby.lobbyId ?? '')
          roomChats.value = resp.lobby.chats ?? []
          phase.value = 'custom_lobby'
          gameStore.activeGameType = proto.GameType.GameMoba
          gameStore.stage = 'room'
        } else {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }
      case M.MsgMobaCustomInviteResp: {
        const resp = decodeView(proto.MobaCustomInviteResp, body)
        if (resp.code === proto.ErrorCode.ErrOk) {
          gameStore.showToast('已向好友发送 5v5 约战邀请')
        } else {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }
      case M.MsgMobaCustomJoinResp: {
        entryActionLoading.value = ''
        const resp = decodeView(proto.MobaCustomJoinResp, body)
        if (resp.code === proto.ErrorCode.ErrOk && resp.lobby) {
          customLobby.value = resp.lobby
          roomId.value = String(resp.lobby.lobbyId ?? '')
          roomChats.value = resp.lobby.chats ?? []
          phase.value = 'custom_lobby'
          gameStore.activeGameType = proto.GameType.GameMoba
          gameStore.stage = 'room'
        } else {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }
      case M.MsgMobaCustomLeaveResp: {
        const resp = decodeView(proto.MobaCustomLeaveResp, body)
        if (resp.code === proto.ErrorCode.ErrOk) {
          exitMobaToLobby()
        }
        break
      }
      case M.MsgMobaCustomSwitchSeatResp:
      case M.MsgMobaCustomSettingResp:
      case M.MsgMobaCustomStartResp:
      case M.MsgMobaPickHeroResp:
      case M.MsgMobaSurrenderResp: {
        const resp =
          msgId === M.MsgMobaCustomSwitchSeatResp
            ? decodeView(proto.MobaCustomSwitchSeatResp, body)
            : msgId === M.MsgMobaCustomSettingResp
              ? decodeView(proto.MobaCustomSettingResp, body)
              : msgId === M.MsgMobaCustomStartResp
                ? decodeView(proto.MobaCustomStartResp, body)
                : msgId === M.MsgMobaPickHeroResp
                  ? decodeView(proto.MobaPickHeroResp, body)
                  : decodeView(proto.MobaSurrenderResp, body)
        if (resp.code !== proto.ErrorCode.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }
      case M.MsgMobaCustomInvitePush: {
        incomingInvite.value = decodeView(proto.MobaCustomInvitePush, body)
        break
      }
      case M.MsgMobaCustomLobbyPush: {
        const push = decodeView(proto.MobaCustomLobbyPush, body)
        if (push.disbanded) {
          if (push.notice) {
            gameStore.showToast(push.notice, true)
          }
          exitMobaToLobby()
        } else if (push.lobby) {
          customLobby.value = push.lobby
          if (push.notice) {
            gameStore.showToast(push.notice)
          }
        }
        break
      }
      case M.MsgMobaMatchSuccessPush: {
        entryActionLoading.value = ''
        const push = decodeView(proto.MobaMatchSuccessPush, body)
        matching.value = false
        customLobby.value = null
        roomId.value = String(push.roomId ?? '')
        modeType.value = Number(push.modeType ?? 1)
        mySeat.value = Number(push.mySeat ?? 0)
        myTeam.value = Number(push.myTeam ?? 1)
        phase.value = 'hero_select'
        gameStore.activeGameType = proto.GameType.GameMoba
        gameStore.stage = 'room'
        break
      }
      case M.MsgMobaHeroSelectPush: {
        const push = decodeView(proto.MobaHeroSelectPush, body)
        roomId.value = String(push.roomId ?? '')
        modeType.value = Number(push.modeType ?? 1)
        mySeat.value = Number(push.mySeat ?? 0)
        myTeam.value = Number(push.myTeam ?? 1)
        selectDeadlineMs.value = Number(push.deadlineMs ?? Date.now() + 25000)
        selectAllies.value = push.allies ?? []
        phase.value = 'hero_select'
        gameStore.activeGameType = proto.GameType.GameMoba
        gameStore.stage = 'room'
        break
      }
      case M.MsgMobaLoadingPush: {
        const push = decodeView(proto.MobaLoadingPush, body)
        roomId.value = String(push.roomId ?? '')
        modeType.value = Number(push.modeType ?? 1)
        mySeat.value = Number(push.mySeat ?? 0)
        myTeam.value = Number(push.myTeam ?? 1)
        loadDeadlineMs.value = Number(push.deadlineMs ?? Date.now() + 15000)
        loadSeats.value = push.seats ?? []
        phase.value = 'loading'
        gameStore.activeGameType = proto.GameType.GameMoba
        gameStore.stage = 'room'
        break
      }
      case M.MsgMobaBattleStartPush: {
        const push = decodeView(proto.MobaBattleStartPush, body)
        if (push.matchInit) {
          startSimulationFromInit(push.matchInit, false, 0)
        }
        break
      }
      case M.MsgMobaReconnectInitPush: {
        const push = decodeView(proto.MobaReconnectInitPush, body)
        mySeat.value = Number(push.mySeat ?? 0)
        myTeam.value = Number(push.myTeam ?? 1)
        roomChats.value = push.roomChats ?? []
        teamChats.value = push.teamChats ?? []
        if (push.matchInit) {
          startSimulationFromInit(push.matchInit, true, Number(push.currentServerFrame ?? 0))
        }
        break
      }
      case M.MsgMobaFramePush: {
        const push = decodeView(proto.MobaFramePush, body)
        if (!push.frame) {
          break
        }
        const fData: FrameDataInput = {
          frameIndex: Number(push.frame.frameIndex ?? 0),
          cmds: (push.frame.cmds ?? []).map((c) => ({
            seat: Number(c.seat ?? 0),
            cmdType: Number(c.cmdType ?? 0),
            param1: Number(c.param1 ?? 0),
            param2: Number(c.param2 ?? 0),
            param3: Number(c.param3 ?? 0),
          })),
        }
        serverFrameIndex.value = fData.frameIndex
        if (catchingUp.value) {
          if (fData.cmds.length > 0) {
            catchupSparseMap.set(fData.frameIndex, fData)
          }
          catchupTargetFrame = Math.max(catchupTargetFrame, fData.frameIndex)
        } else {
          pendingFrameQueue.push(fData)
        }
        break
      }
      case M.MsgMobaSyncFramesResp: {
        const resp = decodeView(proto.MobaSyncFramesResp, body)
        if (resp.code !== proto.ErrorCode.ErrOk) {
          catchingUp.value = false
          break
        }
        for (const f of resp.frames ?? []) {
          const fIdx = Number(f.frameIndex ?? 0)
          catchupSparseMap.set(fIdx, {
            frameIndex: fIdx,
            cmds: (f.cmds ?? []).map((c) => ({
              seat: Number(c.seat ?? 0),
              cmdType: Number(c.cmdType ?? 0),
              param1: Number(c.param1 ?? 0),
              param2: Number(c.param2 ?? 0),
              param3: Number(c.param3 ?? 0),
            })),
          })
        }
        const coveredTo = Number(resp.coveredToFrame ?? 0)
        catchupNextFrom = Math.max(catchupNextFrom, coveredTo + 1)
        catchupTargetFrame = Math.max(catchupTargetFrame, Number(resp.currentServerFrame ?? 0))
        if (resp.hasMore) {
          requestSyncFrames(catchupNextFrom, 1200)
        } else {
          catchupHistoryDone = true
        }
        break
      }
      case M.MsgMobaPlayerStatusPush: {
        const push = decodeView(proto.MobaPlayerStatusPush, body)
        seatStatusMap.value = {
          ...seatStatusMap.value,
          [Number(push.seat ?? 0)]: {
            online: Boolean(push.online),
            aiTakeover: Boolean(push.aiTakeover),
          },
        }
        break
      }
      case M.MsgMobaSurrenderPush: {
        const push = decodeView(proto.MobaSurrenderPush, body)
        surrenderState.value = push
        if (push.finished && !push.passed) {
          gameStore.showToast('投降投票未通过（60 秒冷却）')
          setTimeout(() => {
            if (surrenderState.value?.finished) {
              surrenderState.value = null
            }
          }, 2500)
        }
        break
      }
      case M.MsgMobaDesyncWarnPush: {
        desyncDetected.value = true
        break
      }
      case M.MsgMobaGameOverPush: {
        gameOverData.value = decodeView(proto.MobaGameOverPush, body)
        break
      }
      case M.MsgChatMessagePush: {
        if (gameStore.activeGameType !== proto.GameType.GameMoba) {
          break
        }
        const push = decodeView(proto.ChatMessagePush, body)
        if (!push.message) {
          break
        }
        if (push.message.channel === proto.ChatChannel.ChatTeam) {
          teamChats.value = [...teamChats.value.slice(-49), push.message]
        } else if (push.message.channel === proto.ChatChannel.ChatRoom) {
          roomChats.value = [...roomChats.value.slice(-49), push.message]
        }
        break
      }
      case M.MsgMobaReplayListResp: {
        replayLoading.value = false
        const resp = decodeView(proto.MobaReplayListResp, body)
        if (resp.code === proto.ErrorCode.ErrOk) {
          replayList.value = resp.replays ?? []
        } else {
          replayError.value = errorCodeText(resp.code)
        }
        break
      }
      case M.MsgMobaReplayPlayResp: {
        replayLoading.value = false
        const resp = decodeView(proto.MobaReplayPlayResp, body)
        if (resp.code === proto.ErrorCode.ErrOk) {
          replayPlayResp.value = resp
        } else {
          replayError.value = errorCodeText(resp.code)
        }
        break
      }
      default:
        break
    }
  }

  gameStore.registerMessageListener(handleMessage)
  gameStore.registerResetListener(resetAll)

  return {
    modes,
    botRewardRemaining,
    pvpQueueSize,
    matching,
    modeInfoLoading,
    entryActionLoading,
    customLobby,
    incomingInvite,
    phase,
    roomId,
    modeType,
    mySeat,
    myTeam,
    selectDeadlineMs,
    selectAllies,
    loadDeadlineMs,
    loadSeats,
    simulation,
    currentFrameIndex,
    serverFrameIndex,
    catchingUp,
    catchupProgressPct,
    desyncDetected,
    surrenderState,
    gameOverData,
    roomChats,
    teamChats,
    seatStatusMap,
    replayList,
    replayLoading,
    replayError,
    selectedReplay,
    replayPlayResp,
    isActiveInMoba,
    requestModeInfo,
    startBotGame,
    startPvpMatch,
    cancelPvpMatch,
    createCustomLobby,
    inviteFriendToCustom,
    joinCustomLobby,
    leaveCustomLobby,
    switchCustomSeat,
    updateCustomSetting,
    startCustomMatch,
    pickHero,
    reportLoadProgress,
    sendFrameCmd,
    sendSurrender,
    sendMobaChat,
    requestReplayList,
    openReplay,
    openReplayById,
    closeReplay,
    exitMobaToLobby,
    drainSimulationFrames,
    toMatchInitInput,
  }
})
