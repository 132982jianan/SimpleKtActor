<template>
  <dialog
    ref="fullscreenDialog"
    class="mj-replay-fullscreen"
    aria-label="麻将全屏明牌复盘"
    @cancel.prevent="emit('back')"
  >
    <main class="mj-replay-stage">
      <!-- 底层：与正式对局一致的 Three.js 3D 透视麻将牌桌（开启四家明牌模式） -->
      <MjTable3D
        :seats="tableSeats"
        :active-rel="activeRel"
        :winds="relativeWinds"
        :countdown-text="compassStepText"
        :wall-remain="boardState.wallRemain"
        :latest-discard-rel="latestDiscardRel"
        :latest-discard-idx="latestDiscardIdx"
        :reveal-all-hands="true"
        :table-watermark="`明牌复盘 · ${summary.tierName || '经典大众麻将'}`"
      />

      <!-- 顶层 HUD 交互层 -->
      <div class="replay-hud-layer">
        <!-- 左上角：返回历史与局情信息卡 -->
        <section class="hud-top-left">
          <div class="top-row">
            <button class="back-btn" type="button" @click="emit('back')">‹ 返回历史</button>
            <span class="tier-badge">{{ summary.tierName || '经典大众麻将' }}</span>
            <span class="open-tag">四家明牌</span>
          </div>
          <div class="meta-card">
            <div class="meta-line">
              <span>底分 <b>{{ String(summary.baseScore ?? 0) }}</b> 豆</span>
              <span class="end-chip">{{ endTypeLabel(summary.endType) }}</span>
              <span v-if="(summary.maxMultiplier ?? 0) > 0">最高 <b>×{{ summary.maxMultiplier }}</b> 倍</span>
            </div>
            <time class="meta-time">{{ endedTimeText }}</time>
          </div>
        </section>

        <!-- 对家（上方）玩家名牌 -->
        <div class="seat-anchor anchor-top">
          <MjSeatBadge
            :name="seatName(topSeat)"
            :wind="relativeWinds[2]"
            :dealer="summary.dealerSeat === topSeat"
            :active="currentAction?.seat === topSeat"
            :winner="!!seatSummary(topSeat)?.isWinner"
            :delta-text="`${formatDelta(seatSummary(topSeat)?.beansDelta)} 豆`"
            :delta-positive="Number(seatSummary(topSeat)?.beansDelta ?? 0) >= 0"
            :win-label="winLabelFor(topSeat)"
            align="top"
            compact
          />
        </div>

        <!-- 上家（左侧）玩家名牌 -->
        <div class="seat-anchor anchor-left">
          <MjSeatBadge
            :name="seatName(leftSeat)"
            :wind="relativeWinds[3]"
            :dealer="summary.dealerSeat === leftSeat"
            :active="currentAction?.seat === leftSeat"
            :winner="!!seatSummary(leftSeat)?.isWinner"
            :delta-text="`${formatDelta(seatSummary(leftSeat)?.beansDelta)} 豆`"
            :delta-positive="Number(seatSummary(leftSeat)?.beansDelta ?? 0) >= 0"
            :win-label="winLabelFor(leftSeat)"
            align="left"
          />
        </div>

        <!-- 下家（右侧）玩家名牌 -->
        <div class="seat-anchor anchor-right">
          <MjSeatBadge
            :name="seatName(rightSeat)"
            :wind="relativeWinds[1]"
            :dealer="summary.dealerSeat === rightSeat"
            :active="currentAction?.seat === rightSeat"
            :winner="!!seatSummary(rightSeat)?.isWinner"
            :delta-text="`${formatDelta(seatSummary(rightSeat)?.beansDelta)} 豆`"
            :delta-positive="Number(seatSummary(rightSeat)?.beansDelta ?? 0) >= 0"
            :win-label="winLabelFor(rightSeat)"
            align="right"
          />
        </div>

        <!-- 底部（视角主位）玩家名牌 -->
        <div class="seat-anchor anchor-self">
          <MjSeatBadge
            :name="seatName(bottomSeat)"
            :wind="relativeWinds[0]"
            :dealer="summary.dealerSeat === bottomSeat"
            :active="currentAction?.seat === bottomSeat"
            :winner="!!seatSummary(bottomSeat)?.isWinner"
            :delta-text="`${formatDelta(seatSummary(bottomSeat)?.beansDelta)} 豆`"
            :delta-positive="Number(seatSummary(bottomSeat)?.beansDelta ?? 0) >= 0"
            :win-label="winLabelFor(bottomSeat)"
            :is-me-tag="isViewerBottom"
            align="bottom"
            compact
          />
        </div>

        <!-- 中央动作特效横幅（吃/碰/杠/胡/流局） -->
        <transition name="fx-pop">
          <div v-if="actionEffectText" class="effect-burst" role="status">
            {{ actionEffectText }}
          </div>
        </transition>

        <!-- 底部控制浮条 + 底部视角明牌手牌与副露（与正常打牌手感一致） -->
        <footer class="replay-bottom-dock">
          <!-- 精巧悬浮回放进度与倍速控制条 -->
          <div class="playback-pill">
            <div class="pb-left">
              <strong class="step-desc">{{ currentStepText }}</strong>
              <small class="step-counter">第 {{ step }} / {{ actions.length }} 步</small>
            </div>

            <div class="pb-controls">
              <button class="pb-btn" type="button" :disabled="step <= 0" @click="stepTo(0)">开局</button>
              <button class="pb-btn" type="button" :disabled="step <= 0" @click="stepTo(step - 1)">上一步</button>
              <button class="pb-btn gold" type="button" @click="togglePlay">
                {{ step >= actions.length ? '重播' : paused ? '播放' : '暂停' }}
              </button>
              <button class="pb-btn" type="button" :disabled="step >= actions.length" @click="stepTo(step + 1)">下一步</button>
              <button class="pb-btn speed" type="button" @click="cycleSpeed">{{ speedLabel }}</button>
              <input
                type="range"
                min="0"
                :max="actions.length"
                :value="step"
                class="scrubber"
                aria-label="回放进度条"
                @input="onScrub"
              />
            </div>
          </div>

          <!-- 底部视角明牌手牌与副露区 -->
          <div class="bottom-open-dock">
            <div v-if="boardState.melds[bottomSeat].length" class="self-melds">
              <div v-for="(m, mIdx) in boardState.melds[bottomSeat]" :key="mIdx" class="meld-group">
                <span class="meld-tag">{{ m.label }}</span>
                <div class="meld-tiles">
                  <MjTile
                    v-for="(t, tIdx) in m.tiles"
                    :key="tIdx"
                    :tile="t"
                    size="sm"
                    stance="flat"
                  />
                </div>
              </div>
            </div>

            <div class="hand-tiles" aria-label="下方明牌手牌">
              <MjTile
                v-for="(t, idx) in bottomHandSplit.mainTiles"
                :key="`bm-${idx}-${t}`"
                :tile="t"
                size="lg"
                stance="stand"
                :highlight="isBottomTileHighlighted(t, idx, false)"
              />
              <MjTile
                v-if="bottomHandSplit.drawnTile >= 0"
                :tile="bottomHandSplit.drawnTile"
                size="lg"
                stance="stand"
                drawn
                :highlight="currentAction?.seat === bottomSeat"
              />
            </div>
          </div>
        </footer>
      </div>
    </main>
  </dialog>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { proto } from '../../proto/game_proto'
import type { ProtoView } from '../../net/protoView'
import { useGameStore } from '../../stores/gameStore'
import { endTypeLabel, sortTilesAsc, tileShortName } from '../../utils/mjRules'
import MjTable3D, { type Mj3dSeatView } from './MjTable3D.vue'
import MjSeatBadge from './MjSeatBadge.vue'
import MjTile from './MjTile.vue'

const props = defineProps<{
  replay: ProtoView<proto.IMjReplayPlayResp>
  summary: ProtoView<proto.IMjReplaySummary>
}>()

const emit = defineEmits<{
  back: []
}>()

const gameStore = useGameStore()
const WIND_CYCLE = ['东', '南', '西', '北']

const fullscreenDialog = ref<HTMLDialogElement | null>(null)
const step = ref(0)
const paused = ref(false)
const speedIndex = ref(1) // 0=0.5x(1800ms), 1=1x(1000ms), 2=2x(500ms)
const SPEEDS = [
  { label: '0.5×', ms: 1800 },
  { label: '1×', ms: 1000 },
  { label: '2×', ms: 500 },
]
let timer: number | undefined

const speedLabel = computed(() => SPEEDS[speedIndex.value].label)
const actions = computed(() => props.replay.actions || [])
const currentAction = computed(() => (step.value > 0 ? actions.value[step.value - 1] : null))

// 将观看视角锚定到当前登录玩家座位（若找不到则默认庄家位）
const viewerSeatInfo = computed(() =>
  (props.summary.seats || []).find((s) => s.playerId && s.playerId === gameStore.myPlayerId) || null,
)
const isViewerBottom = computed(() => !!viewerSeatInfo.value)
const bottomSeat = computed(() => viewerSeatInfo.value?.seat ?? props.summary.dealerSeat ?? 0)
const rightSeat = computed(() => (bottomSeat.value + 1) % 4)
const topSeat = computed(() => (bottomSeat.value + 2) % 4)
const leftSeat = computed(() => (bottomSeat.value + 3) % 4)

const formatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
})
const endedTimeText = computed(() => formatter.format(Number(props.summary.endedAt ?? 0)))

function seatSummary(seat: number) {
  return (props.summary.seats || []).find((s) => s.seat === seat)
}

function seatName(seat: number): string {
  return seatSummary(seat)?.nickname || `座位 ${seat + 1}`
}

function winLabelFor(seat: number): string {
  const s = seatSummary(seat)
  if (!s?.isWinner) return ''
  return `胡 ${s.totalFan ?? 0}番×${s.finalMultiplier ?? 1}`
}

function windForSeat(absSeat: number): string {
  const dealer = props.summary.dealerSeat ?? 0
  const offset = ((absSeat - dealer) % 4 + 4) % 4
  return WIND_CYCLE[offset]
}

const relativeWinds = computed<[string, string, string, string]>(() => [
  windForSeat(bottomSeat.value),
  windForSeat(rightSeat.value),
  windForSeat(topSeat.value),
  windForSeat(leftSeat.value),
])

function formatDelta(val: string | number | null | undefined): string {
  const num = Number(val ?? 0)
  return (num > 0 ? '+' : '') + String(num)
}

function removeOnce(arr: number[], tiles: number[]) {
  for (const t of tiles) {
    const idx = arr.indexOf(t)
    if (idx >= 0) arr.splice(idx, 1)
  }
}

const boardState = computed(() => {
  const hands: number[][] = [[], [], [], []]
  const melds: { label: string; tiles: number[]; isAnGang?: boolean }[][] = [[], [], [], []]
  const discards: number[][] = [[], [], [], []]
  const drawnTile: number[] = [-1, -1, -1, -1]
  let wallRemain = props.replay.initialWallCount ?? 83
  let lastDiscardSeat = -1

  for (const initHand of props.replay.initialHands || []) {
    const s = initHand.seat ?? 0
    if (s >= 0 && s < 4) {
      hands[s] = sortTilesAsc([...(initHand.cards || [])])
    }
  }

  const K = proto.MjReplayActionKind
  const limit = Math.min(step.value, actions.value.length)
  for (let i = 0; i < limit; i++) {
    const act = actions.value[i]
    const s = act.seat ?? -1
    const tile = act.tile ?? -1
    const fromSeat = act.fromSeat ?? -1
    const mTiles = [...(act.meldTiles || [])]
    wallRemain = act.wallRemainAfter ?? wallRemain

    if (s < 0 || s >= 4) continue
    switch (act.kind) {
      case K.MjReplayDraw:
      case K.MjReplayDrawTail:
        if (tile >= 0) {
          hands[s].push(tile)
          hands[s].sort((a, b) => a - b)
          drawnTile.fill(-1)
          drawnTile[s] = tile
        }
        break
      case K.MjReplayDiscard:
        if (tile >= 0) {
          removeOnce(hands[s], [tile])
          discards[s].push(tile)
          drawnTile[s] = -1
          lastDiscardSeat = s
        }
        break
      case K.MjReplayChi: {
        const handUsed = [...mTiles]
        removeOnce(handUsed, [tile])
        removeOnce(hands[s], handUsed)
        if (fromSeat >= 0 && fromSeat < 4 && discards[fromSeat][discards[fromSeat].length - 1] === tile) {
          discards[fromSeat].pop()
        }
        melds[s].push({ label: '吃', tiles: mTiles })
        drawnTile.fill(-1)
        lastDiscardSeat = -1
        break
      }
      case K.MjReplayPeng:
        removeOnce(hands[s], [tile, tile])
        if (fromSeat >= 0 && fromSeat < 4 && discards[fromSeat][discards[fromSeat].length - 1] === tile) {
          discards[fromSeat].pop()
        }
        melds[s].push({ label: '碰', tiles: mTiles })
        drawnTile.fill(-1)
        lastDiscardSeat = -1
        break
      case K.MjReplayZhiGang:
        removeOnce(hands[s], [tile, tile, tile])
        if (fromSeat >= 0 && fromSeat < 4 && discards[fromSeat][discards[fromSeat].length - 1] === tile) {
          discards[fromSeat].pop()
        }
        melds[s].push({ label: '直杠', tiles: mTiles })
        drawnTile.fill(-1)
        lastDiscardSeat = -1
        break
      case K.MjReplayBuGang: {
        removeOnce(hands[s], [tile])
        const pengIdx = melds[s].findIndex((m) => m.label === '碰' && m.tiles[0] === tile)
        if (pengIdx >= 0) {
          melds[s][pengIdx] = { label: '补杠', tiles: mTiles }
        } else {
          melds[s].push({ label: '补杠', tiles: mTiles })
        }
        drawnTile[s] = -1
        break
      }
      case K.MjReplayAnGang:
        removeOnce(hands[s], [tile, tile, tile, tile])
        melds[s].push({ label: '暗杠', tiles: mTiles, isAnGang: true })
        drawnTile[s] = -1
        break
      case K.MjReplayHu:
        if (fromSeat !== s && tile >= 0) {
          hands[s].push(tile)
          hands[s].sort((a, b) => a - b)
          drawnTile.fill(-1)
          drawnTile[s] = tile
        }
        break
    }
  }

  return { hands, melds, discards, drawnTile, wallRemain, lastDiscardSeat }
})

const activeRel = computed<number>(() => {
  const s = currentAction.value?.seat ?? (step.value === 0 ? props.summary.dealerSeat ?? 0 : -1)
  if (s === bottomSeat.value) return 0
  if (s === rightSeat.value) return 1
  if (s === topSeat.value) return 2
  if (s === leftSeat.value) return 3
  return -1
})

const compassStepText = computed(() => String(step.value).padStart(2, '0'))

function buildOpenSeat3d(absSeat: number): Mj3dSeatView {
  return {
    seat: absSeat,
    handCount: boardState.value.hands[absSeat].length,
    openHand: boardState.value.hands[absSeat],
    drawnTile: boardState.value.drawnTile[absSeat],
    melds: boardState.value.melds[absSeat].map((m) => ({
      tiles: m.tiles,
      // 明牌复盘时暗杠也亮明展示
      anGangHidden: false,
    })),
    discards: boardState.value.discards[absSeat],
  }
}

const tableSeats = computed<[Mj3dSeatView, Mj3dSeatView, Mj3dSeatView, Mj3dSeatView]>(() => [
  buildOpenSeat3d(bottomSeat.value),
  buildOpenSeat3d(rightSeat.value),
  buildOpenSeat3d(topSeat.value),
  buildOpenSeat3d(leftSeat.value),
])

const latestDiscardRel = computed<number>(() => {
  const s = boardState.value.lastDiscardSeat
  if (s < 0) return -1
  if (s === bottomSeat.value) return 0
  if (s === rightSeat.value) return 1
  if (s === topSeat.value) return 2
  if (s === leftSeat.value) return 3
  return -1
})

const latestDiscardIdx = computed<number>(() => {
  const rel = latestDiscardRel.value
  if (rel < 0) return -1
  const list = tableSeats.value[rel].discards
  return list.length > 0 ? list.length - 1 : -1
})

const bottomHandSplit = computed(() => {
  const sorted = [...boardState.value.hands[bottomSeat.value]]
  const drawn = boardState.value.drawnTile[bottomSeat.value]
  if (drawn < 0) return { mainTiles: sorted, drawnTile: -1 }
  const idx = sorted.lastIndexOf(drawn)
  if (idx < 0) return { mainTiles: sorted, drawnTile: -1 }
  sorted.splice(idx, 1)
  return { mainTiles: sorted, drawnTile: drawn }
})

function isBottomTileHighlighted(tile: number, idx: number, isDrawn: boolean): boolean {
  if (isDrawn) return true
  const act = currentAction.value
  if (!act || act.seat !== bottomSeat.value) return false
  if (bottomHandSplit.value.drawnTile >= 0) return false
  return act.tile === tile && idx === bottomHandSplit.value.mainTiles.lastIndexOf(tile)
}

const actionEffectText = computed(() => {
  const act = currentAction.value
  if (!act) return ''
  const K = proto.MjReplayActionKind
  const name = seatName(act.seat ?? 0)
  switch (act.kind) {
    case K.MjReplayChi: return `${name} · 吃！`
    case K.MjReplayPeng: return `${name} · 碰！`
    case K.MjReplayZhiGang: return `${name} · 直杠！`
    case K.MjReplayBuGang: return `${name} · 补杠！`
    case K.MjReplayAnGang: return `${name} · 暗杠！`
    case K.MjReplayHu: return `${name} · 胡牌！`
    case K.MjReplayLiuju: return '牌墙已空 · 荒庄流局'
    default: return ''
  }
})

const currentStepText = computed(() => {
  const act = currentAction.value
  if (!act) return '起手发牌完成 · 庄家先出牌'
  const K = proto.MjReplayActionKind
  if (act.kind === K.MjReplayLiuju) return '牌墙已空 · 荒庄流局'
  const name = seatName(act.seat ?? 0)
  const tName = (act.tile ?? -1) >= 0 ? tileShortName(act.tile!) : ''
  const auto = act.autoTrustee ? '（托管）' : ''
  switch (act.kind) {
    case K.MjReplayDraw: return `${name} 摸牌 ${tName}`
    case K.MjReplayDrawTail: return `${name} 杠后补摸 ${tName}`
    case K.MjReplayDiscard: return `${name} 打出 ${tName}${auto}`
    case K.MjReplayChi: return `${name} 吃 ${tName}`
    case K.MjReplayPeng: return `${name} 碰 ${tName}`
    case K.MjReplayZhiGang: return `${name} 直杠 ${tName}`
    case K.MjReplayBuGang: return `${name} 补杠 ${tName}`
    case K.MjReplayAnGang: return `${name} 暗杠 ${tName}`
    case K.MjReplayHu: return `${name} 胡牌 ${tName}${auto}！`
    default: return '对局动作'
  }
})

function stopTimer() {
  window.clearTimeout(timer)
  timer = undefined
}

function scheduleNext() {
  stopTimer()
  if (paused.value || step.value >= actions.value.length) return
  timer = window.setTimeout(() => {
    step.value += 1
    scheduleNext()
  }, SPEEDS[speedIndex.value].ms)
}

function stepTo(target: number) {
  paused.value = true
  stopTimer()
  step.value = Math.max(0, Math.min(target, actions.value.length))
}

function onScrub(ev: Event) {
  const val = Number((ev.target as HTMLInputElement).value)
  stepTo(val)
}

function togglePlay() {
  if (step.value >= actions.value.length) {
    step.value = 0
    paused.value = false
    scheduleNext()
    return
  }
  paused.value = !paused.value
  scheduleNext()
}

function cycleSpeed() {
  speedIndex.value = (speedIndex.value + 1) % SPEEDS.length
  if (!paused.value && step.value < actions.value.length) {
    scheduleNext()
  }
}

onMounted(() => {
  fullscreenDialog.value?.showModal()
  scheduleNext()
})

onUnmounted(() => {
  stopTimer()
  if (fullscreenDialog.value?.open) {
    fullscreenDialog.value.close()
  }
})
</script>

<style scoped>
.mj-replay-fullscreen {
  position: fixed;
  inset: 0;
  margin: 0;
  padding: 0;
  border: 0;
  width: 100vw;
  height: 100vh;
  max-width: none;
  max-height: none;
  background: #280d18;
  overflow: hidden;
}
.mj-replay-fullscreen::backdrop {
  background: #1d0911;
}

.mj-replay-stage {
  position: relative;
  width: 100vw;
  height: 100vh;
  overflow: hidden;
  background: #280d18;
  color: #f6eedb;
  user-select: none;
  font-family: 'Microsoft YaHei', 'PingFang SC', sans-serif;
}

.replay-hud-layer {
  position: relative;
  z-index: 10;
  width: 100%;
  height: 100%;
  pointer-events: none;
}

/* 左上角返回与局情信息卡 */
.hud-top-left {
  position: absolute;
  top: 12px;
  left: 16px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  pointer-events: auto;
}
.top-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.back-btn {
  padding: 5px 13px;
  border-radius: 999px;
  border: 1px solid rgba(235, 200, 128, 0.55);
  background: rgba(16, 20, 30, 0.86);
  color: #fff3d2;
  font-size: 12px;
  font-weight: 700;
  cursor: pointer;
}
.back-btn:hover {
  border-color: #fde047;
  background: rgba(34, 42, 56, 0.92);
}
.tier-badge {
  padding: 4px 12px;
  border-radius: 999px;
  background: linear-gradient(100deg, #b8893c, #f0d082 55%, #c49342);
  color: #261909;
  font-weight: 800;
  font-size: 12px;
}
.open-tag {
  padding: 4px 10px;
  border-radius: 999px;
  background: rgba(13, 148, 136, 0.28);
  border: 1px solid rgba(94, 234, 212, 0.55);
  color: #7df2e0;
  font-size: 12px;
  font-weight: 700;
}
.meta-card {
  padding: 7px 12px;
  border-radius: 10px;
  background: rgba(18, 12, 22, 0.74);
  border: 1px solid rgba(226, 191, 118, 0.32);
  backdrop-filter: blur(5px);
  display: flex;
  flex-direction: column;
  gap: 3px;
  font-size: 12px;
  color: #dfd3be;
}
.meta-line {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.meta-line b {
  color: #fde68a;
}
.end-chip {
  padding: 1px 7px;
  border-radius: 999px;
  background: rgba(245, 158, 11, 0.24);
  border: 1px solid rgba(251, 191, 36, 0.55);
  color: #fde68a;
  font-size: 11px;
  font-weight: 700;
}
.meta-time {
  font-size: 11px;
  color: #a6b9b4;
}

/* 四方位玩家名牌定位（与正式对局一致） */
.seat-anchor {
  position: absolute;
  z-index: 15;
}
.anchor-top {
  top: 12px;
  right: max(18px, 12vw);
}
.anchor-left {
  left: 14px;
  top: 40%;
  transform: translateY(-50%);
}
.anchor-right {
  right: 14px;
  top: 40%;
  transform: translateY(-50%);
}
.anchor-self {
  left: 14px;
  bottom: 18px;
}

/* 中央动作特效横幅 */
.effect-burst {
  position: absolute;
  top: 34%;
  left: 50%;
  transform: translate(-50%, -50%);
  padding: 9px 32px;
  border-radius: 999px;
  background: linear-gradient(100deg, rgba(168, 42, 16, 0.94), rgba(217, 119, 6, 0.94), rgba(168, 42, 16, 0.94));
  border: 2px solid #fef08a;
  color: #fffbeb;
  font: 900 22px 'STKaiti', 'KaiTi', serif;
  letter-spacing: 0.14em;
  text-shadow: 0 2px 6px rgba(0, 0, 0, 0.65);
  box-shadow: 0 0 24px rgba(250, 204, 21, 0.65), 0 12px 28px rgba(0, 0, 0, 0.58);
  z-index: 30;
}
.fx-pop-enter-active,
.fx-pop-leave-active {
  transition: opacity 0.22s ease, transform 0.22s cubic-bezier(0.22, 1, 0.36, 1);
}
.fx-pop-enter-from,
.fx-pop-leave-to {
  opacity: 0;
  transform: translate(-50%, -50%) scale(0.76);
}

/* 底部控制浮条 + 底部明牌手牌停靠区 */
.replay-bottom-dock {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 10px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  z-index: 20;
  pointer-events: none;
}

.playback-pill {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  flex-wrap: wrap;
  padding: 7px 14px;
  border-radius: 999px;
  background: rgba(10, 22, 28, 0.86);
  border: 1px solid rgba(226, 191, 118, 0.5);
  box-shadow: 0 8px 22px rgba(0, 0, 0, 0.52);
  backdrop-filter: blur(8px);
  max-width: 94vw;
  pointer-events: auto;
}

.pb-left {
  display: flex;
  align-items: center;
  gap: 10px;
}
.step-desc {
  font-size: 13px;
  color: #ffefc4;
  white-space: nowrap;
}
.step-counter {
  font-size: 11px;
  color: #96d6cd;
  white-space: nowrap;
}

.pb-controls {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.pb-btn {
  padding: 4px 10px;
  border-radius: 999px;
  border: 1px solid rgba(180, 206, 202, 0.35);
  background: rgba(24, 48, 56, 0.88);
  color: #f3ecda;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}
.pb-btn:hover:not(:disabled) {
  border-color: #fde68a;
  background: rgba(36, 70, 80, 0.94);
}
.pb-btn:disabled {
  opacity: 0.42;
  cursor: default;
}
.pb-btn.gold {
  padding: 4px 14px;
  background: linear-gradient(180deg, #f3da97, #c79844);
  border-color: #fef08a;
  color: #271a07;
  font-weight: 800;
}
.pb-btn.speed {
  min-width: 44px;
  color: #7df2e0;
  border-color: rgba(94, 234, 212, 0.45);
}
.scrubber {
  width: 130px;
  accent-color: #f0ca6a;
  cursor: pointer;
}

.bottom-open-dock {
  display: flex;
  align-items: flex-end;
  justify-content: center;
  gap: clamp(10px, 1.4vw, 18px);
  padding: 2px 14px;
  max-width: 98vw;
  pointer-events: auto;
}
.self-melds {
  display: flex;
  align-items: flex-end;
  gap: 8px;
  padding-bottom: 4px;
}
.meld-group {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 3px;
  padding: 4px 6px 6px;
  border-radius: 8px;
  background: rgba(6, 26, 30, 0.56);
  border: 1px solid rgba(230, 198, 124, 0.35);
}
.meld-tag {
  font-size: 10px;
  font-weight: 700;
  color: #fde68a;
}
.meld-tiles {
  display: flex;
  gap: 2px;
}
.hand-tiles {
  display: flex;
  align-items: flex-end;
  gap: 2px;
}

@media (max-width: 960px) {
  .anchor-self {
    bottom: 130px;
    left: 10px;
  }
  .playback-pill {
    border-radius: 14px;
  }
}
</style>
