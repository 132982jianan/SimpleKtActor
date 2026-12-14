<template>
  <div class="ball-arena" ref="arenaRef">
    <canvas
      ref="canvasRef"
      class="arena-canvas"
      @pointermove="onPointerMove"
      @pointerdown="onPointerMove"
    />

    <!-- 顶栏 HUD -->
    <header class="hud-top">
      <div class="room-pill">
        <span class="tier-badge">{{ ballStore.tierName || '球球大作战' }}</span>
        <span class="meta-text">{{ ballStore.totalPlayers }} 人混战 · 鼠标/方向键移动 · Space 分身 · W 吐孢子</span>
        <button class="quit-btn" @click="confirmExit = true">退出</button>
      </div>

      <div class="timer-pill" :class="{ urgent: ballStore.remainSec <= 30 }">
        <span>剩余时间</span>
        <b>{{ formatRemain(ballStore.remainSec) }}</b>
      </div>
    </header>

    <!-- 右上角实时 Top 10 排行榜 -->
    <aside class="rank-board" aria-label="局内质量排行榜">
      <div class="rank-title">质量排行榜</div>
      <ol class="rank-list">
        <li
          v-for="entry in ballStore.topRanks"
          :key="`${entry.rank}-${entry.playerId}`"
          :class="{ me: String(entry.playerId) === myId }"
        >
          <span class="r-idx">{{ entry.rank }}.</span>
          <span class="r-name">{{ entry.nickname }}</span>
          <span class="r-mass">{{ entry.totalMass }}</span>
        </li>
      </ol>
      <div class="rank-self-footer">
        我的排名 <b>#{{ ballStore.myRank }}</b> · 质量 <b>{{ ballStore.myTotalMass }}</b>
      </div>
    </aside>

    <!-- 左下角属性胶囊（紧贴小地图下方） -->
    <div class="my-capsule">
      <span>质量 <b>{{ ballStore.myTotalMass }}</b></span>
      <span>分身 <b>{{ ballStore.myCellCount }}</b></span>
      <span>击杀 <b>{{ ballStore.myKillCount }}</b></span>
      <button class="chat-toggle" @click="chatOpen = !chatOpen">
        💬 聊天 {{ chatOpen ? '▾' : '▴' }}
      </button>
    </div>

    <!-- 可折叠房间聊天抽屉 -->
    <section v-if="chatOpen" class="room-chat">
      <div class="chat-messages" ref="chatListRef">
        <p v-if="!ballStore.roomChats.length" class="chat-empty">暂无房间消息，打声招呼吧~</p>
        <div v-for="msg in ballStore.roomChats" :key="String(msg.msgUid)" class="chat-line">
          <b>{{ msg.senderName }}:</b> {{ msg.content }}
        </div>
      </div>
      <form class="chat-form" @submit.prevent="submitChat">
        <input
          v-model="chatText"
          class="chat-input"
          maxlength="80"
          placeholder="输入房间聊天，回车发送…"
          @keydown.stop
        />
        <button class="btn sm primary" type="submit">发送</button>
      </form>
    </section>

    <!-- 右下角快捷操作按钮（Space 分身 / W 吐孢子） -->
    <div class="skill-dock">
      <button
        class="skill-btn eject"
        :disabled="ballStore.isDead || ejectCooldownPct > 0"
        @click.stop="triggerEject"
      >
        <span class="key-cap">W</span>
        <span class="skill-label">吐孢子</span>
        <span v-if="ejectCooldownPct > 0" class="cd-bar" :style="{ width: `${ejectCooldownPct}%` }" />
      </button>
      <button
        class="skill-btn split"
        :disabled="ballStore.isDead || splitCooldownPct > 0"
        @click.stop="triggerSplit"
      >
        <span class="key-cap">Space</span>
        <span class="skill-label">分身冲刺</span>
        <span v-if="splitCooldownPct > 0" class="cd-bar" :style="{ width: `${splitCooldownPct}%` }" />
      </button>
    </div>

    <!-- 全灭复活倒计时遮罩 -->
    <div v-if="ballStore.isDead && !ballStore.gameOverData" class="respawn-overlay">
      <div class="respawn-card">
        <small>你被「{{ ballStore.killerName || '对手' }}」吞噬了</small>
        <h3>正在寻找安全复活点…</h3>
        <div class="respawn-sec">{{ respawnCountdownSec }}s</div>
        <p>复活后附带 2.5 秒无敌保护盾</p>
      </div>
    </div>

    <!-- 主动退出确认弹窗 -->
    <div v-if="confirmExit" class="exit-mask">
      <div class="exit-card">
        <h3>确认离开当前球球对局？</h3>
        <p>主动离场将失去本局所有排名结算奖励与宝箱掉落，是否确认返回大厅？</p>
        <div class="exit-actions">
          <button class="btn" @click="confirmExit = false">继续战斗</button>
          <button class="btn danger" @click="confirmLeave">确认退出</button>
        </div>
      </div>
    </div>

    <!-- 局终结算弹窗 -->
    <BallSettleModal />
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useGameStore } from '../../stores/gameStore'
import { useBallStore } from '../../stores/ballStore'
import { createBallCamera, renderBallBattleFrame } from '../../utils/ballCanvasRenderer'
import BallSettleModal from './BallSettleModal.vue'

const SPLIT_CD_MS = 1000
const EJECT_CD_MS = 200

const gameStore = useGameStore()
const ballStore = useBallStore()

const arenaRef = ref<HTMLDivElement | null>(null)
const canvasRef = ref<HTMLCanvasElement | null>(null)
const chatListRef = ref<HTMLDivElement | null>(null)

const chatOpen = ref(false)
const chatText = ref('')
const confirmExit = ref(false)
const nowTickMs = ref(performance.now())

const myId = computed(() => ballStore.myPlayerId || gameStore.myPlayerId)

const splitCooldownPct = computed(() => {
  const remain = SPLIT_CD_MS - (nowTickMs.value - ballStore.lastSplitClientMs)
  return remain > 0 ? Math.min(100, Math.round((remain / SPLIT_CD_MS) * 100)) : 0
})

const ejectCooldownPct = computed(() => {
  const remain = EJECT_CD_MS - (nowTickMs.value - ballStore.lastEjectClientMs)
  return remain > 0 ? Math.min(100, Math.round((remain / EJECT_CD_MS) * 100)) : 0
})

const respawnCountdownSec = computed(() => {
  const remain = Math.max(0, ballStore.respawnEndClientMs - nowTickMs.value)
  return Math.max(1, Math.ceil(remain / 1000))
})

let rafId = 0
let lastFrameMs = performance.now()
let hudTickTimer = 0
const camera = createBallCamera(ballStore.mapSize || 4000)

let pointerDirX = 1
let pointerDirY = 0
let pointerSpeedRatio = 0
const pressedArrows = new Set<string>()

function syncArrowMoveDir() {
  let ax = 0
  let ay = 0
  if (pressedArrows.has('ArrowLeft')) ax -= 1
  if (pressedArrows.has('ArrowRight')) ax += 1
  if (pressedArrows.has('ArrowUp')) ay -= 1
  if (pressedArrows.has('ArrowDown')) ay += 1
  if (ax === 0 && ay === 0) {
    return
  }
  const len = Math.hypot(ax, ay)
  pointerDirX = ax / len
  pointerDirY = ay / len
  pointerSpeedRatio = 1
  ballStore.sendMoveDir(pointerDirX, pointerDirY, 1)
}

function formatRemain(sec: number): string {
  const safe = Math.max(0, Math.floor(sec))
  const m = Math.floor(safe / 60)
  const s = safe % 60
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
}

function resizeCanvas() {
  const canvas = canvasRef.value
  const arena = arenaRef.value
  if (!canvas || !arena) return
  const dpr = Math.min(2, window.devicePixelRatio || 1)
  const w = arena.clientWidth || window.innerWidth
  const h = arena.clientHeight || window.innerHeight
  canvas.width = Math.floor(w * dpr)
  canvas.height = Math.floor(h * dpr)
  canvas.style.width = `${w}px`
  canvas.style.height = `${h}px`
}

function onPointerMove(ev: PointerEvent) {
  const canvas = canvasRef.value
  if (!canvas || ballStore.gameOverData) return
  const rect = canvas.getBoundingClientRect()
  const cx = rect.width * 0.5
  const cy = rect.height * 0.5
  const dx = ev.clientX - rect.left - cx
  const dy = ev.clientY - rect.top - cy
  const dist = Math.hypot(dx, dy)
  if (dist < 14) {
    pointerSpeedRatio = 0
  } else {
    pointerDirX = dx / dist
    pointerDirY = dy / dist
    pointerSpeedRatio = Math.min(1, (dist - 14) / 140)
  }
  ballStore.sendMoveDir(pointerDirX, pointerDirY, pointerSpeedRatio)
}

function triggerSplit() {
  if (ballStore.isDead || ballStore.gameOverData) return
  ballStore.sendSplit()
}

function triggerEject() {
  if (ballStore.isDead || ballStore.gameOverData) return
  ballStore.sendEject()
}

function onKeyDown(ev: KeyboardEvent) {
  const tag = (ev.target as HTMLElement | null)?.tagName
  if (tag === 'INPUT' || tag === 'TEXTAREA') return
  if (ev.code === 'ArrowUp' || ev.code === 'ArrowDown' || ev.code === 'ArrowLeft' || ev.code === 'ArrowRight') {
    ev.preventDefault()
    pressedArrows.add(ev.code)
    syncArrowMoveDir()
  } else if (ev.code === 'Space') {
    ev.preventDefault()
    triggerSplit()
  } else if (ev.code === 'KeyW') {
    ev.preventDefault()
    triggerEject()
  } else if (ev.code === 'Escape' && confirmExit.value) {
    confirmExit.value = false
  }
}

function onKeyUp(ev: KeyboardEvent) {
  if (pressedArrows.delete(ev.code)) {
    syncArrowMoveDir()
  }
}

function submitChat() {
  if (!chatText.value.trim()) return
  ballStore.sendRoomChat(chatText.value)
  chatText.value = ''
}

function confirmLeave() {
  confirmExit.value = false
  ballStore.leaveRoom()
}

function renderLoop(now: number) {
  const dt = now - lastFrameMs
  lastFrameMs = now
  const canvas = canvasRef.value
  if (canvas) {
    const ctx = canvas.getContext('2d')
    if (ctx) {
      const dpr = Math.min(2, window.devicePixelRatio || 1)
      const w = canvas.width / dpr
      const h = canvas.height / dpr
      ctx.save()
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
      renderBallBattleFrame(
        ctx,
        w,
        h,
        ballStore.mapSize || 4000,
        myId.value,
        ballStore.entityMap,
        ballStore.particles,
        ballStore.popups,
        ballStore.leaderDot,
        ballStore.virusDots,
        camera,
        dt,
        now,
      )
      ctx.restore()
    }
  }
  rafId = requestAnimationFrame(renderLoop)
}

watch(
  () => ballStore.roomChats.length,
  async () => {
    await nextTick()
    if (chatListRef.value) {
      chatListRef.value.scrollTop = chatListRef.value.scrollHeight
    }
  },
)

onMounted(() => {
  resizeCanvas()
  window.addEventListener('resize', resizeCanvas)
  window.addEventListener('keydown', onKeyDown)
  window.addEventListener('keyup', onKeyUp)
  lastFrameMs = performance.now()
  rafId = requestAnimationFrame(renderLoop)
  hudTickTimer = window.setInterval(() => {
    nowTickMs.value = performance.now()
  }, 80)
})

onBeforeUnmount(() => {
  cancelAnimationFrame(rafId)
  clearInterval(hudTickTimer)
  window.removeEventListener('resize', resizeCanvas)
  window.removeEventListener('keydown', onKeyDown)
  window.removeEventListener('keyup', onKeyUp)
})
</script>

<style scoped>
.ball-arena {
  position: relative;
  width: 100vw;
  height: 100vh;
  overflow: hidden;
  background: #060b18;
  user-select: none;
  touch-action: none;
}
.arena-canvas {
  display: block;
  width: 100%;
  height: 100%;
  cursor: crosshair;
}
.hud-top {
  position: fixed;
  top: 14px;
  left: 16px;
  right: 16px;
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  pointer-events: none;
  z-index: 15;
}
.room-pill {
  pointer-events: auto;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 7px 12px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.78);
  border: 1px solid rgba(56, 189, 248, 0.4);
  backdrop-filter: blur(6px);
  font-size: 13px;
}
.tier-badge {
  font-weight: 700;
  color: #38bdf8;
}
.meta-text {
  color: #cbd5e1;
  font-size: 12px;
}
.quit-btn {
  background: rgba(220, 38, 38, 0.22);
  border: 1px solid rgba(248, 113, 113, 0.5);
  color: #fecaca;
  border-radius: 999px;
  padding: 3px 10px;
  font-size: 12px;
  cursor: pointer;
}
.quit-btn:hover {
  background: rgba(220, 38, 38, 0.45);
}
.timer-pill {
  position: fixed;
  top: 14px;
  left: 50%;
  transform: translateX(-50%);
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 18px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.82);
  border: 1px solid rgba(56, 189, 248, 0.48);
  box-shadow: 0 6px 20px rgba(0, 0, 0, 0.45);
}
.timer-pill span {
  font-size: 12px;
  color: #94a3b8;
}
.timer-pill b {
  font: 700 20px Georgia, serif;
  color: #f8fafc;
  font-variant-numeric: tabular-nums;
}
.timer-pill.urgent {
  border-color: #ef4444;
  background: rgba(127, 29, 29, 0.85);
}
.timer-pill.urgent b {
  color: #fecaca;
}
.rank-board {
  position: fixed;
  top: 14px;
  right: 16px;
  width: 215px;
  border-radius: 12px;
  background: rgba(15, 23, 42, 0.76);
  border: 1px solid rgba(56, 189, 248, 0.35);
  backdrop-filter: blur(6px);
  padding: 10px 12px;
  z-index: 16;
  pointer-events: none;
}
.rank-title {
  font-size: 13px;
  font-weight: 700;
  color: #7dd3fc;
  margin-bottom: 6px;
  text-align: center;
  letter-spacing: 0.08em;
}
.rank-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 3px;
  font-size: 12px;
}
.rank-list li {
  display: grid;
  grid-template-columns: 22px 1fr auto;
  gap: 4px;
  align-items: center;
  padding: 2px 5px;
  border-radius: 5px;
  color: #e2e8f0;
}
.rank-list li.me {
  background: rgba(56, 189, 248, 0.25);
  color: #fde047;
  font-weight: 700;
}
.r-idx {
  color: #94a3b8;
}
.r-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.r-mass {
  font-variant-numeric: tabular-nums;
  color: #7dd3fc;
}
.rank-self-footer {
  margin-top: 8px;
  padding-top: 6px;
  border-top: 1px solid rgba(148, 163, 184, 0.24);
  font-size: 12px;
  color: #cbd5e1;
  text-align: center;
}
.rank-self-footer b {
  color: #fde047;
}
.my-capsule {
  position: fixed;
  left: 18px;
  bottom: 16px;
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 8px 14px;
  border-radius: 12px;
  background: rgba(15, 23, 42, 0.82);
  border: 1px solid rgba(56, 189, 248, 0.4);
  backdrop-filter: blur(6px);
  font-size: 13px;
  color: #cbd5e1;
  z-index: 16;
}
.my-capsule b {
  color: #38bdf8;
  font-size: 16px;
  margin-left: 3px;
}
.chat-toggle {
  background: rgba(56, 189, 248, 0.16);
  border: 1px solid rgba(56, 189, 248, 0.35);
  color: #e0f2fe;
  border-radius: 8px;
  padding: 4px 9px;
  font-size: 12px;
  cursor: pointer;
}
.room-chat {
  position: fixed;
  left: 170px;
  bottom: 68px;
  width: 280px;
  border-radius: 12px;
  background: rgba(15, 23, 42, 0.9);
  border: 1px solid rgba(56, 189, 248, 0.42);
  padding: 10px;
  display: grid;
  gap: 8px;
  z-index: 20;
}
.chat-messages {
  max-height: 150px;
  overflow-y: auto;
  display: grid;
  gap: 4px;
  font-size: 12px;
}
.chat-empty {
  margin: 0;
  color: #94a3b8;
}
.chat-line {
  line-height: 1.4;
  color: #e2e8f0;
  word-break: break-word;
}
.chat-line b {
  color: #7dd3fc;
  margin-right: 4px;
}
.chat-form {
  display: flex;
  gap: 6px;
}
.chat-input {
  flex: 1;
  min-width: 0;
  background: #020617;
  border: 1px solid #334155;
  color: #f8fafc;
  border-radius: 6px;
  padding: 5px 8px;
  font-size: 12px;
}
.skill-dock {
  position: fixed;
  right: 20px;
  bottom: 18px;
  display: flex;
  gap: 12px;
  z-index: 16;
}
.skill-btn {
  position: relative;
  overflow: hidden;
  width: 92px;
  height: 76px;
  border-radius: 14px;
  border: 1px solid rgba(56, 189, 248, 0.55);
  background: linear-gradient(160deg, rgba(14, 116, 144, 0.85), rgba(15, 23, 42, 0.92));
  color: #f8fafc;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  cursor: pointer;
  box-shadow: 0 10px 24px rgba(0, 0, 0, 0.45);
}
.skill-btn.split {
  border-color: rgba(168, 85, 247, 0.65);
  background: linear-gradient(160deg, rgba(109, 40, 217, 0.85), rgba(15, 23, 42, 0.92));
}
.skill-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.key-cap {
  font-size: 12px;
  font-weight: 700;
  padding: 2px 8px;
  border-radius: 6px;
  background: rgba(2, 6, 23, 0.6);
  border: 1px solid rgba(255, 255, 255, 0.25);
}
.skill-label {
  font-size: 13px;
  font-weight: 600;
}
.cd-bar {
  position: absolute;
  left: 0;
  bottom: 0;
  height: 4px;
  background: #fde047;
}
.respawn-overlay,
.exit-mask {
  position: fixed;
  inset: 0;
  background: rgba(2, 6, 23, 0.68);
  backdrop-filter: blur(4px);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 40;
}
.respawn-card,
.exit-card {
  width: min(380px, 90vw);
  border-radius: 14px;
  background: #0f172a;
  border: 1px solid rgba(56, 189, 248, 0.45);
  padding: 22px;
  text-align: center;
  color: #f1f5f9;
}
.respawn-card small {
  color: #fda4af;
}
.respawn-card h3,
.exit-card h3 {
  margin: 8px 0;
}
.respawn-sec {
  font: 700 44px Georgia, serif;
  color: #38bdf8;
  margin: 8px 0;
}
.respawn-card p,
.exit-card p {
  margin: 0;
  font-size: 13px;
  color: #94a3b8;
}
.exit-actions {
  margin-top: 18px;
  display: flex;
  justify-content: center;
  gap: 12px;
}
@media (max-width: 720px) {
  .meta-text {
    display: none;
  }
  .rank-board {
    width: 162px;
    top: 60px;
  }
  .room-chat {
    left: 16px;
    width: calc(100vw - 32px);
  }
  .skill-btn {
    width: 76px;
    height: 64px;
  }
}
</style>
