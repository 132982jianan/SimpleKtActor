<template>
  <dialog
    ref="fullscreenDialog"
    class="ddz-replay-fullscreen"
    aria-label="斗地主全屏明牌复盘"
    @cancel.prevent="emit('back')"
  >
    <main class="game-scene ddz-room replay-mode">
      <!-- 顶部牌桌信息栏（1:1 对齐真实房间 DdzRoomView） -->
      <header class="ddz-topbar">
        <div class="room-meta">
          <button class="scene-btn back-btn" type="button" @click="emit('back')">‹ 返回历史</button>
          <span class="tier-pill">{{ summary.tierName }}</span>
          <span class="meta-item">底分 <b>{{ String(summary.baseScore ?? 0) }}</b> 豆</span>
          <span class="meta-item mult" :class="{ hot: currentMultiplier >= 4 }">
            倍数 <b>×{{ currentMultiplier }}</b>
          </span>
          <span class="outcome-pill" :class="summary.landlordWon ? 'lord' : 'farmer'">
            {{ summary.landlordWon ? '地主胜' : '农民胜' }}
          </span>
        </div>

        <!-- 3 张底牌槽 -->
        <div class="bottom-cards-bar" :class="{ revealed: landlordDecided }" aria-label="底牌">
          <span class="bottom-label">底牌</span>
          <div class="bottom-slots">
            <DdzCard v-for="c in replay.bottomCards" :key="c" :card-id="c" size="mini" />
          </div>
        </div>

        <div class="top-right-meta">
          <span class="replay-tag">明牌复盘</span>
          <time class="end-time">{{ endedTimeText }}</time>
        </div>
      </header>

      <!-- 全屏牌桌主体：左（上家明牌） + 中央出牌桌台 + 右（下家明牌） -->
      <section class="table-arena">
        <!-- 左侧对手（上家） -->
        <aside class="opponent left" :class="{ active: activeSeat === leftSeat }">
          <div class="seat-card">
            <div class="seat-avatar" :class="{ lord: isLandlordSeat(leftSeat) }">
              {{ avatarChar(seatName(leftSeat)) }}
              <span v-if="landlordDecided" class="role-chip" :class="isLandlordSeat(leftSeat) ? 'lord' : 'farmer'">
                {{ isLandlordSeat(leftSeat) ? '地主' : '农民' }}
              </span>
            </div>
            <div class="seat-info">
              <strong>{{ seatName(leftSeat) }}</strong>
              <small>余 <b>{{ seatHands[leftSeat]?.length ?? 0 }}</b> 张</small>
              <span v-if="seatDelta(leftSeat) !== null" class="delta" :class="seatDelta(leftSeat)! >= 0 ? 'pos' : 'neg'">
                {{ formatDelta(seatDelta(leftSeat)!) }} 豆
              </span>
            </div>
          </div>

          <!-- 左上家明牌手牌（两排清晰展开） -->
          <div class="side-open-hand">
            <template v-if="seatHands[leftSeat]?.length">
              <div v-for="(row, rowIdx) in splitHandRows(seatHands[leftSeat])" :key="rowIdx" class="hand-row">
                <DdzCard
                  v-for="(c, idx) in row"
                  :key="c"
                  :card-id="c"
                  size="mini"
                  :style="{ marginLeft: idx === 0 ? '0px' : '-20px' }"
                />
              </div>
            </template>
            <span v-else class="cleared-tag">已出完</span>
          </div>
        </aside>

        <!-- 中央出牌桌台与特效 -->
        <div class="center-stage">
          <!-- 上家与下家的出牌/叫分/不出气泡 -->
          <div class="opponent-bubbles">
            <div class="bubble-zone left-zone">
              <template v-if="seatBubbles[leftSeat]">
                <span v-if="seatBubbles[leftSeat].kind === DdzReplayBid" class="bubble-text">
                  {{ bidText(seatBubbles[leftSeat]) }}
                </span>
                <span v-else-if="seatBubbles[leftSeat].kind === DdzReplayPass" class="bubble-text pass">
                  {{ seatBubbles[leftSeat].autoTrustee ? '不出（托管）' : '不出' }}
                </span>
                <div v-else-if="seatBubbles[leftSeat].kind === DdzReplayPlay && seatBubbles[leftSeat].cards.length" class="played-fan">
                  <DdzCard
                    v-for="(c, idx) in seatBubbles[leftSeat].cards"
                    :key="c"
                    :card-id="c"
                    size="mini"
                    :style="{ marginLeft: idx === 0 ? '0px' : '-18px' }"
                  />
                </div>
              </template>
            </div>

            <div class="bubble-zone right-zone">
              <template v-if="seatBubbles[rightSeat]">
                <span v-if="seatBubbles[rightSeat].kind === DdzReplayBid" class="bubble-text">
                  {{ bidText(seatBubbles[rightSeat]) }}
                </span>
                <span v-else-if="seatBubbles[rightSeat].kind === DdzReplayPass" class="bubble-text pass">
                  {{ seatBubbles[rightSeat].autoTrustee ? '不出（托管）' : '不出' }}
                </span>
                <div v-else-if="seatBubbles[rightSeat].kind === DdzReplayPlay && seatBubbles[rightSeat].cards.length" class="played-fan">
                  <DdzCard
                    v-for="(c, idx) in seatBubbles[rightSeat].cards"
                    :key="c"
                    :card-id="c"
                    size="mini"
                    :style="{ marginLeft: idx === 0 ? '0px' : '-18px' }"
                  />
                </div>
              </template>
            </div>
          </div>

          <!-- 中央特效与步骤解说 -->
          <div class="center-banner-wrap">
            <div v-if="stepHighlight" class="effect-banner">{{ stepHighlight }}</div>
            <div class="phase-indicator">{{ currentStepText }}</div>
          </div>

          <!-- 底部自己的出牌/叫分/不出气泡 -->
          <div class="self-bubble">
            <template v-if="seatBubbles[mySeat]">
              <span v-if="seatBubbles[mySeat].kind === DdzReplayBid" class="bubble-text">
                {{ bidText(seatBubbles[mySeat]) }}
              </span>
              <span v-else-if="seatBubbles[mySeat].kind === DdzReplayPass" class="bubble-text pass">
                {{ seatBubbles[mySeat].autoTrustee ? '不出（托管）' : '不出' }}
              </span>
              <div v-else-if="seatBubbles[mySeat].kind === DdzReplayPlay && seatBubbles[mySeat].cards.length" class="played-fan">
                <DdzCard
                  v-for="(c, idx) in seatBubbles[mySeat].cards"
                  :key="c"
                  :card-id="c"
                  size="mini"
                  :style="{ marginLeft: idx === 0 ? '0px' : '-16px' }"
                />
              </div>
            </template>
          </div>
        </div>

        <!-- 右侧对手（下家） -->
        <aside class="opponent right" :class="{ active: activeSeat === rightSeat }">
          <div class="seat-card">
            <div class="seat-info right-align">
              <strong>{{ seatName(rightSeat) }}</strong>
              <small>余 <b>{{ seatHands[rightSeat]?.length ?? 0 }}</b> 张</small>
              <span v-if="seatDelta(rightSeat) !== null" class="delta" :class="seatDelta(rightSeat)! >= 0 ? 'pos' : 'neg'">
                {{ formatDelta(seatDelta(rightSeat)!) }} 豆
              </span>
            </div>
            <div class="seat-avatar" :class="{ lord: isLandlordSeat(rightSeat) }">
              {{ avatarChar(seatName(rightSeat)) }}
              <span v-if="landlordDecided" class="role-chip" :class="isLandlordSeat(rightSeat) ? 'lord' : 'farmer'">
                {{ isLandlordSeat(rightSeat) ? '地主' : '农民' }}
              </span>
            </div>
          </div>

          <!-- 右下家明牌手牌（两排清晰展开） -->
          <div class="side-open-hand right-hand">
            <template v-if="seatHands[rightSeat]?.length">
              <div v-for="(row, rowIdx) in splitHandRows(seatHands[rightSeat])" :key="rowIdx" class="hand-row right-row">
                <DdzCard
                  v-for="(c, idx) in row"
                  :key="c"
                  :card-id="c"
                  size="mini"
                  :style="{ marginLeft: idx === 0 ? '0px' : '-20px' }"
                />
              </div>
            </template>
            <span v-else class="cleared-tag">已出完</span>
          </div>
        </aside>
      </section>

      <!-- 底部自己座位（标准大牌 + 回放控制条） -->
      <footer class="self-dock" :class="{ active: activeSeat === mySeat }">
        <div class="action-bar">
          <div class="my-badge">
            <span class="role-tag" :class="landlordDecided ? (isLandlordSeat(mySeat) ? 'lord' : 'farmer') : 'pending'">
              {{ landlordDecided ? (isLandlordSeat(mySeat) ? '地主' : '农民') : '待定' }}
            </span>
            <strong>{{ seatName(mySeat) }}<small v-if="isSelfSeat">（我）</small></strong>
            <small>余 {{ seatHands[mySeat]?.length ?? 0 }} 张</small>
            <span v-if="seatDelta(mySeat) !== null" class="delta" :class="seatDelta(mySeat)! >= 0 ? 'pos' : 'neg'">
              {{ formatDelta(seatDelta(mySeat)!) }} 豆
            </span>
          </div>

          <!-- 回放控制按钮组 -->
          <div class="controls">
            <button class="act-btn muted" :disabled="step <= 0" @click="stepTo(0)">开局</button>
            <button class="act-btn" :disabled="step <= 0" @click="stepTo(step - 1)">上一步</button>
            <button class="act-btn gold" @click="togglePlay">{{ finished ? '重新播放' : paused ? '继续' : '暂停' }}</button>
            <button class="act-btn" :disabled="finished" @click="stepTo(step + 1)">下一步</button>
            <button class="act-btn hint" @click="toggleSpeed">{{ speed }}x 倍速</button>
          </div>

          <!-- 进度条与步数 -->
          <div class="progress-box">
            <span class="counter">第 <b>{{ step }}</b> / {{ actions.length }} 步</span>
            <progress :value="step" :max="actions.length || 1" aria-label="回放进度" />
          </div>
        </div>

        <!-- 本人标准大号手牌（与真实对局 DdzCardHand 完全一致的牌面大小） -->
        <div class="my-open-hand">
          <template v-if="seatHands[mySeat]?.length">
            <DdzCard
              v-for="(c, idx) in seatHands[mySeat]"
              :key="c"
              :card-id="c"
              size="normal"
              :landlord-mark="landlordDecided && isLandlordSeat(mySeat) && idx === seatHands[mySeat].length - 1"
              :style="{ marginLeft: idx === 0 ? '0px' : myHandOverlap }"
            />
          </template>
          <span v-else class="cleared-tag big">手牌已全部出完</span>
        </div>
      </footer>
    </main>
  </dialog>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { proto } from '../../proto/game_proto'
import type { ProtoView } from '../../net/protoView'
import { useGameStore } from '../../stores/gameStore'
import { patternLabel, sortCardsDesc } from '../../utils/ddzRules'
import DdzCard from './DdzCard.vue'

interface SeatBubble {
  kind: number
  bidScore: number
  cards: number[]
  patternType: number
  autoTrustee: boolean
}

const props = defineProps<{
  replay: ProtoView<proto.IDdzReplayPlayResp>
  summary: ProtoView<proto.IDdzReplaySummary>
}>()

const emit = defineEmits<{
  back: []
}>()

const gameStore = useGameStore()
const fullscreenDialog = ref<HTMLDialogElement>()

const DdzReplayBid = proto.DdzReplayActionKind.DdzReplayBid
const DdzReplayLandlordDecide = proto.DdzReplayActionKind.DdzReplayLandlordDecide
const DdzReplayPlay = proto.DdzReplayActionKind.DdzReplayPlay
const DdzReplayPass = proto.DdzReplayActionKind.DdzReplayPass

const step = ref(0)
const paused = ref(false)
const speed = ref<1 | 2>(1)
let timer: number | undefined

const actions = computed(() => props.replay.actions || [])
const finished = computed(() => step.value >= actions.value.length)
const landlordSeat = computed(() => props.summary.landlordSeat ?? -1)

const formatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
})
const endedTimeText = computed(() => formatter.format(Number(props.summary.endedAt || 0)))

// 始终以当前登录玩家坐在底部；左侧为上家 (mySeat+2)%3，右侧为下家 (mySeat+1)%3
const mySeat = computed(() => {
  const found = props.summary.seats?.find((s) => s.playerId === gameStore.myPlayerId)
  return found?.seat ?? 0
})
const isSelfSeat = computed(() => {
  return !!props.summary.seats?.some((s) => s.playerId === gameStore.myPlayerId)
})
const rightSeat = computed(() => (mySeat.value + 1) % 3)
const leftSeat = computed(() => (mySeat.value + 2) % 3)

const replayState = computed(() => {
  const hands: Record<number, number[]> = { 0: [], 1: [], 2: [] }
  for (const h of props.replay.initialHands || []) {
    hands[h.seat ?? 0] = sortCardsDesc(h.cards || [])
  }

  let decided = false
  let mult = 1
  let lastPlaySeat = -1
  let passCount = 0
  let bubbles: Record<number, SeatBubble> = {}

  for (let i = 0; i < step.value; i++) {
    const act = actions.value[i]
    if (!act) break
    const s = act.seat ?? 0
    mult = act.multiplierAfter || mult

    if (act.kind === DdzReplayBid) {
      bubbles[s] = {
        kind: DdzReplayBid,
        bidScore: act.bidScore ?? 0,
        cards: [],
        patternType: 0,
        autoTrustee: !!act.autoTrustee,
      }
    } else if (act.kind === DdzReplayLandlordDecide) {
      decided = true
      const bottom = act.cards?.length ? act.cards : props.replay.bottomCards || []
      hands[s] = sortCardsDesc([...(hands[s] || []), ...bottom])
      bubbles = {}
      lastPlaySeat = -1
      passCount = 0
    } else if (act.kind === DdzReplayPlay) {
      const cards = act.cards || []
      const playedSet = new Set(cards)
      hands[s] = (hands[s] || []).filter((c) => !playedSet.has(c))
      if (lastPlaySeat === -1 || lastPlaySeat === s) {
        bubbles = {}
      }
      bubbles[s] = {
        kind: DdzReplayPlay,
        bidScore: 0,
        cards,
        patternType: act.patternType ?? 0,
        autoTrustee: !!act.autoTrustee,
      }
      lastPlaySeat = s
      passCount = 0
    } else if (act.kind === DdzReplayPass) {
      bubbles[s] = {
        kind: DdzReplayPass,
        bidScore: 0,
        cards: [],
        patternType: 0,
        autoTrustee: !!act.autoTrustee,
      }
      passCount += 1
      if (passCount >= 2) {
        lastPlaySeat = -1
        passCount = 0
      }
    }
  }

  return { hands, decided, mult, bubbles }
})

const seatHands = computed(() => replayState.value.hands)
const landlordDecided = computed(() => replayState.value.decided)
const currentMultiplier = computed(() => replayState.value.mult)
const seatBubbles = computed(() => replayState.value.bubbles)
const lastAction = computed(() => (step.value > 0 ? actions.value[step.value - 1] : null))
const activeSeat = computed(() => lastAction.value?.seat ?? -1)

const myHandOverlap = computed(() => {
  const len = seatHands.value[mySeat.value]?.length ?? 0
  if (len >= 18) return '-32px'
  if (len >= 14) return '-28px'
  if (len >= 10) return '-24px'
  return '-18px'
})

function isLandlordSeat(seat: number): boolean {
  return landlordDecided.value && seat === landlordSeat.value
}

function seatName(seat: number): string {
  return props.summary.seats?.find((s) => s.seat === seat)?.nickname || `座位 ${seat + 1}`
}

function avatarChar(name: string): string {
  return Array.from(name || '牌')[0].toUpperCase()
}

function seatDelta(seat: number): number | null {
  const found = props.summary.seats?.find((s) => s.seat === seat)
  return found ? Number(found.beansDelta ?? 0) : null
}

function formatDelta(val: number): string {
  return (val >= 0 ? '+' : '') + String(val)
}

function splitHandRows(cards: number[]): number[][] {
  if (cards.length <= 10) return [cards]
  return [cards.slice(0, 10), cards.slice(10)]
}

function bidText(b: SeatBubble): string {
  const base = b.bidScore ? `叫 ${b.bidScore} 分` : '不叫'
  return b.autoTrustee ? `${base}（托管）` : base
}

const stepHighlight = computed(() => {
  const act = lastAction.value
  if (!act) return ''
  if (act.kind === DdzReplayLandlordDecide) return `${seatName(act.seat ?? 0)} 成为地主 (${act.bidScore}分)`
  if (act.kind === DdzReplayPlay) {
    const pt = act.patternType
    if (pt === proto.DdzPatternType.DdzPatternRocket) return '王炸！倍数 ×2'
    if (pt === proto.DdzPatternType.DdzPatternBomb) return '炸弹！倍数 ×2'
    if (finished.value) {
      if (props.summary.springType === proto.DdzSpringType.DdzSpringLandlord) return '春天！地主大胜'
      if (props.summary.springType === proto.DdzSpringType.DdzSpringFarmer) return '反春！农民大胜'
      return props.summary.landlordWon ? '终局 · 地主获胜' : '终局 · 农民获胜'
    }
  }
  return ''
})

const currentStepText = computed(() => {
  const act = lastAction.value
  if (!act) return `发牌完毕 · ${seatName(props.replay.firstBidSeat ?? 0)} 先叫分`
  const name = seatName(act.seat ?? 0)
  const auto = act.autoTrustee ? '（托管）' : ''
  switch (act.kind) {
    case DdzReplayBid:
      return `${name}${auto} ${act.bidScore ? `叫 ${act.bidScore} 分` : '不叫'}`
    case DdzReplayLandlordDecide:
      return `${name} 叫 ${act.bidScore} 分成为地主，获得 3 张底牌`
    case DdzReplayPlay:
      return `${name}${auto} 打出 ${patternLabel(act.patternType)}`
    case DdzReplayPass:
      return `${name}${auto} 不出`
    default:
      return '牌局动作'
  }
})

function stop() {
  if (timer !== undefined) {
    window.clearTimeout(timer)
    timer = undefined
  }
}

function schedule() {
  stop()
  if (paused.value || finished.value) return
  timer = window.setTimeout(() => {
    step.value += 1
    schedule()
  }, speed.value === 2 ? 500 : 1000)
}

function stepTo(target: number) {
  stop()
  paused.value = true
  step.value = Math.max(0, Math.min(actions.value.length, target))
}

function togglePlay() {
  if (finished.value) {
    step.value = 0
    paused.value = false
    schedule()
    return
  }
  paused.value = !paused.value
  schedule()
}

function toggleSpeed() {
  speed.value = speed.value === 1 ? 2 : 1
  if (!paused.value && !finished.value) {
    schedule()
  }
}

watch(
  () => props.replay.replayId,
  () => {
    step.value = 0
    paused.value = false
    schedule()
  },
)

onMounted(() => {
  fullscreenDialog.value?.showModal()
  schedule()
})

onUnmounted(() => {
  stop()
  if (fullscreenDialog.value?.open) {
    fullscreenDialog.value.close()
  }
})
</script>

<style scoped>
.ddz-replay-fullscreen {
  width: 100vw;
  height: 100dvh;
  max-width: none;
  max-height: none;
  margin: 0;
  padding: 0;
  border: 0;
  background: #09171a;
  color: #f6f1e2;
  overflow: hidden;
}
.ddz-replay-fullscreen::backdrop {
  background: #040d10;
}
.ddz-room {
  width: 100%;
  height: 100%;
  min-height: 100dvh;
  background: radial-gradient(ellipse at 50% 42%, #1d4945 0%, #102a2d 58%, #09171a 100%);
  display: grid;
  grid-template-rows: auto 1fr auto;
  overflow: hidden;
}
.ddz-topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 10px 24px;
  background: rgba(8, 22, 25, 0.88);
  border-bottom: 1px solid rgba(202, 173, 114, 0.38);
}
.room-meta {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.back-btn {
  font-weight: 600;
  color: #f6dfaa;
}
.tier-pill {
  padding: 4px 12px;
  border-radius: 999px;
  background: linear-gradient(90deg, #a88647, #dfc284);
  color: #281f12;
  font: 700 14px var(--display);
}
.meta-item {
  font-size: 13px;
  color: #cbd7cf;
}
.meta-item b {
  color: #ffe299;
  font-size: 15px;
}
.meta-item.mult.hot b {
  color: #ff9c59;
  font-size: 18px;
}
.outcome-pill {
  font-size: 12px;
  padding: 2px 10px;
  border-radius: 999px;
  font-weight: 700;
}
.outcome-pill.lord {
  background: rgba(185, 56, 34, 0.35);
  color: #ffcf9e;
  border: 1px solid rgba(220, 100, 68, 0.55);
}
.outcome-pill.farmer {
  background: rgba(39, 99, 85, 0.45);
  color: #a6f2d0;
  border: 1px solid rgba(90, 184, 146, 0.5);
}
.bottom-cards-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 14px;
  border-radius: 10px;
  background: rgba(14, 34, 38, 0.88);
  border: 1px solid rgba(202, 173, 114, 0.34);
}
.bottom-cards-bar.revealed {
  border-color: rgba(242, 204, 120, 0.8);
  box-shadow: 0 0 14px rgba(242, 204, 120, 0.24);
}
.bottom-label {
  font: 600 13px var(--display);
  color: #e4ca90;
  writing-mode: vertical-rl;
  letter-spacing: 0.14em;
}
.bottom-slots {
  display: flex;
  gap: 6px;
}
.top-right-meta {
  display: flex;
  align-items: center;
  gap: 10px;
}
.replay-tag {
  font-size: 12px;
  padding: 3px 10px;
  border-radius: 999px;
  background: rgba(237, 205, 136, 0.16);
  border: 1px solid rgba(237, 205, 136, 0.45);
  color: #f5db9c;
  font-weight: 600;
}
.end-time {
  font-size: 12px;
  color: #b5c6bc;
}

/* 全屏三方牌桌区域 */
.table-arena {
  display: grid;
  grid-template-columns: minmax(275px, 320px) 1fr minmax(275px, 320px);
  align-items: center;
  gap: 18px;
  padding: 20px 26px 12px;
  min-height: 0;
}
.opponent {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 14px;
  border-radius: 14px;
  background: rgba(9, 24, 28, 0.68);
  border: 1px solid rgba(187, 159, 104, 0.32);
  transition: border-color 0.2s, box-shadow 0.2s;
}
.opponent.right {
  align-items: flex-end;
}
.opponent.active {
  border-color: #f4ce7c;
  box-shadow: 0 0 22px rgba(244, 206, 124, 0.34);
}
.seat-card {
  display: flex;
  align-items: center;
  gap: 12px;
}
.seat-avatar {
  position: relative;
  width: 48px;
  height: 48px;
  border-radius: 10px;
  display: grid;
  place-items: center;
  font: 700 22px var(--display);
  color: #fff2cc;
  background: radial-gradient(at 25% 10%, #4d8a7e, #15393b);
  border: 1px solid #d4b477;
  flex-shrink: 0;
}
.seat-avatar.lord {
  background: radial-gradient(at 25% 10%, #c65336, #5e1d14);
  border-color: #f6c978;
}
.role-chip {
  position: absolute;
  bottom: -6px;
  left: 50%;
  transform: translateX(-50%);
  font-size: 10px;
  padding: 1px 6px;
  border-radius: 4px;
  white-space: nowrap;
  font-weight: 700;
}
.role-chip.lord {
  background: #b93822;
  color: #ffefc7;
}
.role-chip.farmer {
  background: #276355;
  color: #daf7ea;
}
.seat-info {
  display: grid;
  gap: 3px;
}
.seat-info.right-align {
  text-align: right;
}
.seat-info strong {
  font-size: 16px;
  color: #f7ebd1;
}
.seat-info small {
  font-size: 12px;
  color: #b7c8bf;
}
.seat-info small b {
  color: #ffe39d;
}
.delta {
  font-size: 13px;
  font-weight: 700;
}
.delta.pos {
  color: #6ee7a8;
}
.delta.neg {
  color: #f88989;
}
.side-open-hand {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.right-hand {
  align-items: flex-end;
}
.hand-row {
  display: flex;
  align-items: center;
}
.right-row {
  justify-content: flex-end;
}
.cleared-tag {
  font-size: 13px;
  color: #7ee3b0;
  padding: 5px 12px;
  border-radius: 6px;
  background: rgba(74, 222, 128, 0.14);
}
.cleared-tag.big {
  font-size: 15px;
  padding: 10px 20px;
}

/* 中央三方出牌与特效区 */
.center-stage {
  display: grid;
  grid-template-rows: 1fr auto 1fr;
  align-items: center;
  gap: 18px;
  height: 100%;
  min-height: 260px;
}
.opponent-bubbles {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px;
  align-items: center;
}
.bubble-zone {
  min-height: 70px;
  display: flex;
  align-items: center;
}
.left-zone {
  justify-content: flex-start;
}
.right-zone {
  justify-content: flex-end;
}
.center-banner-wrap {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
}
.effect-banner {
  padding: 8px 26px;
  border-radius: 999px;
  background: linear-gradient(90deg, rgba(168, 52, 28, 0.92), rgba(212, 134, 42, 0.94));
  border: 2px solid #ffe49e;
  color: #fff8e2;
  font: 700 22px var(--display);
  letter-spacing: 0.14em;
  box-shadow: 0 12px 28px rgba(0, 0, 0, 0.45);
}
.phase-indicator {
  padding: 7px 20px;
  border-radius: 999px;
  background: rgba(8, 22, 26, 0.76);
  border: 1px solid rgba(196, 169, 115, 0.38);
  color: #e2ece4;
  font-size: 14px;
}
.self-bubble {
  min-height: 70px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.bubble-text {
  display: inline-block;
  padding: 7px 18px;
  border-radius: 999px;
  background: rgba(12, 30, 34, 0.9);
  border: 1px solid rgba(233, 200, 128, 0.55);
  color: #ffebb6;
  font: 700 16px var(--display);
}
.bubble-text.pass {
  color: #9cb0ab;
  border-color: rgba(156, 176, 171, 0.35);
}
.played-fan {
  display: flex;
  align-items: center;
  flex-wrap: nowrap;
}

/* 底部自己手牌与控制区（对齐 DdzRoomView） */
.self-dock {
  padding: 12px 26px 18px;
  background: linear-gradient(180deg, rgba(8, 22, 25, 0.45), rgba(7, 19, 22, 0.96));
  border-top: 1px solid rgba(202, 173, 114, 0.32);
  transition: border-color 0.2s;
}
.self-dock.active {
  border-top-color: #f4ce7c;
}
.action-bar {
  display: grid;
  grid-template-columns: 1fr auto 1fr;
  align-items: center;
  gap: 14px;
  margin-bottom: 10px;
}
.my-badge {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 14px;
  color: #e6dfd0;
}
.my-badge small {
  color: #b7c8bf;
}
.role-tag {
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 4px;
  font-weight: 700;
}
.role-tag.lord {
  background: #b93822;
  color: #ffefc7;
}
.role-tag.farmer {
  background: #276355;
  color: #daf7ea;
}
.role-tag.pending {
  background: #33464b;
  color: #cbd5d1;
}
.controls {
  display: flex;
  align-items: center;
  gap: 10px;
}
.act-btn {
  border-radius: 7px;
  border: 1px solid #7f9a94;
  background: #1f3c3f;
  color: #f4eedf;
  padding: 8px 18px;
  font: 700 15px var(--display);
  letter-spacing: 0.08em;
}
.act-btn.muted {
  background: #2b3a3e;
  border-color: #6b7d80;
}
.act-btn.hint {
  background: #26594f;
  border-color: #6eb8a3;
}
.act-btn.gold {
  background: linear-gradient(100deg, #b99755, #f5dfa2 50%, #cca760);
  border-color: #eed190;
  color: #2b2112;
}
.progress-box {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
}
.counter {
  font-size: 13px;
  color: #cbd7cf;
  white-space: nowrap;
}
.counter b {
  color: #f4cf81;
  font-size: 17px;
}
progress {
  width: 150px;
  height: 6px;
  accent-color: #cba770;
}
.my-open-hand {
  display: flex;
  justify-content: center;
  align-items: flex-end;
  min-height: 108px;
  padding: 6px 12px 2px;
  overflow-x: auto;
}

@media (max-width: 980px) {
  .table-arena {
    grid-template-columns: 1fr 1fr;
    grid-template-rows: auto auto;
    overflow-y: auto;
  }
  .center-stage {
    grid-column: 1 / -1;
    order: 3;
    min-height: 150px;
  }
  .action-bar {
    grid-template-columns: 1fr;
    justify-items: center;
  }
  .progress-box {
    justify-content: center;
  }
}
</style>
