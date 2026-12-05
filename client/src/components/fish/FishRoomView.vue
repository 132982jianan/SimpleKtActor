<template>
  <main class="fish-room-root">
    <!-- 顶部轻量控制栏 -->
    <header class="fish-topbar">
      <div class="bar-left">
        <span class="tier-badge">{{ fish.tierName || '深海捕鱼' }} · #{{ fish.roomId }}</span>
        <span class="spec-badge">观战 {{ fish.spectatorCount }}/{{ fish.maxSpectators }}</span>
        <span v-if="fish.isFrozenNow" class="freeze-badge">❄️ 冰冻定身 {{ fish.freezeRemainSec }}s</span>
        <span v-if="fish.bigKillBanner" class="kill-ticker">{{ fish.bigKillBanner }}</span>
      </div>
      <div class="bar-right">
        <button class="btn warn sm" @click="showShop = true">弹药商店</button>
        <button v-if="fish.mySeat < 0" class="btn success sm" @click="fish.sitDown(-1)">一键入座</button>
        <button v-else class="btn sm" @click="fish.standUp()">离座观战</button>
        <button class="btn sm" @click="toggleChatDrawer">
          房间聊天<span v-if="unreadChatCount > 0" class="chat-dot">{{ unreadChatCount }}</span>
        </button>
        <button class="btn sm" @click="showGuide = true">鱼种图鉴</button>
        <button class="btn danger sm" @click="fish.leaveRoom()">退出房间</button>
      </div>
    </header>

    <!-- 1280×720 等比例居中深海画布与四方位座位 HUD -->
    <section class="stage-wrap">
      <div class="stage-box" ref="stageBoxRef">
        <canvas
          ref="canvasRef"
          class="fish-canvas"
          @pointermove="onPointerMove"
          @pointerdown="onPointerDown"
          @pointerup="onPointerUp"
          @pointerleave="onPointerUp"
        ></canvas>

        <!-- 观战提示浮标 -->
        <div v-if="fish.mySeat < 0" class="spectator-banner">
          👁️ 当前处于观战模式 · 点击任意空位「点击入座」即可开炮捕鱼
        </div>

        <!-- 四方位炮台座位 HUD（与 0=左下 1=右下 2=左上 3=右上 对齐） -->
        <div
          v-for="seat in fish.seats"
          :key="seat.seat ?? 0"
          class="seat-hud"
          :class="[`seat-pos-${seat.seat}`, { mine: seat.seat === fish.mySeat, empty: isSeatEmpty(seat) }]"
        >
          <template v-if="isSeatEmpty(seat)">
            <button class="empty-seat-btn" @click="fish.sitDown(seat.seat ?? 0)">
              <span class="plus-icon">+</span>
              <span>{{ fish.mySeat >= 0 ? '点击换座' : '点击入座' }}</span>
              <small>{{ (seat.seat ?? 0) + 1 }} 号炮台</small>
            </button>
          </template>
          <template v-else>
            <div class="occupied-card">
              <div class="occ-top">
                <span class="occ-avatar">{{ initialChar(seat.nickname) }}</span>
                <div class="occ-meta">
                  <strong class="occ-name">{{ seat.nickname || '渔夫' }}</strong>
                  <div class="occ-stats">
                    <span class="cannon-tag">{{ seat.cannonLevel || 1 }}x</span>
                    <span class="ammo-val">弹 {{ seat.bullets || '0' }}</span>
                    <span class="bean-val">豆 {{ seat.beans || '0' }}</span>
                  </div>
                </div>
              </div>

              <div v-if="!seat.online" class="offline-pill">
                断线重连中 ({{ disconnectRemainSec(seat.disconnectExpireMs) }}s)
              </div>

              <!-- 本方炮台快捷控制区 -->
              <div v-if="seat.seat === fish.mySeat" class="my-controls">
                <div class="cannon-stepper">
                  <button class="step-btn" :disabled="!canDecreaseCannon" @click="stepCannon(-1)">−</button>
                  <span class="step-label">{{ fish.myCannonLevel }}x 炮</span>
                  <button class="step-btn" :disabled="!canIncreaseCannon" @click="stepCannon(1)">+</button>
                </div>
                <button class="mini-act buy" @click="showShop = true">买弹</button>
                <button
                  class="mini-act auto"
                  :class="{ active: fish.autoFire }"
                  @click="fish.autoFire = !fish.autoFire"
                >
                  {{ fish.autoFire ? '连发中' : '自动连发' }}
                </button>
              </div>
            </div>
          </template>
        </div>
      </div>
    </section>

    <!-- 房间聊天抽屉 -->
    <aside v-if="showChat" class="chat-drawer">
      <header class="drawer-head">
        <strong>捕鱼房间聊天</strong>
        <button class="btn sm" @click="showChat = false">收起</button>
      </header>
      <div class="chat-list" ref="chatListRef">
        <div v-if="gameStore.roomChats.length === 0" class="chat-empty">暂无聊天消息，打个招呼吧！</div>
        <div v-for="msg in gameStore.roomChats" :key="msg.msgUid" class="chat-row">
          <span class="chat-name">{{ msg.senderName }}：</span>
          <span class="chat-text">{{ msg.content }}</span>
        </div>
      </div>
      <form class="chat-form" @submit.prevent="submitChat">
        <input v-model="chatText" class="input chat-input" maxlength="200" placeholder="输入聊天内容..." />
        <button class="btn primary sm" type="submit">发送</button>
      </form>
    </aside>

    <!-- 弹窗：弹药商店 / 图鉴 / 本场战报 -->
    <FishShopModal v-if="showShop" @close="showShop = false" />
    <FishGuideModal v-if="showGuide" @close="showGuide = false" />
    <FishSummaryModal
      v-if="fish.sessionSummary"
      :summary="fish.sessionSummary"
      @close="fish.clearSessionSummary()"
    />
  </main>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { proto } from '../../proto/game_proto'
import type { ProtoView } from '../../net/protoView'
import { useFishStore } from '../../stores/fishStore'
import { useGameStore } from '../../stores/gameStore'
import { getAllowedCannons } from '../../utils/fishArtCatalog'
import { renderFishSceneFrame } from '../../utils/fishCanvasRenderer'
import {
  FISH_CANVAS_HEIGHT,
  FISH_CANVAS_WIDTH,
  clampSeatAngle,
  getSeatAnchor,
} from '../../utils/fishPathMath'
import FishShopModal from './FishShopModal.vue'
import FishGuideModal from './FishGuideModal.vue'
import FishSummaryModal from './FishSummaryModal.vue'

const fish = useFishStore()
const gameStore = useGameStore()

const canvasRef = ref<HTMLCanvasElement | null>(null)
const stageBoxRef = ref<HTMLDivElement | null>(null)
const chatListRef = ref<HTMLDivElement | null>(null)

const showShop = ref(false)
const showGuide = ref(false)
const showChat = ref(false)
const chatText = ref('')
const unreadChatCount = ref(0)
const nowTick = ref(Date.now())

let rafId: number | null = null
let lastFramePerf = 0
let pointerHolding = false
let pointerLogicalX = FISH_CANVAS_WIDTH / 2
let pointerLogicalY = FISH_CANVAS_HEIGHT / 2
let clockInterval: number | null = null

const allowedCannons = computed(() => getAllowedCannons(fish.minCannonLevel, fish.maxCannonLevel))

const canDecreaseCannon = computed(() => {
  const idx = allowedCannons.value.findIndex((c) => c.cannonLevel === fish.myCannonLevel)
  return idx > 0
})

const canIncreaseCannon = computed(() => {
  const idx = allowedCannons.value.findIndex((c) => c.cannonLevel === fish.myCannonLevel)
  return idx >= 0 && idx < allowedCannons.value.length - 1
})

function isSeatEmpty(seat: ProtoView<proto.IFishSeatInfo>): boolean {
  return !seat.playerId || seat.playerId === '0'
}

function initialChar(name?: string | null): string {
  return Array.from(name || '渔')[0].toUpperCase()
}

function disconnectRemainSec(expireMs?: string | number | null): number {
  const target = Number(expireMs || 0)
  if (target <= 0) return 0
  const left = Math.ceil((target - gameStore.serverTimeMillis) / 1000)
  return Math.max(0, left + (nowTick.value ? 0 : 0))
}

function stepCannon(delta: number) {
  const list = allowedCannons.value
  const idx = list.findIndex((c) => c.cannonLevel === fish.myCannonLevel)
  const next = list[idx + delta]
  if (next) {
    fish.switchCannon(next.cannonLevel)
  }
}

function mapPointerToLogical(ev: PointerEvent): { x: number; y: number } {
  const canvas = canvasRef.value
  if (!canvas) return { x: FISH_CANVAS_WIDTH / 2, y: FISH_CANVAS_HEIGHT / 2 }
  const rect = canvas.getBoundingClientRect()
  if (rect.width <= 0 || rect.height <= 0) {
    return { x: FISH_CANVAS_WIDTH / 2, y: FISH_CANVAS_HEIGHT / 2 }
  }
  const x = ((ev.clientX - rect.left) / rect.width) * FISH_CANVAS_WIDTH
  const y = ((ev.clientY - rect.top) / rect.height) * FISH_CANVAS_HEIGHT
  return {
    x: Math.max(0, Math.min(FISH_CANVAS_WIDTH, x)),
    y: Math.max(0, Math.min(FISH_CANVAS_HEIGHT, y)),
  }
}

function computeMyAimAngle(): number {
  const seat = fish.mySeat
  if (seat < 0) return -Math.PI / 2
  const anchor = getSeatAnchor(seat)
  const raw = Math.atan2(pointerLogicalY - anchor.y, pointerLogicalX - anchor.x)
  return clampSeatAngle(seat, raw)
}

function onPointerMove(ev: PointerEvent) {
  const pt = mapPointerToLogical(ev)
  pointerLogicalX = pt.x
  pointerLogicalY = pt.y
  if (fish.mySeat >= 0) {
    fish.setLocalAimAngle(fish.mySeat, computeMyAimAngle())
  }
}

function onPointerDown(ev: PointerEvent) {
  const pt = mapPointerToLogical(ev)
  pointerLogicalX = pt.x
  pointerLogicalY = pt.y
  if (fish.mySeat < 0) {
    return
  }
  pointerHolding = true
  const angle = computeMyAimAngle()
  const fired = fish.fireAtAngle(angle)
  if (!fired && Number(fish.myDisplayBullets) < fish.myCannonLevel) {
    showShop.value = true
  }
}

function onPointerUp() {
  pointerHolding = false
}

function toggleChatDrawer() {
  showChat.value = !showChat.value
  if (showChat.value) {
    unreadChatCount.value = 0
    nextTick(() => {
      if (chatListRef.value) {
        chatListRef.value.scrollTop = chatListRef.value.scrollHeight
      }
    })
  }
}

function submitChat() {
  const trimmed = chatText.value.trim()
  if (!trimmed) return
  gameStore.sendChat(proto.ChatChannel.ChatRoom, '0', trimmed)
  chatText.value = ''
}

watch(
  () => gameStore.roomChats.length,
  (nextLen, prevLen) => {
    if (nextLen > prevLen) {
      if (showChat.value) {
        nextTick(() => {
          if (chatListRef.value) {
            chatListRef.value.scrollTop = chatListRef.value.scrollHeight
          }
        })
      } else {
        unreadChatCount.value += nextLen - prevLen
      }
    }
  },
)

function resizeCanvas() {
  const canvas = canvasRef.value
  if (!canvas) return
  const dpr = Math.min(2, window.devicePixelRatio || 1)
  canvas.width = FISH_CANVAS_WIDTH * dpr
  canvas.height = FISH_CANVAS_HEIGHT * dpr
  const ctx = canvas.getContext('2d')
  if (ctx) {
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
  }
}

function renderLoop(nowPerf: number) {
  if (lastFramePerf === 0) {
    lastFramePerf = nowPerf
  }
  const dtMs = nowPerf - lastFramePerf
  lastFramePerf = nowPerf

  fish.stepClientSimulation(dtMs)

  // 长按或自动连发模式下按射速向准星开炮
  if (fish.mySeat >= 0 && (pointerHolding || fish.autoFire)) {
    const angle = computeMyAimAngle()
    fish.fireAtAngle(angle)
  }

  const canvas = canvasRef.value
  const ctx = canvas?.getContext('2d')
  if (ctx) {
    renderFishSceneFrame(ctx, fish, gameStore.myPlayerId, nowPerf)
  }
  rafId = window.requestAnimationFrame(renderLoop)
}

onMounted(() => {
  resizeCanvas()
  window.addEventListener('resize', resizeCanvas)
  lastFramePerf = 0
  rafId = window.requestAnimationFrame(renderLoop)
  clockInterval = window.setInterval(() => {
    nowTick.value = Date.now()
  }, 500)
})

onUnmounted(() => {
  window.removeEventListener('resize', resizeCanvas)
  if (rafId !== null) {
    window.cancelAnimationFrame(rafId)
    rafId = null
  }
  if (clockInterval !== null) {
    window.clearInterval(clockInterval)
    clockInterval = null
  }
})
</script>

<style scoped>
.fish-room-root {
  min-height: 100vh;
  background: radial-gradient(circle at top, #083344, #041521 75%);
  display: flex;
  flex-direction: column;
  user-select: none;
  overflow: hidden;
}
.fish-topbar {
  height: 52px;
  padding: 0 16px;
  background: rgba(6, 28, 42, 0.92);
  border-bottom: 1px solid rgba(56, 189, 248, 0.3);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  z-index: 20;
}
.bar-left,
.bar-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.tier-badge {
  background: rgba(14, 116, 144, 0.45);
  border: 1px solid rgba(103, 232, 249, 0.5);
  color: #fef08a;
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 13px;
  font-weight: 700;
}
.spec-badge {
  background: rgba(15, 23, 42, 0.65);
  border: 1px solid rgba(148, 163, 184, 0.35);
  color: #cbd5e1;
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 12px;
}
.freeze-badge {
  background: rgba(56, 189, 248, 0.32);
  border: 1px solid #bae6fd;
  color: #e0f2fe;
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 700;
}
.kill-ticker {
  background: linear-gradient(90deg, rgba(217, 119, 6, 0.38), rgba(234, 179, 8, 0.25));
  border: 1px solid rgba(250, 204, 21, 0.55);
  color: #fef08a;
  padding: 4px 12px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
}
.chat-dot {
  margin-left: 5px;
  background: #ef4444;
  color: #fff;
  font-size: 10px;
  padding: 1px 5px;
  border-radius: 999px;
}
.stage-wrap {
  flex: 1;
  display: grid;
  place-items: center;
  padding: 8px;
}
.stage-box {
  position: relative;
  width: min(100%, calc((100vh - 68px) * 16 / 9));
  aspect-ratio: 16 / 9;
  border-radius: 14px;
  overflow: hidden;
  border: 2px solid rgba(56, 189, 248, 0.45);
  box-shadow: 0 20px 60px rgba(0, 0, 0, 0.65);
}
.fish-canvas {
  width: 100%;
  height: 100%;
  display: block;
  cursor: crosshair;
}
.spectator-banner {
  position: absolute;
  left: 50%;
  bottom: 14%;
  transform: translateX(-50%);
  background: rgba(6, 28, 42, 0.82);
  border: 1px solid rgba(103, 232, 249, 0.48);
  color: #e0f2fe;
  padding: 7px 16px;
  border-radius: 999px;
  font-size: 13px;
  pointer-events: none;
}

/* 四方位炮台 HUD 定位（与逻辑锚点 (340,692)/(940,692)/(340,28)/(940,28) 精准协调） */
.seat-hud {
  position: absolute;
  z-index: 10;
  pointer-events: auto;
}
.seat-pos-0 {
  left: 2%;
  bottom: 2%;
}
.seat-pos-1 {
  right: 2%;
  bottom: 2%;
}
.seat-pos-2 {
  left: 2%;
  top: 2%;
}
.seat-pos-3 {
  right: 2%;
  top: 2%;
}

.empty-seat-btn {
  background: rgba(8, 47, 73, 0.65);
  border: 1.5px dashed rgba(103, 232, 249, 0.65);
  border-radius: 12px;
  padding: 8px 16px;
  color: #bae6fd;
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  backdrop-filter: blur(4px);
  transition: transform 0.14s ease, border-color 0.14s ease;
}
.empty-seat-btn:hover {
  transform: scale(1.04);
  border-color: #fde047;
  color: #fef08a;
}
.empty-seat-btn .plus-icon {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  background: rgba(56, 189, 248, 0.3);
  display: grid;
  place-items: center;
  font-weight: 700;
}
.empty-seat-btn small {
  color: #7dd3fc;
  font-size: 11px;
}

.occupied-card {
  background: rgba(6, 28, 42, 0.84);
  border: 1px solid rgba(56, 189, 248, 0.45);
  border-radius: 12px;
  padding: 8px 12px;
  min-width: 210px;
  backdrop-filter: blur(5px);
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.seat-hud.mine .occupied-card {
  border-color: rgba(250, 204, 21, 0.85);
  box-shadow: 0 0 18px rgba(250, 204, 21, 0.25);
}
.occ-top {
  display: flex;
  align-items: center;
  gap: 9px;
}
.occ-avatar {
  width: 34px;
  height: 34px;
  border-radius: 9px;
  background: linear-gradient(135deg, #0ea5e9, #1e3a8a);
  border: 1px solid #7dd3fc;
  color: #fff;
  font-weight: 700;
  display: grid;
  place-items: center;
  flex-shrink: 0;
}
.occ-meta {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.occ-name {
  font-size: 13px;
  color: #f8fafc;
}
.occ-stats {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 11px;
}
.cannon-tag {
  background: rgba(168, 85, 247, 0.35);
  border: 1px solid rgba(192, 132, 252, 0.6);
  color: #f5d0fe;
  padding: 1px 6px;
  border-radius: 999px;
  font-weight: 700;
}
.ammo-val {
  color: #5eead4;
  font-weight: 700;
}
.bean-val {
  color: #fde047;
  font-weight: 700;
}
.offline-pill {
  font-size: 11px;
  text-align: center;
  padding: 2px 8px;
  border-radius: 6px;
  background: rgba(220, 38, 38, 0.35);
  border: 1px solid rgba(248, 113, 113, 0.55);
  color: #fecaca;
}
.my-controls {
  display: flex;
  align-items: center;
  gap: 6px;
  padding-top: 4px;
  border-top: 1px solid rgba(56, 189, 248, 0.22);
}
.cannon-stepper {
  display: flex;
  align-items: center;
  gap: 4px;
  background: rgba(15, 23, 42, 0.7);
  border-radius: 7px;
  padding: 2px 4px;
}
.step-btn {
  width: 22px;
  height: 22px;
  border: none;
  border-radius: 5px;
  background: #0284c7;
  color: #fff;
  font-weight: 700;
  cursor: pointer;
}
.step-btn:disabled {
  opacity: 0.35;
  cursor: not-allowed;
}
.step-label {
  font-size: 11px;
  color: #fef08a;
  min-width: 38px;
  text-align: center;
  font-weight: 700;
}
.mini-act {
  border: none;
  border-radius: 7px;
  padding: 4px 8px;
  font-size: 11px;
  font-weight: 700;
  cursor: pointer;
}
.mini-act.buy {
  background: #f59e0b;
  color: #1c1917;
}
.mini-act.auto {
  background: #334155;
  color: #e2e8f0;
}
.mini-act.auto.active {
  background: #10b981;
  color: #052e16;
}

/* 房间聊天抽屉 */
.chat-drawer {
  position: fixed;
  right: 14px;
  top: 62px;
  bottom: 14px;
  width: min(330px, 90vw);
  background: rgba(7, 27, 40, 0.95);
  border: 1px solid rgba(56, 189, 248, 0.45);
  border-radius: 14px;
  display: flex;
  flex-direction: column;
  z-index: 40;
  box-shadow: 0 16px 40px rgba(0, 0, 0, 0.6);
}
.drawer-head {
  padding: 12px 14px;
  border-bottom: 1px solid rgba(56, 189, 248, 0.25);
  display: flex;
  justify-content: space-between;
  align-items: center;
  color: #fef08a;
}
.chat-list {
  flex: 1;
  overflow-y: auto;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: 13px;
}
.chat-empty {
  color: #64748b;
  text-align: center;
  margin-top: 24px;
}
.chat-name {
  color: #7dd3fc;
  font-weight: 600;
}
.chat-text {
  color: #e2e8f0;
  word-break: break-word;
}
.chat-form {
  padding: 10px;
  border-top: 1px solid rgba(56, 189, 248, 0.25);
  display: flex;
  gap: 6px;
}
.chat-input {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  padding: 6px 10px;
}
</style>
