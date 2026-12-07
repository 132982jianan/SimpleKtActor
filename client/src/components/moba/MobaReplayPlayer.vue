<template>
  <!-- 全屏 3D 帧同步回放器（与实战一致的 100vw × 100vh 全屏沉浸体验） -->
  <Teleport to="body">
    <div class="moba-replay-fullscreen" @contextmenu.prevent>
      <!-- 全屏 3D 画布（拖拽任意平移地图，轻点英雄锁定镜头持续跟随，滚轮缩放视野） -->
      <div
        ref="canvasHost"
        class="three-host"
        :class="{ panning: isPanningMap }"
        @mousedown="onCanvasMouseDown"
        @mousemove="onCanvasMouseMove"
        @mouseup="onCanvasMouseUp"
        @wheel.prevent="onWheel"
      ></div>

      <!-- 屏幕投影血条 -->
      <div class="overlay-layer">
        <div
          v-for="bar in hpBars"
          :key="bar.id"
          class="proj-hp"
          :class="{ hero: bar.isHero, turret: bar.isTurret, minion: bar.isMinion, 'big-minion': bar.isBigMinion }"
          :style="{ left: `${bar.screenX}px`, top: `${bar.screenY}px` }"
        >
          <span v-if="bar.isHero" class="proj-lv">{{ bar.level }}</span>
          <div class="proj-track">
            <div
              class="proj-fill"
              :class="bar.team === 1 ? 'blue' : bar.team === 2 ? 'red' : 'neutral'"
              :style="{ width: `${bar.hpPct}%` }"
            ></div>
          </div>
        </div>
        <div
          v-for="ft in floatTexts"
          :key="ft.id"
          class="replay-float-text"
          :class="ft.emphasis"
          :style="{ left: `${ft.screenX}px`, top: `${ft.screenY}px`, color: ft.color, opacity: ft.opacity }"
        >
          {{ ft.text }}
        </div>
      </div>

      <!-- 顶部悬浮 Hextech 比分、视野切换与退出条 -->
      <header class="replay-top-hud">
        <div class="replay-tag">3D 帧同步回放</div>
        <div class="score-pill">
          <span class="blue">蓝 {{ blueKills }}</span>
          <span class="sep">:</span>
          <span class="red">{{ redKills }} 红</span>
          <span class="gold-diff">经济差 {{ goldDiffText }}</span>
        </div>

        <div class="clock-pill">
          {{ formatTime(curFrame) }} / {{ formatTime(totalFrames) }}
          <small>（帧 {{ curFrame }} / {{ totalFrames }}）</small>
        </div>

        <div class="vision-group">
          <span>视野</span>
          <button :class="{ active: visionTeam === 0 }" @click="setVision(0)">上帝全图</button>
          <button :class="{ active: visionTeam === 1 }" @click="setVision(1)">蓝方迷雾</button>
          <button :class="{ active: visionTeam === 2 }" @click="setVision(2)">红方迷雾</button>
        </div>

        <button class="btn danger sm" @click="emit('back')">退出回放 (ESC)</button>
      </header>

      <!-- 右侧悬浮 10 英雄视角锁定栏 -->
      <aside class="hero-sidebar">
        <div class="side-head">
          {{ followSeat >= 0 ? `🔒 跟随：${getHeroDef(heroList[followSeat]?.heroId ?? 101).name}` : '点击右侧或画面中英雄跟随' }}
        </div>
        <button
          class="free-cam-btn"
          :class="{ active: followSeat < 0 }"
          @click="selectFollow(-1)"
        >
          自由视角（拖拽小地图）
        </button>
        <ul class="hero-watch-list">
          <li
            v-for="h in heroList"
            :key="h.seat"
            class="watch-row"
            :class="[h.team === 1 ? 'blue' : 'red', { active: followSeat === h.seat, dead: !h.alive }]"
            @click="selectFollow(h.seat)"
          >
            <div class="w-top">
              <strong>{{ getHeroDef(h.heroId).name }}</strong>
              <small>Lv.{{ h.level }} · {{ h.kills }}/{{ h.deaths }}/{{ h.assists }}</small>
            </div>
            <div class="w-hp">
              <div class="w-hp-fill" :style="{ width: `${(h.hp / Math.max(1, h.maxHp)) * 100}%` }"></div>
            </div>
          </li>
        </ul>
      </aside>

      <!-- 底部悬浮进度条与倍速控制条 -->
      <footer class="replay-bottom-bar">
        <button class="btn primary sm" @click="togglePlay">
          {{ paused ? '▶ 继续' : '❚❚ 暂停' }}
        </button>
        <div class="speed-group">
          <button
            v-for="sp in [0.5, 1, 2, 4]"
            :key="sp"
            class="sp-btn"
            :class="{ active: speed === sp }"
            @click="speed = sp"
          >
            {{ sp }}x
          </button>
        </div>
        <input
          type="range"
          class="scrubber"
          :min="0"
          :max="Math.max(1, totalFrames)"
          :value="curFrame"
          @input="onScrub"
        />
        <span class="scrub-time">{{ formatTime(curFrame) }}</span>
      </footer>

      <!-- 右下角大号实时小地图（支持点击与拖拽移动相机） -->
      <canvas
        ref="minimapEl"
        width="184"
        height="184"
        class="replay-minimap"
        @mousedown="onMinimapDown"
        @mousemove="onMinimapMove"
      ></canvas>
    </div>
  </Teleport>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { proto } from '../../proto/game_proto'
import type { ProtoView } from '../../net/protoView'
import { getHeroDef } from '../../moba/sim/MobaConfigData'
import { MobaSimulation } from '../../moba/sim/MobaSimulation'
import type { FrameDataInput, HeroUnit, MobaSimSnapshot } from '../../moba/sim/MobaSimTypes'
import { MobaSceneRenderer, type ProjectedFloatText, type ProjectedHpBar } from '../../moba/render/MobaSceneRenderer'
import { useMobaStore } from '../../stores/mobaStore'

const props = withDefaults(
  defineProps<{
    replay: ProtoView<proto.IMobaReplayPlayResp>
    showClose?: boolean
  }>(),
  { showClose: true },
)

const emit = defineEmits<{ back: [] }>()

const moba = useMobaStore()
const canvasHost = ref<HTMLElement | null>(null)
const minimapEl = ref<HTMLCanvasElement | null>(null)

const totalFrames = computed(() => Math.max(1, Number(props.replay.totalFrames ?? 0)))
const curFrame = ref(0)
const paused = ref(false)
const speed = ref(1)
const visionTeam = ref(0)
const followSeat = ref(-1)
const blueKills = ref(0)
const redKills = ref(0)
const blueGold = ref(0)
const redGold = ref(0)
const heroList = ref<HeroUnit[]>([])
const hpBars = ref<ProjectedHpBar[]>([])
const floatTexts = ref<ProjectedFloatText[]>([])
const isPanningMap = ref(false)

const goldDiffText = computed(() => {
  const diff = blueGold.value - redGold.value
  if (diff > 0) return `蓝 +${diff}`
  if (diff < 0) return `红 +${-diff}`
  return '持平'
})

let sim: MobaSimulation | null = null
let renderer: MobaSceneRenderer | null = null
const sparseMap = new Map<number, FrameDataInput>()
const snapshotCache = new Map<number, MobaSimSnapshot>()
const SNAPSHOT_STEP = 200
let rafId = 0
let lastTs = 0
let accumMs = 0
let minimapDragging = false
let dragActive = false
let dragMoved = false
let dragStartX = 0
let dragStartY = 0
let dragPrevX = 0
let dragPrevY = 0

function formatTime(frameIdx: number): string {
  const totalSec = Math.floor(Math.max(0, frameIdx) / 20)
  const m = Math.floor(totalSec / 60)
  const s = totalSec % 60
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
}

function stepOneFrame(emitVisual: boolean) {
  if (!sim || sim.frameIndex >= totalFrames.value) {
    return
  }
  const nextIdx = sim.frameIndex + 1
  const f = sparseMap.get(nextIdx) ?? { frameIndex: nextIdx, cmds: [] }
  sim.stepFrame(f, emitVisual)
  if (sim.frameIndex % SNAPSHOT_STEP === 0 && !snapshotCache.has(sim.frameIndex)) {
    snapshotCache.set(sim.frameIndex, sim.exportSnapshot())
  }
}

function seekToFrame(targetFrame: number) {
  if (!sim) return
  const clamped = Math.max(0, Math.min(totalFrames.value, Math.floor(targetFrame)))
  let bestSnapFrame = -1
  snapshotCache.forEach((_snap, fIdx) => {
    if (fIdx <= clamped && fIdx > bestSnapFrame) {
      bestSnapFrame = fIdx
    }
  })
  if (clamped < sim.frameIndex || (bestSnapFrame >= 0 && bestSnapFrame > sim.frameIndex)) {
    if (bestSnapFrame >= 0) {
      sim.restoreSnapshot(snapshotCache.get(bestSnapFrame)!)
    } else {
      const init = moba.toMatchInitInput(props.replay.matchInit!)
      sim = new MobaSimulation(init)
      snapshotCache.set(0, sim.exportSnapshot())
    }
  }
  while (sim.frameIndex < clamped) {
    stepOneFrame(false)
  }
  curFrame.value = Math.max(0, sim.frameIndex)
  syncUiStats()
  if (renderer && followSeat.value >= 0) {
    const targetHero = sim.heroes[followSeat.value]
    if (targetHero) {
      renderer.focusWorldPoint(targetHero.x / 1000, targetHero.z / 1000)
    }
  }
}

function syncUiStats() {
  if (!sim) return
  curFrame.value = Math.max(0, sim.frameIndex)
  blueKills.value = sim.blueKills
  redKills.value = sim.redKills
  let bg = 0
  let rg = 0
  for (const h of sim.heroes) {
    if (h.team === 1) bg += h.totalGold
    else rg += h.totalGold
  }
  blueGold.value = bg
  redGold.value = rg
  heroList.value = sim.heroes.map((h) => ({ ...h }))
}

function togglePlay() {
  if (curFrame.value >= totalFrames.value) {
    seekToFrame(0)
    paused.value = false
    return
  }
  paused.value = !paused.value
}

function setVision(team: number) {
  visionTeam.value = team
  if (renderer) {
    renderer.viewerTeam = team
  }
}

function selectFollow(seat: number) {
  followSeat.value = seat
  if (!renderer) return
  if (seat < 0) {
    renderer.cameraLocked = false
  } else {
    renderer.followSeat = seat
    renderer.cameraLocked = true
    const targetHero = sim?.heroes[seat]
    if (targetHero) {
      renderer.focusWorldPoint(targetHero.x / 1000, targetHero.z / 1000)
    }
  }
}

function onCanvasMouseDown(e: MouseEvent) {
  if (e.button !== 0 && e.button !== 1) return
  if (e.button === 1) e.preventDefault()
  dragActive = true
  dragMoved = false
  dragStartX = e.clientX
  dragStartY = e.clientY
  dragPrevX = e.clientX
  dragPrevY = e.clientY
}

function onCanvasMouseMove(e: MouseEvent) {
  if (!dragActive || !renderer) return
  if (!dragMoved && Math.hypot(e.clientX - dragStartX, e.clientY - dragStartY) > 6) {
    dragMoved = true
    isPanningMap.value = true
    followSeat.value = -1
    renderer.cameraLocked = false
  }
  if (dragMoved) {
    const scale = (renderer.cameraZoom / 34) * 0.072
    renderer.panCameraBy(-(e.clientX - dragPrevX) * scale, -(e.clientY - dragPrevY) * scale)
  }
  dragPrevX = e.clientX
  dragPrevY = e.clientY
}

function onCanvasMouseUp(e: MouseEvent) {
  if (!dragActive) return
  const wasDrag = dragMoved
  dragActive = false
  dragMoved = false
  isPanningMap.value = false
  if (!wasDrag && e.button === 0 && renderer) {
    const seat = renderer.pickHeroSeatAtClientPos(e.clientX, e.clientY)
    if (seat >= 0) {
      selectFollow(seat)
    }
  }
}

function onScrub(e: Event) {
  const val = Number((e.target as HTMLInputElement).value)
  seekToFrame(val)
}

function onWheel(e: WheelEvent) {
  renderer?.adjustZoom(e.deltaY > 0 ? 3 : -3)
}

function panToMinimap(e: MouseEvent) {
  if (!minimapEl.value || !renderer) return
  const rect = minimapEl.value.getBoundingClientRect()
  const nx = Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width))
  const nz = Math.max(0, Math.min(1, (e.clientY - rect.top) / rect.height))
  followSeat.value = -1
  renderer.cameraLocked = false
  renderer.focusWorldPoint(nx * 160, nz * 160)
}

function onMinimapDown(e: MouseEvent) {
  minimapDragging = true
  panToMinimap(e)
}

function onMinimapMove(e: MouseEvent) {
  if (minimapDragging) {
    panToMinimap(e)
  }
}

function onWindowMouseUp() {
  minimapDragging = false
  dragActive = false
  dragMoved = false
  isPanningMap.value = false
}

function onKeyDown(e: KeyboardEvent) {
  if (e.key === 'Escape') {
    emit('back')
  } else if (e.key === ' ') {
    e.preventDefault()
    togglePlay()
  }
}

function loop(ts: number) {
  rafId = window.requestAnimationFrame(loop)
  const dtMs = lastTs > 0 ? Math.min(80, ts - lastTs) : 16
  lastTs = ts
  if (!sim || !renderer) return

  if (!paused.value && sim.frameIndex < totalFrames.value) {
    accumMs += dtMs * speed.value
    let stepped = 0
    while (accumMs >= 50 && stepped < 8 && sim.frameIndex < totalFrames.value) {
      stepOneFrame(speed.value <= 2)
      accumMs -= 50
      stepped++
    }
    if (stepped > 0) {
      syncUiStats()
    }
    if (sim.frameIndex >= totalFrames.value) {
      paused.value = true
    }
  }

  const alpha = Math.max(0, Math.min(1, accumMs / 50))
  const overlay = renderer.renderFrame(sim, alpha, dtMs / 1000)
  hpBars.value = overlay.hpBars
  floatTexts.value = overlay.floatTexts
  if (minimapEl.value) {
    renderer.drawMinimap(minimapEl.value, sim)
  }
}

function onResize() {
  renderer?.resize()
}

onMounted(() => {
  if (!props.replay.matchInit || !canvasHost.value) return
  sparseMap.clear()
  for (const f of props.replay.sparseFrames ?? []) {
    const fIdx = Number(f.frameIndex ?? 0)
    sparseMap.set(fIdx, {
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

  const init = moba.toMatchInitInput(props.replay.matchInit)
  sim = new MobaSimulation(init)
  sim.stepFrame(sparseMap.get(0) ?? { frameIndex: 0, cmds: [] }, false)
  snapshotCache.set(0, sim.exportSnapshot())

  renderer = new MobaSceneRenderer(canvasHost.value, sim, 0, 0)
  renderer.cameraLocked = false
  renderer.focusWorldPoint(80, 80)
  syncUiStats()

  window.addEventListener('resize', onResize)
  window.addEventListener('mouseup', onWindowMouseUp)
  window.addEventListener('keydown', onKeyDown)
  rafId = window.requestAnimationFrame(loop)
})

onUnmounted(() => {
  window.cancelAnimationFrame(rafId)
  window.removeEventListener('resize', onResize)
  window.removeEventListener('mouseup', onWindowMouseUp)
  window.removeEventListener('keydown', onKeyDown)
  renderer?.dispose()
  renderer = null
  sim = null
})
</script>

<style scoped>
.moba-replay-fullscreen {
  position: fixed;
  inset: 0;
  width: 100vw;
  height: 100vh;
  z-index: 960;
  background: #06101c;
  color: #f1f5f9;
  overflow: hidden;
  user-select: none;
}
.three-host {
  width: 100%;
  height: 100%;
  cursor: grab;
}
.three-host.panning {
  cursor: grabbing;
}
.overlay-layer {
  position: absolute;
  inset: 0;
  pointer-events: none;
  overflow: hidden;
}
.proj-hp {
  position: absolute;
  transform: translate(-50%, -100%);
  display: flex;
  align-items: center;
  gap: 3px;
}
.proj-lv {
  background: #0f172a;
  color: #fde047;
  border: 1px solid #d4a853;
  font-size: 9px;
  padding: 0 4px;
  border-radius: 3px;
  font-weight: 700;
}
.proj-track {
  width: 50px;
  height: 6px;
  background: rgba(0, 0, 0, 0.78);
  border: 1px solid rgba(255, 255, 255, 0.42);
}
.proj-hp.minion {
  z-index: 1;
}
.proj-hp.minion .proj-track {
  width: 32px;
  height: 4px;
  border-color: rgba(15, 23, 42, 0.9);
}
.proj-hp.minion.big-minion .proj-track {
  width: 42px;
  height: 5px;
  border-color: rgba(250, 204, 21, 0.78);
}
.proj-hp.hero {
  z-index: 4;
}
.proj-hp.hero .proj-track {
  width: 66px;
  height: 7px;
}
.proj-fill {
  height: 100%;
}
.proj-fill.blue {
  background: #38bdf8;
}
.proj-fill.red {
  background: #f87171;
}
.proj-fill.neutral {
  background: #f59e0b;
}
.replay-float-text {
  position: absolute;
  z-index: 12;
  transform: translate(-50%, -50%);
  font-weight: 900;
  font-size: 15px;
  -webkit-text-stroke: 0.8px rgba(0, 0, 0, 0.9);
  text-shadow: 0 2px 5px rgba(0, 0, 0, 0.95);
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.replay-float-text.crit {
  font-size: 20px;
}
.replay-top-hud {
  position: absolute;
  top: 12px;
  left: 50%;
  transform: translateX(-50%);
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 8px 18px;
  border-radius: 12px;
  background: linear-gradient(180deg, rgba(12, 24, 42, 0.92), rgba(7, 15, 28, 0.92));
  border: 1px solid rgba(212, 168, 83, 0.55);
  box-shadow: 0 10px 28px rgba(0, 0, 0, 0.55);
  backdrop-filter: blur(8px);
  font-size: 13px;
  z-index: 20;
  white-space: nowrap;
}
.replay-tag {
  background: rgba(212, 168, 83, 0.2);
  color: #fde68a;
  border: 1px solid rgba(212, 168, 83, 0.5);
  border-radius: 999px;
  padding: 2px 10px;
  font-size: 12px;
  font-weight: 700;
}
.score-pill {
  display: flex;
  align-items: center;
  gap: 6px;
}
.score-pill .blue {
  color: #38bdf8;
  font-weight: 800;
  font-size: 16px;
}
.score-pill .red {
  color: #f87171;
  font-weight: 800;
  font-size: 16px;
}
.gold-diff {
  margin-left: 6px;
  color: #fde047;
  font-size: 12px;
}
.clock-pill {
  font-variant-numeric: tabular-nums;
  padding: 0 10px;
  border-left: 1px solid rgba(148, 163, 184, 0.28);
  border-right: 1px solid rgba(148, 163, 184, 0.28);
}
.clock-pill small {
  color: #94a3b8;
}
.vision-group {
  display: flex;
  align-items: center;
  gap: 4px;
}
.vision-group span {
  color: #94a3b8;
  font-size: 12px;
}
.vision-group button {
  background: #1e293b;
  color: #cbd5e1;
  border: 1px solid #334155;
  border-radius: 5px;
  padding: 3px 9px;
  font-size: 12px;
  cursor: pointer;
}
.vision-group button.active {
  background: #2563eb;
  color: #fff;
  border-color: #60a5fa;
}
.hero-sidebar {
  position: absolute;
  top: 72px;
  right: 16px;
  width: 224px;
  max-height: calc(100vh - 285px);
  overflow-y: auto;
  overflow-x: hidden;
  background: rgba(10, 20, 36, 0.88);
  border: 1px solid rgba(212, 168, 83, 0.45);
  border-radius: 10px;
  padding: 10px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  backdrop-filter: blur(6px);
  z-index: 20;
}
.side-head {
  font-size: 11px;
  color: #fde68a;
  text-align: center;
  font-weight: 600;
}
.free-cam-btn {
  background: #1e293b;
  color: #cbd5e1;
  border: 1px solid #334155;
  border-radius: 6px;
  padding: 5px;
  font-size: 11px;
  cursor: pointer;
}
.free-cam-btn.active {
  border-color: #fbbf24;
  color: #fde68a;
}
.hero-watch-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 4px;
}
.watch-row {
  padding: 5px 8px;
  border-radius: 6px;
  background: rgba(30, 41, 59, 0.85);
  border-left: 3px solid #38bdf8;
  cursor: pointer;
  font-size: 11px;
}
.watch-row.red {
  border-left-color: #f87171;
}
.watch-row.active {
  outline: 1px solid #fbbf24;
  background: #334155;
}
.watch-row.dead {
  opacity: 0.45;
}
.w-top {
  display: flex;
  justify-content: space-between;
  margin-bottom: 3px;
}
.w-hp {
  height: 4px;
  background: #0f172a;
  border-radius: 2px;
  overflow: hidden;
}
.w-hp-fill {
  height: 100%;
  background: #22c55e;
}
.replay-bottom-bar {
  position: absolute;
  left: 50%;
  bottom: 16px;
  transform: translateX(-50%);
  width: min(720px, calc(100vw - 240px));
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 16px;
  border-radius: 12px;
  background: rgba(10, 20, 36, 0.9);
  border: 1px solid rgba(212, 168, 83, 0.5);
  backdrop-filter: blur(8px);
  z-index: 20;
}
.speed-group {
  display: flex;
  gap: 4px;
}
.sp-btn {
  background: #1e293b;
  color: #cbd5e1;
  border: 1px solid #334155;
  border-radius: 5px;
  padding: 4px 9px;
  font-size: 12px;
  cursor: pointer;
}
.sp-btn.active {
  background: #f59e0b;
  color: #111827;
  border-color: #fde047;
  font-weight: 700;
}
.scrubber {
  flex: 1;
  accent-color: #38bdf8;
}
.scrub-time {
  font-size: 12px;
  color: #fde68a;
  font-variant-numeric: tabular-nums;
}
.replay-minimap {
  position: absolute;
  right: 14px;
  bottom: 14px;
  border-radius: 10px;
  border: 2px solid rgba(212, 168, 83, 0.7);
  box-shadow: 0 10px 28px rgba(0, 0, 0, 0.65);
  cursor: pointer;
  z-index: 20;
}
</style>
