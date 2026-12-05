import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { proto } from '../proto/game_proto'
import { decodeView, type ProtoView } from '../net/protoView'
import { errorCodeText } from '../net/errorText'
import { useGameStore } from './gameStore'
import {
  computeTingAfterDiscard,
  endTypeLabel,
  meldTypeLabel,
  sortTilesAsc,
  type MjTingCandidate,
} from '../utils/mjRules'

export const useMjStore = defineStore('mj', () => {
  const gameStore = useGameStore()

  // ==================== 场次与匹配状态 ====================
  const tiers = ref<ProtoView<proto.IMjTierInfo>[]>([])
  const tiersLoading = ref(false)
  const matching = ref(false)
  const matchingTierId = ref(0)
  const matchingQueueSize = ref(0)

  // ==================== 麻将牌桌状态 ====================
  const roomId = ref('')
  const tierId = ref(0)
  const tierName = ref('')
  const baseScore = ref('10')
  const maxMultiplier = ref(32)
  const phase = ref<number>(proto.MjPhase.MjPhaseUnknown)
  const dealerSeat = ref(0)
  const mySeat = ref(0)
  const wallRemainCount = ref(83)
  const myCards = ref<number[]>([])
  const myDrawnTile = ref(-1)
  const seats = ref<ProtoView<proto.IMjSeatInfo>[]>([])
  const currentTurnSeat = ref(-1)
  const lastDiscardSeat = ref(-1)
  const lastDiscardTile = ref(-1)
  const turnDeadlinePerf = ref(0)
  const turnRemainSec = ref(0)
  const pendingClaim = ref<ProtoView<proto.IMjClaimPrompt> | null>(null)
  const selfAnGangTiles = ref<number[]>([])
  const selfBuGangTiles = ref<number[]>([])
  const canSelfHu = ref(false)
  const selectedCardIndex = ref<number | null>(null)
  const effectBanner = ref('')
  const gameOverData = ref<ProtoView<proto.IMjGameOverPush> | null>(null)

  let countdownTimer: number | null = null
  let effectTimer: number | null = null

  // ==================== 麻将历史回放状态 ====================
  const replayGames = ref<ProtoView<proto.IMjReplaySummary>[]>([])
  const selectedReplay = ref<ProtoView<proto.IMjReplaySummary> | null>(null)
  const replayPlayResp = ref<ProtoView<proto.IMjReplayPlayResp> | null>(null)
  const replayLoading = ref(false)
  const replayError = ref('')
  let replayVisible = false

  // ==================== 派生计算属性 ====================
  const matchingTierName = computed(() => {
    const found = tiers.value.find((t) => t.tierId === matchingTierId.value)
    return found?.name || (matchingTierId.value ? `场次 ${matchingTierId.value}` : '')
  })

  const mySeatInfo = computed(() => seats.value.find((s) => s.seat === mySeat.value) || null)
  const rightSeatIndex = computed(() => (mySeat.value + 1) % 4)
  const topSeatIndex = computed(() => (mySeat.value + 2) % 4)
  const leftSeatIndex = computed(() => (mySeat.value + 3) % 4)
  const rightSeatInfo = computed(() => seats.value.find((s) => s.seat === rightSeatIndex.value) || null)
  const topSeatInfo = computed(() => seats.value.find((s) => s.seat === topSeatIndex.value) || null)
  const leftSeatInfo = computed(() => seats.value.find((s) => s.seat === leftSeatIndex.value) || null)

  const isMyDiscardTurn = computed(() => {
    return (
      phase.value === proto.MjPhase.MjPhaseWaitDiscard &&
      currentTurnSeat.value === mySeat.value
    )
  })

  const isMyTrustee = computed(() => !!mySeatInfo.value?.trustee)

  /**
   * 展示用有序手牌（将刚摸到的 1 张牌分离至右侧独立槽位）
   */
  const displayHandSplit = computed(() => {
    const sorted = sortTilesAsc(myCards.value)
    if (myDrawnTile.value < 0) {
      return { mainTiles: sorted, drawnTile: -1 }
    }
    const idx = sorted.lastIndexOf(myDrawnTile.value)
    if (idx < 0) {
      return { mainTiles: sorted, drawnTile: -1 }
    }
    const mainTiles = [...sorted]
    mainTiles.splice(idx, 1)
    return { mainTiles, drawnTile: myDrawnTile.value }
  })

  /**
   * 选中候选出牌后的合法无作弊听牌提示列表
   */
  const selectedTingCandidates = computed<MjTingCandidate[]>(() => {
    if (!isMyDiscardTurn.value || selectedCardIndex.value === null) {
      return []
    }
    const { mainTiles, drawnTile } = displayHandSplit.value
    const idx = selectedCardIndex.value
    let chosenTile = -1
    if (idx >= 0 && idx < mainTiles.length) {
      chosenTile = mainTiles[idx]
    } else if (idx === mainTiles.length && drawnTile >= 0) {
      chosenTile = drawnTile
    }
    if (chosenTile < 0) return []
    const myMelds = mySeatInfo.value?.melds || []
    return computeTingAfterDiscard(myCards.value, chosenTile, myMelds, seats.value)
  })

  const selectedTileValue = computed<number>(() => {
    if (selectedCardIndex.value === null) return -1
    const { mainTiles, drawnTile } = displayHandSplit.value
    const idx = selectedCardIndex.value
    if (idx >= 0 && idx < mainTiles.length) return mainTiles[idx]
    if (idx === mainTiles.length && drawnTile >= 0) return drawnTile
    return -1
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

  function clearSelection() {
    selectedCardIndex.value = null
  }

  function clearSelfActions() {
    selfAnGangTiles.value = []
    selfBuGangTiles.value = []
    canSelfHu.value = false
  }

  function resetAll() {
    matching.value = false
    matchingTierId.value = 0
    matchingQueueSize.value = 0
    roomId.value = ''
    phase.value = proto.MjPhase.MjPhaseUnknown
    myCards.value = []
    myDrawnTile.value = -1
    seats.value = []
    currentTurnSeat.value = -1
    lastDiscardSeat.value = -1
    lastDiscardTile.value = -1
    pendingClaim.value = null
    clearSelfActions()
    clearSelection()
    effectBanner.value = ''
    gameOverData.value = null
    closeReplay()
    if (countdownTimer !== null) {
      window.clearInterval(countdownTimer)
      countdownTimer = null
    }
  }

  // ==================== 客户端上行操作 ====================
  function requestTierList() {
    tiersLoading.value = true
    gameStore.sendProto(proto.MsgId.MsgMjTierListReq)
  }

  function startMatch(targetTierId: number) {
    const body = proto.MjMatchStartReq.encode(
      proto.MjMatchStartReq.fromObject({ tierId: targetTierId }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgMjMatchStartReq, body)
  }

  function cancelMatch() {
    gameStore.sendProto(proto.MsgId.MsgMjMatchCancelReq)
  }

  function sendDiscard(tile: number) {
    const body = proto.MjDiscardReq.encode(
      proto.MjDiscardReq.fromObject({ tile }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgMjDiscardReq, body)
    clearSelection()
    clearSelfActions()
  }

  function sendChi(handTile1: number, handTile2: number) {
    const body = proto.MjChiReq.encode(
      proto.MjChiReq.fromObject({ handTile1, handTile2 }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgMjChiReq, body)
    pendingClaim.value = null
  }

  function sendPeng() {
    gameStore.sendProto(proto.MsgId.MsgMjPengReq)
    pendingClaim.value = null
  }

  function sendGang(tile: number = -1) {
    const body = proto.MjGangReq.encode(
      proto.MjGangReq.fromObject({ tile }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgMjGangReq, body)
    pendingClaim.value = null
    clearSelfActions()
  }

  function sendHu() {
    gameStore.sendProto(proto.MsgId.MsgMjHuReq)
    pendingClaim.value = null
    clearSelfActions()
  }

  function sendPass() {
    gameStore.sendProto(proto.MsgId.MsgMjPassReq)
    pendingClaim.value = null
  }

  function toggleTrustee(enabled: boolean) {
    const body = proto.MjTrusteeReq.encode(
      proto.MjTrusteeReq.fromObject({ enabled }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgMjTrusteeReq, body)
  }

  function leaveFinishedRoom(rematchSameTier = false) {
    const targetTier = tierId.value
    roomId.value = ''
    phase.value = proto.MjPhase.MjPhaseUnknown
    gameOverData.value = null
    myCards.value = []
    myDrawnTile.value = -1
    seats.value = []
    pendingClaim.value = null
    clearSelfActions()
    clearSelection()
    setTurnCountdown(0)
    gameStore.activeGameType = proto.GameType.GameUnknown
    gameStore.roomChats = []
    gameStore.stage = 'lobby'
    if (rematchSameTier && targetTier > 0) {
      startMatch(targetTier)
    }
  }

  // ==================== 麻将 72h 历史回放 ====================
  function requestReplayList() {
    replayVisible = true
    selectedReplay.value = null
    replayPlayResp.value = null
    replayLoading.value = true
    replayError.value = ''
    gameStore.sendProto(proto.MsgId.MsgMjReplayListReq)
  }

  function openReplay(summary: ProtoView<proto.IMjReplaySummary>) {
    replayVisible = true
    selectedReplay.value = summary
    replayPlayResp.value = null
    replayLoading.value = true
    replayError.value = ''
    const body = proto.MjReplayPlayReq.encode(
      proto.MjReplayPlayReq.fromObject({ replayId: summary.replayId }),
    ).finish()
    gameStore.sendProto(proto.MsgId.MsgMjReplayPlayReq, body)
  }

  function closeReplay() {
    replayVisible = false
    selectedReplay.value = null
    replayPlayResp.value = null
    replayLoading.value = false
    replayError.value = ''
  }

  function expireReplays(nowMillis: number) {
    replayGames.value = replayGames.value.filter((g) => Number(g.expiresAt) > nowMillis)
    if (selectedReplay.value && Number(selectedReplay.value.expiresAt) <= nowMillis) {
      selectedReplay.value = null
      replayPlayResp.value = null
      replayError.value = errorCodeText(proto.ErrorCode.MjReplayUnavailable)
    }
  }

  // ==================== 协议分发处理 ====================
  function removeTilesOnce(source: number[], toRemove: number[]): number[] {
    const copy = [...source]
    for (const t of toRemove) {
      const idx = copy.indexOf(t)
      if (idx >= 0) copy.splice(idx, 1)
    }
    return sortTilesAsc(copy)
  }

  function handleIncoming(msgId: number, body: Uint8Array) {
    const M = proto.MsgId
    const E = proto.ErrorCode

    switch (msgId) {
      case M.MsgMjTierListResp: {
        const resp = decodeView(proto.MjTierListResp, body)
        tiersLoading.value = false
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
          break
        }
        tiers.value = resp.tiers || []
        break
      }

      case M.MsgMjMatchStartResp: {
        const resp = decodeView(proto.MjMatchStartResp, body)
        if (resp.code !== E.ErrOk) {
          matching.value = false
          gameStore.showToast(errorCodeText(resp.code), true)
          break
        }
        if (gameStore.stage !== 'room') {
          matching.value = true
          matchingTierId.value = resp.tierId || 0
          matchingQueueSize.value = resp.queueSize || 1
          gameStore.showToast(`已加入麻将匹配队列（${matchingQueueSize.value} / 4 人）`)
        }
        break
      }

      case M.MsgMjMatchCancelResp: {
        const resp = decodeView(proto.MjMatchCancelResp, body)
        matching.value = false
        matchingTierId.value = 0
        matchingQueueSize.value = 0
        if (resp.code === E.ErrOk) {
          gameStore.showToast('已取消麻将匹配')
        } else {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgMjMatchSuccessPush: {
        const push = decodeView(proto.MjMatchSuccessPush, body)
        matching.value = false
        matchingTierId.value = 0
        matchingQueueSize.value = 0
        roomId.value = push.roomId || ''
        tierId.value = push.tierId || 0
        tierName.value = push.tierName || ''
        mySeat.value = push.mySeat ?? 0
        gameOverData.value = null
        gameStore.activeGameType = proto.GameType.GameMahjong
        gameStore.stage = 'room'
        gameStore.showToast(`匹配成功，进入 ${tierName.value || '经典麻将'}！`)
        break
      }

      case M.MsgMjRoomSnapshotPush: {
        const snap = decodeView(proto.MjRoomSnapshotPush, body)
        matching.value = false
        roomId.value = snap.roomId || ''
        tierId.value = snap.tierId || 0
        tierName.value = snap.tierName || ''
        baseScore.value = String(snap.baseScore ?? 10)
        maxMultiplier.value = snap.maxMultiplier || 32
        phase.value = snap.phase || proto.MjPhase.MjPhaseWaitDiscard
        dealerSeat.value = snap.dealerSeat ?? 0
        mySeat.value = snap.mySeat ?? 0
        wallRemainCount.value = snap.wallRemainCount ?? 0
        myCards.value = sortTilesAsc([...(snap.myCards || [])])
        myDrawnTile.value = snap.myDrawnTile ?? -1
        seats.value = snap.seats || []
        currentTurnSeat.value = snap.currentTurnSeat ?? -1
        lastDiscardSeat.value = snap.lastDiscardSeat ?? -1
        lastDiscardTile.value = snap.lastDiscardTile ?? -1
        pendingClaim.value = snap.pendingClaim && (
          snap.pendingClaim.canHu ||
          snap.pendingClaim.canPeng ||
          snap.pendingClaim.canZhiGang ||
          (snap.pendingClaim.chiOptions && snap.pendingClaim.chiOptions.length > 0)
        )
          ? snap.pendingClaim
          : null
        selfAnGangTiles.value = [...(snap.selfAnGangTiles || [])]
        selfBuGangTiles.value = [...(snap.selfBuGangTiles || [])]
        canSelfHu.value = !!snap.canSelfHu
        gameStore.roomChats = snap.recentChats || []
        clearSelection()
        setTurnCountdown(Number(snap.turnRemainMs || 0))
        gameStore.activeGameType = proto.GameType.GameMahjong
        gameStore.stage = 'room'
        break
      }

      case M.MsgMjDrawPush: {
        const push = decodeView(proto.MjDrawPush, body)
        const seat = push.seat ?? 0
        phase.value = proto.MjPhase.MjPhaseWaitDiscard
        currentTurnSeat.value = seat
        wallRemainCount.value = push.wallRemainCount ?? wallRemainCount.value
        pendingClaim.value = null
        clearSelection()

        seats.value = seats.value.map((s) =>
          s.seat === seat ? { ...s, handCount: push.seatHandCount ?? (s.handCount || 0) + 1 } : s,
        )

        if (seat === mySeat.value) {
          const tile = push.tile ?? -1
          if (tile >= 0) {
            myCards.value = sortTilesAsc([...myCards.value, tile])
            myDrawnTile.value = tile
          }
          selfAnGangTiles.value = [...(push.selfAnGangTiles || [])]
          selfBuGangTiles.value = [...(push.selfBuGangTiles || [])]
          canSelfHu.value = !!push.canSelfHu
        } else {
          myDrawnTile.value = -1
          clearSelfActions()
        }
        setTurnCountdown(Number(push.turnRemainMs || 0))
        break
      }

      case M.MsgMjDiscardResp: {
        const resp = decodeView(proto.MjDiscardResp, body)
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgMjDiscardPush: {
        const push = decodeView(proto.MjDiscardPush, body)
        const seat = push.seat ?? 0
        const tile = push.tile ?? -1
        lastDiscardSeat.value = seat
        lastDiscardTile.value = tile
        seats.value = seats.value.map((s) => {
          if (s.seat !== seat) return s
          const nextDiscards = [...(s.discards || []), tile]
          return {
            ...s,
            handCount: push.seatHandCount ?? Math.max(0, (s.handCount || 0) - 1),
            discards: nextDiscards,
          }
        })
        if (seat === mySeat.value && tile >= 0) {
          myCards.value = removeTilesOnce(myCards.value, [tile])
          myDrawnTile.value = -1
          clearSelection()
          clearSelfActions()
        }
        const nextTurn = push.nextTurnSeat ?? -1
        currentTurnSeat.value = nextTurn
        if (nextTurn < 0) {
          phase.value = proto.MjPhase.MjPhaseClaimWindow
        }
        setTurnCountdown(Number(push.turnRemainMs || 0))
        break
      }

      case M.MsgMjClaimPromptPush: {
        const push = decodeView(proto.MjClaimPromptPush, body)
        phase.value =
          push.windowKind === proto.MjClaimWindowKind.MjClaimWindowQiangGang
            ? proto.MjPhase.MjPhaseQiangGangWindow
            : proto.MjPhase.MjPhaseClaimWindow
        currentTurnSeat.value = -1
        pendingClaim.value = {
          windowKind: push.windowKind,
          sourceSeat: push.sourceSeat,
          targetTile: push.targetTile,
          remainMs: push.remainMs,
          canHu: push.canHu,
          canPeng: push.canPeng,
          canZhiGang: push.canZhiGang,
          chiOptions: push.chiOptions || [],
        }
        setTurnCountdown(Number(push.remainMs || 0))
        break
      }

      case M.MsgMjChiResp: {
        const resp = decodeView(proto.MjChiResp, body)
        if (resp.code !== E.ErrOk) gameStore.showToast(errorCodeText(resp.code), true)
        break
      }

      case M.MsgMjPengResp: {
        const resp = decodeView(proto.MjPengResp, body)
        if (resp.code !== E.ErrOk) gameStore.showToast(errorCodeText(resp.code), true)
        break
      }

      case M.MsgMjGangResp: {
        const resp = decodeView(proto.MjGangResp, body)
        if (resp.code !== E.ErrOk) gameStore.showToast(errorCodeText(resp.code), true)
        break
      }

      case M.MsgMjHuResp: {
        const resp = decodeView(proto.MjHuResp, body)
        if (resp.code !== E.ErrOk) gameStore.showToast(errorCodeText(resp.code), true)
        break
      }

      case M.MsgMjPassResp: {
        const resp = decodeView(proto.MjPassResp, body)
        if (resp.code !== E.ErrOk) gameStore.showToast(errorCodeText(resp.code), true)
        break
      }

      case M.MsgMjMeldPush: {
        const push = decodeView(proto.MjMeldPush, body)
        const seat = push.seat ?? 0
        const meld = push.meld
        pendingClaim.value = null
        phase.value = proto.MjPhase.MjPhaseWaitDiscard
        currentTurnSeat.value = push.currentTurnSeat ?? seat

        if (meld) {
          const mType = meld.meldType
          const fromSeat = meld.fromSeat ?? -1
          const targetTile = meld.targetTile ?? -1
          const mTiles = meld.tiles || []

          // 若是吃/碰/直杠，从来源座位牌河移除被拿走的最后一张牌
          const takesFromRiver =
            mType === proto.MjMeldType.MjMeldChi ||
            mType === proto.MjMeldType.MjMeldPeng ||
            mType === proto.MjMeldType.MjMeldZhiGang

          seats.value = seats.value.map((s) => {
            let nextDiscards = s.discards || []
            if (takesFromRiver && s.seat === fromSeat && nextDiscards.length > 0 && nextDiscards[nextDiscards.length - 1] === targetTile) {
              nextDiscards = nextDiscards.slice(0, -1)
            }
            if (s.seat !== seat) {
              return nextDiscards !== s.discards ? { ...s, discards: nextDiscards } : s
            }
            const oldMelds = [...(s.melds || [])]
            if (mType === proto.MjMeldType.MjMeldBuGang) {
              const pengIdx = oldMelds.findIndex(
                (om) => om.meldType === proto.MjMeldType.MjMeldPeng && om.targetTile === targetTile,
              )
              if (pengIdx >= 0) {
                oldMelds[pengIdx] = meld
              } else {
                oldMelds.push(meld)
              }
            } else {
              oldMelds.push(meld)
            }
            return {
              ...s,
              discards: nextDiscards,
              melds: oldMelds,
              handCount: push.seatHandCount ?? s.handCount,
            }
          })

          // 从本人手牌扣除参与副露的暗手牌
          if (seat === mySeat.value) {
            if (mType === proto.MjMeldType.MjMeldChi) {
              const toRemove = [...mTiles]
              const tIdx = toRemove.indexOf(targetTile)
              if (tIdx >= 0) toRemove.splice(tIdx, 1)
              myCards.value = removeTilesOnce(myCards.value, toRemove)
            } else if (mType === proto.MjMeldType.MjMeldPeng) {
              myCards.value = removeTilesOnce(myCards.value, [targetTile, targetTile])
            } else if (mType === proto.MjMeldType.MjMeldZhiGang) {
              myCards.value = removeTilesOnce(myCards.value, [targetTile, targetTile, targetTile])
            } else if (mType === proto.MjMeldType.MjMeldBuGang) {
              myCards.value = removeTilesOnce(myCards.value, [targetTile])
            } else if (mType === proto.MjMeldType.MjMeldAnGang && targetTile >= 0) {
              myCards.value = removeTilesOnce(myCards.value, [targetTile, targetTile, targetTile, targetTile])
            }
            myDrawnTile.value = -1
            clearSelection()
            selfAnGangTiles.value = [...(push.selfAnGangTiles || [])]
            selfBuGangTiles.value = [...(push.selfBuGangTiles || [])]
            canSelfHu.value = !!push.canSelfHu
          } else {
            clearSelfActions()
          }

          if (takesFromRiver) {
            lastDiscardSeat.value = -1
            lastDiscardTile.value = -1
          }
          const actorName = seats.value.find((s) => s.seat === seat)?.brief?.nickname || `座位 ${seat + 1}`
          showEffect(`${actorName} · ${meldTypeLabel(mType)}！`)
        }
        setTurnCountdown(Number(push.turnRemainMs || 0))
        break
      }

      case M.MsgMjTrusteeResp: {
        const resp = decodeView(proto.MjTrusteeResp, body)
        if (resp.code !== E.ErrOk) {
          gameStore.showToast(errorCodeText(resp.code), true)
        }
        break
      }

      case M.MsgMjTrusteePush: {
        const push = decodeView(proto.MjTrusteePush, body)
        const seat = push.seat ?? 0
        seats.value = seats.value.map((s) =>
          s.seat === seat ? { ...s, trustee: !!push.trustee } : s,
        )
        if (seat === mySeat.value) {
          gameStore.showToast(push.trustee ? '已开启托管代打（可胡自动胡）' : '已取消托管，恢复手动操作')
        }
        break
      }

      case M.MsgMjPlayerStatusPush: {
        const push = decodeView(proto.MjPlayerStatusPush, body)
        const seat = push.seat ?? 0
        seats.value = seats.value.map((s) =>
          s.seat === seat ? { ...s, online: !!push.online } : s,
        )
        break
      }

      case M.MsgMjGameOverPush: {
        const push = decodeView(proto.MjGameOverPush, body)
        phase.value = proto.MjPhase.MjPhaseFinished
        currentTurnSeat.value = -1
        pendingClaim.value = null
        clearSelfActions()
        clearSelection()
        setTurnCountdown(0)
        gameOverData.value = push
        showEffect(endTypeLabel(push.endType))
        break
      }

      case M.MsgMjReplayListResp: {
        if (!replayVisible || selectedReplay.value) break
        const resp = decodeView(proto.MjReplayListResp, body)
        replayLoading.value = false
        if (resp.code !== E.ErrOk) {
          replayError.value = errorCodeText(resp.code)
          break
        }
        replayGames.value = (resp.games || []).filter((g) => Number(g.expiresAt) > gameStore.serverTimeMillis)
        break
      }

      case M.MsgMjReplayPlayResp: {
        const resp = decodeView(proto.MjReplayPlayResp, body)
        if (!replayVisible || !selectedReplay.value || resp.replayId !== selectedReplay.value.replayId) break
        replayLoading.value = false
        if (resp.code !== E.ErrOk) {
          if (resp.code === E.MjReplayUnavailable) {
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
    dealerSeat,
    mySeat,
    wallRemainCount,
    myCards,
    myDrawnTile,
    seats,
    currentTurnSeat,
    lastDiscardSeat,
    lastDiscardTile,
    turnRemainSec,
    pendingClaim,
    selfAnGangTiles,
    selfBuGangTiles,
    canSelfHu,
    selectedCardIndex,
    selectedTileValue,
    selectedTingCandidates,
    displayHandSplit,
    effectBanner,
    gameOverData,
    mySeatInfo,
    leftSeatIndex,
    topSeatIndex,
    rightSeatIndex,
    leftSeatInfo,
    topSeatInfo,
    rightSeatInfo,
    isMyDiscardTurn,
    isMyTrustee,
    replayGames,
    selectedReplay,
    replayPlayResp,
    replayLoading,
    replayError,
    requestTierList,
    startMatch,
    cancelMatch,
    sendDiscard,
    sendChi,
    sendPeng,
    sendGang,
    sendHu,
    sendPass,
    toggleTrustee,
    clearSelection,
    leaveFinishedRoom,
    requestReplayList,
    openReplay,
    closeReplay,
  }
})
