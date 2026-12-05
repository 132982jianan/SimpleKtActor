import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { proto } from '../proto/game_proto'
import { decodeView, type ProtoView } from '../net/protoView'
import { errorCodeText } from '../net/errorText'
import { useGameStore } from './gameStore'
import {
  canBeat,
  findBeatCandidates,
  identifyForContext,
  patternLabel,
  sortCardsDesc,
  type DdzPatternResult,
} from '../utils/ddzRules'

export const useDdzStore = defineStore('ddz', () => {
  const gameStore = useGameStore()

  // ==================== 场次与匹配状态 ====================
  const tiers = ref<ProtoView<proto.IDdzTierInfo>[]>([])
  const tiersLoading = ref(false)
  const matching = ref(false)
  const matchingTierId = ref(0)
  const matchingQueueSize = ref(0)

  // ==================== 斗地主牌桌状态 ====================
  const roomId = ref('')
  const tierId = ref(0)
  const tierName = ref('')
  const baseScore = ref('10')
  const maxMultiplier = ref(32)
  const phase = ref<number>(proto.DdzPhase.DdzPhaseUnknown)
  const redealCount = ref(0)
  const mySeat = ref(0)
  const myCards = ref<number[]>([])
  const seats = ref<ProtoView<proto.IDdzSeatInfo>[]>([])
  const landlordSeat = ref(-1)
  const bottomCards = ref<number[]>([])
  const highestBid = ref(0)
  const multiplier = ref(1)
  const bombCount = ref(0)
  const currentTurnSeat = ref(-1)
  const turnDeadlinePerf = ref(0)
  const turnRemainSec = ref(0)
  const lastPlaySeat = ref(-1)
  const lastPlay = ref<ProtoView<proto.IDdzCardPlay> | null>(null)
  const seatLastActions = ref<Record<number, ProtoView<proto.IDdzSeatLastAction>>>({})
  const selectedCards = ref<number[]>([])
  const effectBanner = ref('')
  const gameOverData = ref<ProtoView<proto.IDdzGameOverPush> | null>(null)

  let hintCandidates: number[][] = []
  let hintCursor = 0
  let countdownTimer: number | null = null
  let effectTimer: number | null = null

  // ==================== 斗地主历史回放状态 ====================
  const replayGames = ref<ProtoView<proto.IDdzReplaySummary>[]>([])
  const selectedReplay = ref<ProtoView<proto.IDdzReplaySummary> | null>(null)
  const replayPlayResp = ref<ProtoView<proto.IDdzReplayPlayResp> | null>(null)
  const replayLoading = ref(false)
  const replayError = ref('')
  let replayVisible = false

  // ==================== 派生计算属性 ====================
  const matchingTierName = computed(() => {
    const found = tiers.value.find((t) => t.tierId === matchingTierId.value)
    return found?.name || (matchingTierId.value ? `场次 ${matchingTierId.value}` : '')
  })

  const mySeatInfo = computed(() => seats.value.find((s) => s.seat === mySeat.value) || null)
  const rightSeatIndex = computed(() => (mySeat.value + 1) % 3)
  const leftSeatIndex = computed(() => (mySeat.value + 2) % 3)
  const rightSeatInfo = computed(() => seats.value.find((s) => s.seat === rightSeatIndex.value) || null)
  const leftSeatInfo = computed(() => seats.value.find((s) => s.seat === leftSeatIndex.value) || null)

  const isMyTurn = computed(() => {
    return (
      phase.value !== proto.DdzPhase.DdzPhaseFinished &&
      currentTurnSeat.value === mySeat.value
    )
  })

  const isMyTrustee = computed(() => !!mySeatInfo.value?.trustee)

  const mustLead = computed(() => {
    return lastPlaySeat.value === -1 || lastPlaySeat.value === mySeat.value
  })

  const activeLastPattern = computed<DdzPatternResult | null>(() => {
    if (mustLead.value || !lastPlay.value || !lastPlay.value.cards?.length) {
      return null
    }
    return {
      patternType: lastPlay.value.patternType || 0,
      mainRank: lastPlay.value.mainRank || 0,
      chainLength: lastPlay.value.chainLength || 1,
      cards: [...lastPlay.value.cards],
    }
  })

  const selectedPattern = computed<DdzPatternResult | null>(() => {
    if (!selectedCards.value.length) return null
    return identifyForContext(selectedCards.value, activeLastPattern.value)
  })

  const canPlaySelected = computed(() => {
    if (!isMyTurn.value || phase.value !== proto.DdzPhase.DdzPhasePlaying) return false
    const pat = selectedPattern.value
    if (!pat) return false
    if (!activeLastPattern.value) return true
    return canBeat(pat, activeLastPattern.value)
  })

  const selectedPatternHint = computed(() => {
    if (!selectedCards.value.length) return ''
    const pat = selectedPattern.value
    if (!pat) return '牌型不合法'
    const name = patternLabel(pat.patternType)
    if (activeLastPattern.value && !canBeat(pat, activeLastPattern.value)) {
      return `${name} · 无法压过上家`
    }
    return name
  })

  function setTurnCountdown(remainMs: number) {
    if (remainMs <= 0) {
      turnDeadlinePerf.value = 0
      turnRemainSec.value = 0
      return
    }
    turnDeadlinePerf.value = performance.now() + remainMs
    turnRemainSec.value = Math.ceil(remainMs / 1000)
    if (countdownTimer === null) {
      countdownTimer = window.setInterval(() => {
        if (turnDeadlinePerf.value <= 0) {
          turnRemainSec.value = 0
          return
        }
        const left = turnDeadlinePerf.value - performance.now()
        turnRemainSec.value = left > 0 ? Math.ceil(left / 1000) : 0
      }, 250)
    }
  }

  function showEffect(text: string) {
    effectBanner.value = text
    if (effectTimer !== null) window.clearTimeout(effectTimer)
    effectTimer = window.setTimeout(() => {
      effectBanner.value = ''
      effectTimer = null
    }, 1800)
  }

  function resetSelection() {
    selectedCards.value = []
    hintCandidates = []
    hintCursor = 0
  }

  function resetAll() {
    matching.value = false
    matchingTierId.value = 0
    matchingQueueSize.value = 0
    roomId.value = ''
    phase.value = proto.DdzPhase.DdzPhaseUnknown
    myCards.value = []
    seats.value = []
    bottomCards.value = []
    landlordSeat.value = -1
    lastPlaySeat.value = -1
    lastPlay.value = null
    seatLastActions.value = {}
    gameOverData.value = null
    effectBanner.value = ''
    resetSelection()
    closeReplay()
    if (countdownTimer !== null) {
      window.clearInterval(countdownTimer)
      countdownTimer = null
    }
  }

  // ==================== 客户端上行操作 ====================
  function requestTierList() {
    tiersLoading.value = true
    gameStore.sendProto(proto.MsgId.MsgDdzTierListReq)
  }

  function startMatch(targetTierId: number) {
    const body = proto.DdzMatchStartReq.encode(
      proto.DdzMatchStartReq.fromObject({ tierId: targetTierId }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgDdzMatchStartReq, body)
  }

  function cancelMatch() {
    gameStore.sendProto(proto.MsgId.MsgDdzMatchCancelReq)
  }

  function sendBid(score: number) {
    const body = proto.DdzBidReq.encode(
      proto.DdzBidReq.fromObject({ score }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgDdzBidReq, body)
  }

  function playSelectedCards() {
    if (!canPlaySelected.value) {
      gameStore.showToast(selectedPatternHint.value || '请选择合法牌型', true)
      return
    }
    const body = proto.DdzPlayReq.encode(
      proto.DdzPlayReq.fromObject({ cards: [...selectedCards.value] }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgDdzPlayReq, body)
  }

  function sendPass() {
    if (mustLead.value) {
      gameStore.showToast('当前您拥有牌权，必须出牌', true)
      return
    }
    gameStore.sendProto(proto.MsgId.MsgDdzPassReq)
    resetSelection()
  }

  function toggleTrustee(enabled: boolean) {
    const body = proto.DdzTrusteeReq.encode(
      proto.DdzTrusteeReq.fromObject({ enabled }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgDdzTrusteeReq, body)
  }

  function toggleCard(cardId: number) {
    const idx = selectedCards.value.indexOf(cardId)
    if (idx >= 0) {
      selectedCards.value = selectedCards.value.filter((c) => c !== cardId)
    } else {
      selectedCards.value = [...selectedCards.value, cardId]
    }
  }

  function setCardsSelected(cardIds: number[], shouldSelect: boolean) {
    const next = new Set(selectedCards.value)
    for (const c of cardIds) {
      if (shouldSelect) next.add(c)
      else next.delete(c)
    }
    selectedCards.value = [...next]
  }

  function applyHint() {
    if (!isMyTurn.value || phase.value !== proto.DdzPhase.DdzPhasePlaying) return
    if (!hintCandidates.length) {
      hintCandidates = findBeatCandidates(myCards.value, activeLastPattern.value)
      hintCursor = 0
    }
    if (!hintCandidates.length) {
      gameStore.showToast('没有能压过上家的牌，请点击「不出」', true)
      return
    }
    selectedCards.value = [...hintCandidates[hintCursor % hintCandidates.length]]
    hintCursor = (hintCursor + 1) % hintCandidates.length
  }

  function leaveFinishedRoom(rematch = false) {
    const previousTierId = tierId.value
    roomId.value = ''
    phase.value = proto.DdzPhase.DdzPhaseUnknown
    gameOverData.value = null
    resetSelection()
    gameStore.activeGameType = proto.GameType.GameUnknown
    gameStore.stage = 'lobby'
    gameStore.requestRankList(gameStore.rankType)
    if (rematch && previousTierId > 0) {
      startMatch(previousTierId)
    }
  }

  // ==================== 历史回放操作 ====================
  function closeReplay() {
    replayVisible = false
    replayGames.value = []
    selectedReplay.value = null
    replayPlayResp.value = null
    replayLoading.value = false
    replayError.value = ''
  }

  function requestReplayList() {
    replayVisible = true
    selectedReplay.value = null
    replayPlayResp.value = null
    replayError.value = ''
    replayLoading.value = true
    gameStore.sendProto(proto.MsgId.MsgDdzReplayListReq)
  }

  function openReplay(game: ProtoView<proto.IDdzReplaySummary>) {
    selectedReplay.value = game
    replayPlayResp.value = null
    replayError.value = ''
    replayLoading.value = true
    const body = proto.DdzReplayPlayReq.encode(
      proto.DdzReplayPlayReq.fromObject({ replayId: game.replayId }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgDdzReplayPlayReq, body)
  }

  function expireReplays(now: number) {
    if (!replayVisible) return
    if (replayGames.value.some((g) => Number(g.expiresAt) <= now)) {
      replayGames.value = replayGames.value.filter((g) => Number(g.expiresAt) > now)
    }
    if (selectedReplay.value && Number(selectedReplay.value.expiresAt) <= now) {
      selectedReplay.value = null
      replayPlayResp.value = null
      replayLoading.value = false
      replayError.value = '该牌局已满 72 小时，无法继续回放。'
    }
  }

  // ==================== 下行协议处理 ====================
  function handleIncoming(msgId: number, body: Uint8Array) {
    const M = proto.MsgId
    const E = proto.ErrorCode
    switch (msgId) {
      case M.MsgDdzTierListResp: {
        tiersLoading.value = false
        const resp = decodeView(proto.DdzTierListResp, body)
        if (resp.code === E.ErrOk) {
          tiers.value = resp.tiers || []
        } else {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgDdzMatchStartResp: {
        const resp = decodeView(proto.DdzMatchStartResp, body)
        if (resp.code === E.ErrOk) {
          matching.value = true
          matchingTierId.value = resp.tierId || 0
          matchingQueueSize.value = resp.queueSize || 1
          gameStore.showToast(`已加入斗地主${matchingTierName.value}匹配队列`)
        } else {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgDdzMatchCancelResp: {
        const resp = decodeView(proto.DdzMatchCancelResp, body)
        matching.value = false
        matchingTierId.value = 0
        matchingQueueSize.value = 0
        if (resp.code === E.ErrOk) {
          gameStore.showToast('已取消斗地主匹配')
        } else {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgDdzMatchSuccessPush: {
        const push = decodeView(proto.DdzMatchSuccessPush, body)
        matching.value = false
        matchingTierId.value = 0
        matchingQueueSize.value = 0
        roomId.value = push.roomId || ''
        tierId.value = push.tierId || 0
        tierName.value = push.tierName || ''
        mySeat.value = push.mySeat ?? 0
        gameOverData.value = null
        gameStore.activeGameType = proto.GameType.GameDdz
        gameStore.stage = 'room'
        gameStore.showToast(`匹配成功！进入斗地主 · ${push.tierName}`)
        break
      }

      case M.MsgDdzRoomSnapshotPush: {
        const snap = decodeView(proto.DdzRoomSnapshotPush, body)
        const isRedeal = roomId.value === snap.roomId && (snap.redealCount ?? 0) > redealCount.value
        roomId.value = snap.roomId || ''
        tierId.value = snap.tierId || 0
        tierName.value = snap.tierName || ''
        baseScore.value = String(snap.baseScore ?? 10)
        maxMultiplier.value = snap.maxMultiplier || 32
        phase.value = snap.phase ?? proto.DdzPhase.DdzPhaseBidding
        redealCount.value = snap.redealCount || 0
        mySeat.value = snap.mySeat ?? 0
        myCards.value = sortCardsDesc(snap.myCards || [])
        seats.value = snap.seats || []
        landlordSeat.value = snap.landlordSeat ?? -1
        bottomCards.value = snap.bottomCards ? [...snap.bottomCards] : []
        highestBid.value = snap.highestBid || 0
        multiplier.value = snap.multiplier || 1
        bombCount.value = snap.bombCount || 0
        currentTurnSeat.value = snap.currentTurnSeat ?? -1
        setTurnCountdown(Number(snap.turnRemainMs || 0))
        lastPlaySeat.value = snap.lastPlaySeat ?? -1
        lastPlay.value = snap.lastPlay && snap.lastPlay.cards?.length ? snap.lastPlay : null
        const actionMap: Record<number, ProtoView<proto.IDdzSeatLastAction>> = {}
        for (const act of snap.seatLastActions || []) {
          actionMap[act.seat ?? 0] = act
        }
        seatLastActions.value = actionMap
        gameStore.roomChats = snap.recentChats || []
        gameStore.activeGameType = proto.GameType.GameDdz
        gameStore.stage = 'room'
        resetSelection()
        if (isRedeal) {
          showEffect('流局重发！')
        }
        break
      }

      case M.MsgDdzBidResp: {
        const resp = decodeView(proto.DdzBidResp, body)
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgDdzBidPush: {
        const push = decodeView(proto.DdzBidPush, body)
        const seat = push.seat ?? 0
        seats.value = seats.value.map((s) =>
          s.seat === seat ? { ...s, bidScore: push.bidScore ?? 0 } : s,
        )
        seatLastActions.value = {
          ...seatLastActions.value,
          [seat]: {
            seat,
            kind: proto.DdzLastActionKind.DdzActionBid,
            bidScore: push.bidScore ?? 0,
            play: null,
          },
        }
        highestBid.value = push.highestBid ?? highestBid.value
        currentTurnSeat.value = push.nextTurnSeat ?? -1
        setTurnCountdown(Number(push.turnRemainMs || 0))
        break
      }

      case M.MsgDdzLandlordDecidedPush: {
        const push = decodeView(proto.DdzLandlordDecidedPush, body)
        landlordSeat.value = push.landlordSeat ?? -1
        highestBid.value = push.bidScore || 1
        multiplier.value = push.multiplier || 1
        bottomCards.value = push.bottomCards ? [...push.bottomCards] : []
        phase.value = proto.DdzPhase.DdzPhasePlaying
        currentTurnSeat.value = push.currentTurnSeat ?? landlordSeat.value
        lastPlaySeat.value = -1
        lastPlay.value = null
        seatLastActions.value = {}
        seats.value = seats.value.map((s) => ({
          ...s,
          isLandlord: s.seat === landlordSeat.value,
          cardCount: s.seat === landlordSeat.value ? (push.landlordCardCount || 20) : s.cardCount,
        }))
        if (mySeat.value === landlordSeat.value && push.bottomCards?.length) {
          myCards.value = sortCardsDesc([...myCards.value, ...push.bottomCards])
        }
        setTurnCountdown(Number(push.turnRemainMs || 0))
        resetSelection()
        const lordName = seats.value.find((s) => s.seat === landlordSeat.value)?.brief?.nickname || '玩家'
        showEffect(`${lordName} 成为地主 (${push.bidScore}分)`)
        break
      }

      case M.MsgDdzPlayResp: {
        const resp = decodeView(proto.DdzPlayResp, body)
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgDdzPassResp: {
        const resp = decodeView(proto.DdzPassResp, body)
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgDdzPlayPush: {
        const push = decodeView(proto.DdzPlayPush, body)
        const seat = push.seat ?? 0
        const nextSeat = push.nextTurnSeat ?? -1
        multiplier.value = push.multiplier || multiplier.value
        bombCount.value = push.bombCount ?? bombCount.value
        seats.value = seats.value.map((s) =>
          s.seat === seat ? { ...s, cardCount: push.remainCardCount ?? s.cardCount } : s,
        )

        const nextActions = { ...seatLastActions.value }
        if (push.isPass) {
          nextActions[seat] = {
            seat,
            kind: proto.DdzLastActionKind.DdzActionPass,
            bidScore: 0,
            play: null,
          }
        } else if (push.play) {
          nextActions[seat] = {
            seat,
            kind: proto.DdzLastActionKind.DdzActionPlay,
            bidScore: 0,
            play: push.play,
          }
          lastPlaySeat.value = seat
          lastPlay.value = push.play
          if (seat === mySeat.value && push.play.cards?.length) {
            const playedSet = new Set(push.play.cards)
            myCards.value = myCards.value.filter((c) => !playedSet.has(c))
            resetSelection()
          }
          const pt = push.play.patternType
          if (pt === proto.DdzPatternType.DdzPatternRocket) {
            showEffect('王炸！倍数 ×2')
          } else if (pt === proto.DdzPatternType.DdzPatternBomb) {
            showEffect('炸弹！倍数 ×2')
          } else if (
            pt === proto.DdzPatternType.DdzPatternAirplane ||
            pt === proto.DdzPatternType.DdzPatternAirplaneWithSingle ||
            pt === proto.DdzPatternType.DdzPatternAirplaneWithPair
          ) {
            showEffect('飞机起飞！')
          } else if (pt === proto.DdzPatternType.DdzPatternStraight) {
            showEffect('顺子！')
          } else if (pt === proto.DdzPatternType.DdzPatternDoubleStraight) {
            showEffect('连对！')
          }
        }

        if (push.newRound) {
          lastPlaySeat.value = -1
          lastPlay.value = null
        }
        if (nextSeat >= 0) {
          delete nextActions[nextSeat]
        }
        seatLastActions.value = nextActions
        currentTurnSeat.value = nextSeat
        hintCandidates = []
        hintCursor = 0
        setTurnCountdown(Number(push.turnRemainMs || 0))
        break
      }

      case M.MsgDdzTrusteeResp: {
        const resp = decodeView(proto.DdzTrusteeResp, body)
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgDdzTrusteePush: {
        const push = decodeView(proto.DdzTrusteePush, body)
        const seat = push.seat ?? 0
        seats.value = seats.value.map((s) =>
          s.seat === seat ? { ...s, trustee: !!push.trustee } : s,
        )
        if (seat === mySeat.value) {
          gameStore.showToast(push.trustee ? '已开启智能托管代打' : '已取消托管，恢复手动出牌')
        }
        break
      }

      case M.MsgDdzPlayerStatusPush: {
        const push = decodeView(proto.DdzPlayerStatusPush, body)
        const seat = push.seat ?? 0
        seats.value = seats.value.map((s) =>
          s.seat === seat ? { ...s, online: !!push.online } : s,
        )
        break
      }

      case M.MsgDdzGameOverPush: {
        const push = decodeView(proto.DdzGameOverPush, body)
        phase.value = proto.DdzPhase.DdzPhaseFinished
        currentTurnSeat.value = -1
        setTurnCountdown(0)
        gameOverData.value = push
        if (push.springType === proto.DdzSpringType.DdzSpringLandlord) {
          showEffect('春天！倍数 ×2')
        } else if (push.springType === proto.DdzSpringType.DdzSpringFarmer) {
          showEffect('反春！倍数 ×2')
        }
        break
      }

      case M.MsgDdzReplayListResp: {
        if (!replayVisible || selectedReplay.value) break
        const resp = decodeView(proto.DdzReplayListResp, body)
        replayLoading.value = false
        if (resp.code !== E.ErrOk) {
          replayError.value = errorCodeText(resp.code)
          break
        }
        replayGames.value = (resp.games || []).filter((g) => Number(g.expiresAt) > gameStore.serverTimeMillis)
        break
      }

      case M.MsgDdzReplayPlayResp: {
        const resp = decodeView(proto.DdzReplayPlayResp, body)
        if (!replayVisible || !selectedReplay.value || resp.replayId !== selectedReplay.value.replayId) break
        replayLoading.value = false
        if (resp.code !== E.ErrOk) {
          if (resp.code === E.DdzReplayUnavailable) {
            replayGames.value = replayGames.value.filter((g) => g.replayId !== resp.replayId)
          }
          selectedReplay.value = null
          replayError.value = errorCodeText(resp.code)
          break
        }
        replayPlayResp.value = resp
        break
      }
    }
  }

  gameStore.registerMessageListener(handleIncoming)
  gameStore.registerResetListener(resetAll)
  gameStore.registerClockListener(expireReplays)

  return {
    tiers,
    tiersLoading,
    matching,
    matchingTierId,
    matchingTierName,
    matchingQueueSize,
    roomId,
    tierId,
    tierName,
    baseScore,
    maxMultiplier,
    phase,
    redealCount,
    mySeat,
    myCards,
    seats,
    landlordSeat,
    bottomCards,
    highestBid,
    multiplier,
    bombCount,
    currentTurnSeat,
    turnRemainSec,
    lastPlaySeat,
    lastPlay,
    seatLastActions,
    selectedCards,
    effectBanner,
    gameOverData,
    mySeatInfo,
    leftSeatIndex,
    rightSeatIndex,
    leftSeatInfo,
    rightSeatInfo,
    isMyTurn,
    isMyTrustee,
    mustLead,
    canPlaySelected,
    selectedPatternHint,
    replayGames,
    selectedReplay,
    replayPlayResp,
    replayLoading,
    replayError,
    requestTierList,
    startMatch,
    cancelMatch,
    sendBid,
    playSelectedCards,
    sendPass,
    toggleTrustee,
    toggleCard,
    setCardsSelected,
    resetSelection,
    applyHint,
    leaveFinishedRoom,
    requestReplayList,
    openReplay,
    closeReplay,
  }
})
