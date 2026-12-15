<template>
  <section
    class="rok-city-scene"
    @wheel.prevent="onWheel"
    @mousedown="onDragStart"
    @mousemove="onDragMove"
    @mouseup="onDragEnd"
    @mouseleave="onDragEnd"
  >
    <!-- 可拖拽/缩放的 2.5D 等距内城实景画布舞台 -->
    <div
      class="city-stage-viewport"
      @click="selectedBuildingType = null"
    >
      <div
        class="city-stage"
        :style="{
          transform: `translate(${panX}px, ${panY}px) scale(${zoom})`,
        }"
      >
        <img :src="cityBgUrl" class="city-terrain-img" alt="帝国主城" draggable="false" />

        <!-- 14 座高精度 2.5D 等距建筑实体（按纵深 y 自动排序） -->
        <div
          v-for="b in sortedBuildings"
          :key="b.type"
          class="city-building"
          :class="{
            selected: selectedBuildingType === b.type,
            busy: !!queueForBuilding(b.type),
          }"
          :style="{
            left: `${b.xPct}%`,
            top: `${b.yPct}%`,
            width: `${b.sizePx}px`,
            zIndex: Math.round(b.yPct * 10) + (selectedBuildingType === b.type ? 200 : 0),
          }"
          @click.stop="selectBuilding(b.type)"
        >
          <!-- 建筑脚下柔和地面阴影 -->
          <div class="ground-shadow"></div>

          <!-- 选中光环 -->
          <div v-if="selectedBuildingType === b.type" class="select-ring"></div>

          <!-- 资源建筑头顶悬浮可点击收获气泡（复刻《万国觉醒》玉米/木头/石材/金币气泡） -->
          <button
            v-if="b.harvestIcon"
            class="harvest-bubble"
            :title="`点击收取${b.name}产出`"
            @click.stop="slg.collectResources()"
          >
            <span class="bubble-emoji">{{ b.harvestIcon }}</span>
          </button>

          <!-- 正在升级/训练/研究/治疗的头顶施工进度条 -->
          <div v-if="queueForBuilding(b.type)" class="building-progress-pill" @click.stop>
            <span>🔨 {{ remainSec(queueForBuilding(b.type)?.finishTimeMs) }}s</span>
            <button class="fast-btn" @click="slg.speedupQueue(queueForBuilding(b.type)?.queueId || '', 50001, 1)">⚡</button>
            <button
              v-if="!queueForBuilding(b.type)?.helpRequested"
              class="help-btn"
              @click="slg.clickGuildHelp(true, queueForBuilding(b.type)?.queueId || '')"
            >
              🤝
            </button>
          </div>

          <!-- 2.5D 透明建筑精灵 -->
          <img :src="b.sprite" :alt="b.name" class="building-sprite" draggable="false" />

          <!-- 建筑铭牌与等级角标 -->
          <div class="building-plate">
            <i class="lv-gem">{{ b.level }}</i>
            <span>{{ b.name }}</span>
          </div>

          <!-- 万国觉醒风格：点击建筑后在脚下展开的圆形操作气泡菜单 -->
          <div v-if="selectedBuildingType === b.type" class="radial-menu" @click.stop>
            <button class="radial-btn upgrade" @click="slg.upgradeBuilding(b.type)">
              <span class="r-ico">⬆</span>
              <small>升级 Lv.{{ b.level + 1 }}</small>
            </button>
            <button
              v-if="b.actionKind === 'train'"
              class="radial-btn blue"
              @click="openSubPanel('barracks', b.unitClass)"
            >
              <span class="r-ico">⚔</span>
              <small>训练士兵</small>
            </button>
            <button
              v-if="b.actionKind === 'tech'"
              class="radial-btn blue"
              @click="openSubPanel('academy')"
            >
              <span class="r-ico">🔬</span>
              <small>科技研究</small>
            </button>
            <button
              v-if="b.actionKind === 'heal'"
              class="radial-btn green"
              @click="openSubPanel('hospital')"
            >
              <span class="r-ico">🏥</span>
              <small>治疗伤兵({{ totalWounded }})</small>
            </button>
            <button
              v-if="b.harvestIcon"
              class="radial-btn green"
              @click="slg.collectResources()"
            >
              <span class="r-ico">{{ b.harvestIcon }}</span>
              <small>一键收获</small>
            </button>
            <button
              v-if="b.actionKind === 'alliance'"
              class="radial-btn gold"
              @click="emit('open-alliance')"
            >
              <span class="r-ico">🚩</span>
              <small>联盟战争</small>
            </button>
          </div>
        </div>
      </div>
    </div>

    <!-- ==================== 《万国觉醒》风格 HUD 布局 ==================== -->

    <!-- 左上角：皇家蓝金头像徽章 + 战力银牌 + 市政厅等级 & 坐标 -->
    <header class="rok-top-left">
      <div class="rok-avatar-crest">
        <div class="avatar-circle">👑</div>
        <span class="castle-lv-ribbon">Lv.{{ castleLevel }}</span>
      </div>
      <div class="rok-power-stack">
        <div class="power-bar-pill">
          <span class="sword-ico">⚔</span>
          <strong>{{ slg.resources.power.toLocaleString() }}</strong>
        </div>
        <div class="vip-row">
          <span class="vip-pill">🛡 S{{ slg.citySnapshot?.sectorId || 1 }}</span>
          <span class="coord-mini">X:{{ slg.myCityPos.x }} Y:{{ slg.myCityPos.y }}</span>
          <button class="mini-collect-btn" title="一键收取全城产出" @click="slg.collectResources()">🌾 全收</button>
        </div>
      </div>
    </header>

    <!-- 右上角：半透明资源条（粮/木/石/金/体力） -->
    <aside class="rok-top-right">
      <div class="rok-res-pill"><i class="res-dot food">🌾</i><b>{{ formatRes(slg.resources.food) }}</b></div>
      <div class="rok-res-pill"><i class="res-dot wood">🪵</i><b>{{ formatRes(slg.resources.wood) }}</b></div>
      <div class="rok-res-pill"><i class="res-dot stone">🪨</i><b>{{ formatRes(slg.resources.stone) }}</b></div>
      <div class="rok-res-pill"><i class="res-dot gold">🪙</i><b>{{ formatRes(slg.resources.gold) }}</b></div>
      <div class="rok-res-pill stamina"><i class="res-dot">⚡</i><b>{{ slg.resources.stamina }}</b></div>
    </aside>

    <!-- 左侧中上方：进行中的内城建造/研究/训练队列卡片 -->
    <aside v-if="queues.length" class="rok-queue-column">
      <div v-for="q in queues" :key="q.queueId || ''" class="rok-queue-card">
        <div class="q-info">
          <strong>{{ queueLabel(q) }}</strong>
          <small>剩余 {{ remainSec(q.finishTimeMs) }}s</small>
        </div>
        <div class="q-btns">
          <button class="q-btn gold" @click="slg.speedupQueue(q.queueId || '', 50001, 1)">⚡加速</button>
          <button v-if="!q.helpRequested" class="q-btn blue" @click="slg.clickGuildHelp(true, q.queueId || '')">🤝求助</button>
        </div>
      </div>
    </aside>

    <!-- 左下角：《万国觉醒》标志性蓝金圆形【大地图】大按钮 + 上方建造/加速锤按钮 + 聊天提示条 -->
    <div class="rok-bottom-left">
      <div class="bl-button-col">
        <button class="rok-sub-circle" title="快速训练与总览" @click="openSubPanel('barracks', 0)">
          <span>🔨</span>
          <em v-if="queues.length" class="red-badge">{{ queues.length }}</em>
        </button>
        <button class="rok-big-map-btn" title="前往 2.5D 开放世界大地图" @click="emit('to-world')">
          <span class="big-ico">🗺</span>
          <span class="big-lbl">大地图</span>
        </button>
      </div>
      <div class="rok-chat-ticker">
        <span class="chat-ico">💬</span>
        <div class="ticker-lines">
          <div><b>王国播报：</b>点击任意 2.5D 建筑可升级/征兵/科研，点击资源气泡即可收获</div>
          <div><b>滚轮缩放：</b>可自由缩放拖拽浏览主城，点击左下角【大地图】立即出城征战</div>
        </div>
      </div>
    </div>

    <!-- 右下角：《万国觉醒》标志性皇家蓝金圆形功能徽章排 -->
    <nav class="rok-bottom-right">
      <button class="rok-medallion" @click="openSubPanel('barracks', 0)">
        <span class="m-ico">⚔</span>
        <small>兵营</small>
      </button>
      <button class="rok-medallion" @click="openSubPanel('academy')">
        <span class="m-ico">🔬</span>
        <small>学院</small>
      </button>
      <button class="rok-medallion" @click="emit('open-alliance')">
        <span class="m-ico">🚩</span>
        <small>联盟</small>
      </button>
      <button class="rok-medallion" @click="emit('open-heroes')">
        <span class="m-ico">🛡</span>
        <small>统帅</small>
      </button>
      <button class="rok-medallion" @click="emit('open-migrate')">
        <span class="m-ico">⛵</span>
        <small>迁服</small>
      </button>
      <button class="rok-medallion crimson" @click="emit('open-kvk')">
        <span class="m-ico">🔥</span>
        <small>KvK</small>
      </button>
      <button class="rok-medallion exit" @click="slg.leaveSlgToLobby()">
        <span class="m-ico">🚪</span>
        <small>大厅</small>
      </button>
    </nav>

    <!-- 建筑功能弹窗（兵营征兵 / 学院科技 / 圣光医院） -->
    <div v-if="activeSubPanel" class="sub-modal-mask" @click.self="activeSubPanel = null">
      <div class="sub-modal">
        <header class="sub-head">
          <h3>
            {{
              activeSubPanel === 'barracks'
                ? '⚔ 兵营征兵（步/骑/弓/法全开放）'
                : activeSubPanel === 'academy'
                  ? '🔬 皇家学院科技研究'
                  : '🏥 圣光医院伤兵治疗'
            }}
          </h3>
          <button class="close-x" @click="activeSubPanel = null">✕</button>
        </header>

        <div class="sub-body">
          <div v-if="activeSubPanel === 'barracks'" class="sub-grid">
            <article v-for="u in filteredUnitCards" :key="u.id" class="sub-card">
              <div class="sub-card-top">
                <span class="sub-ico">{{ u.icon }}</span>
                <div>
                  <strong>{{ u.name }}</strong>
                  <small>{{ u.desc }} · 空闲 <b>{{ idleCount(u.id).toLocaleString() }}</b></small>
                </div>
              </div>
              <div class="sub-btns">
                <button class="gold-btn sm" @click="slg.trainUnits(u.id, 500)">训练 500</button>
                <button class="blue-btn sm" @click="slg.trainUnits(u.id, 1500)">训练 1500</button>
              </div>
            </article>
          </div>

          <div v-else-if="activeSubPanel === 'academy'" class="sub-grid">
            <article v-for="t in techCards" :key="t.id" class="sub-card">
              <div class="sub-card-top">
                <span class="sub-ico">{{ t.icon }}</span>
                <div>
                  <strong>{{ t.name }}（Lv.{{ techLevel(t.id) }}）</strong>
                  <small>{{ t.desc }}</small>
                </div>
              </div>
              <button class="gold-btn sm" @click="slg.researchTech(t.id)">立即研究</button>
            </article>
          </div>

          <div v-else class="hospital-panel">
            <p>当前医院收治重伤兵总数：<strong>{{ totalWounded.toLocaleString() }}</strong></p>
            <p v-if="totalWounded === 0" class="muted">全军状态完好，暂无重伤士兵需要治疗。</p>
            <button v-else class="gold-btn" @click="healAll">💊 一键治疗全部重伤兵</button>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useSlgStore } from '../../stores/slgStore'
import cityBgUrl from '../../assets/slg/city/city_bg.jpg'
import bCastle from '../../assets/slg/city/b_castle.png'
import bWall from '../../assets/slg/city/b_wall.png'
import bFarm from '../../assets/slg/city/b_farm.png'
import bWood from '../../assets/slg/city/b_wood.png'
import bStone from '../../assets/slg/city/b_stone.png'
import bGold from '../../assets/slg/city/b_gold.png'
import bInfantry from '../../assets/slg/city/b_infantry.png'
import bCavalry from '../../assets/slg/city/b_cavalry.png'
import bArcher from '../../assets/slg/city/b_archer.png'
import bMage from '../../assets/slg/city/b_mage.png'
import bAcademy from '../../assets/slg/city/b_academy.png'
import bHospital from '../../assets/slg/city/b_hospital.png'
import bWarhall from '../../assets/slg/city/b_warhall.png'
import bEmbassy from '../../assets/slg/city/b_embassy.png'

const emit = defineEmits<{
  'to-world': []
  'open-heroes': []
  'open-alliance': []
  'open-migrate': []
  'open-kvk': []
}>()

const slg = useSlgStore()
const nowMs = ref(Date.now())
const selectedBuildingType = ref<number | null>(null)
const activeSubPanel = ref<'barracks' | 'academy' | 'hospital' | null>(null)
const filterUnitClass = ref(0)

// 2.5D 内城摄像机平移与缩放
const zoom = ref(1.04)
const panX = ref(0)
const panY = ref(0)
let dragging = false
let lastX = 0
let lastY = 0
let timer: number | undefined

onMounted(() => {
  timer = window.setInterval(() => {
    nowMs.value = Date.now()
  }, 1000)
})
onBeforeUnmount(() => {
  if (timer) clearInterval(timer)
})

interface BuildingPlot {
  type: number
  name: string
  sprite: string
  xPct: number
  yPct: number
  sizePx: number
  harvestIcon?: string
  actionKind?: 'train' | 'tech' | 'heal' | 'alliance'
  unitClass?: number
}

// 14 座建筑精准落位在 city_bg.jpg 的日光草坪石板路网格地块上
const buildingPlots: BuildingPlot[] = [
  { type: 1, name: '市政厅城堡', sprite: bCastle, xPct: 36, yPct: 33, sizePx: 215 },
  { type: 2, name: '帝国城门', sprite: bWall, xPct: 18, yPct: 26, sizePx: 158 },
  { type: 3, name: '风车农田', sprite: bFarm, xPct: 61, yPct: 26, sizePx: 142, harvestIcon: '🌾' },
  { type: 4, name: '林地伐木场', sprite: bWood, xPct: 75, yPct: 36, sizePx: 142, harvestIcon: '🪵' },
  { type: 5, name: '晶石采石场', sprite: bStone, xPct: 84, yPct: 51, sizePx: 144, harvestIcon: '🪨' },
  { type: 6, name: '皇家金矿', sprite: bGold, xPct: 71, yPct: 69, sizePx: 146, harvestIcon: '🪙' },
  { type: 11, name: '皇家学院', sprite: bAcademy, xPct: 49, yPct: 45, sizePx: 162, actionKind: 'tech' },
  { type: 7, name: '圣盾步兵营', sprite: bInfantry, xPct: 42, yPct: 58, sizePx: 158, actionKind: 'train', unitClass: 1 },
  { type: 8, name: '疾风骑兵营', sprite: bCavalry, xPct: 24, yPct: 53, sizePx: 154, actionKind: 'train', unitClass: 2 },
  { type: 9, name: '银月弓兵营', sprite: bArcher, xPct: 11, yPct: 44, sizePx: 148, actionKind: 'train', unitClass: 3 },
  { type: 10, name: '奥术法师塔', sprite: bMage, xPct: 63, yPct: 50, sizePx: 156, actionKind: 'train', unitClass: 4 },
  { type: 12, name: '圣光医院', sprite: bHospital, xPct: 29, yPct: 72, sizePx: 152, actionKind: 'heal' },
  { type: 13, name: '战争大厅', sprite: bWarhall, xPct: 47, yPct: 75, sizePx: 156, actionKind: 'alliance' },
  { type: 14, name: '联盟大使馆', sprite: bEmbassy, xPct: 60, yPct: 65, sizePx: 152, actionKind: 'alliance' },
]

const unitCards = [
  { id: 11, unitClass: 1, name: 'T1 帝国步兵', icon: '🛡', desc: '射程 1.5 · 近战克骑' },
  { id: 12, unitClass: 1, name: 'T2 重甲步兵', icon: '🛡', desc: '射程 1.5 · 进阶步兵' },
  { id: 21, unitClass: 2, name: 'T1 轻骑兵', icon: '🐴', desc: '射程 1.5 · 极速克弓法' },
  { id: 22, unitClass: 2, name: 'T2 枪骑兵', icon: '🐴', desc: '射程 1.5 · 进阶骑兵' },
  { id: 31, unitClass: 3, name: 'T1 弓箭手', icon: '🏹', desc: '射程 4.5 · 隔河远程风筝' },
  { id: 32, unitClass: 3, name: 'T2 长弓手', icon: '🏹', desc: '射程 4.5 · 进阶弓手' },
  { id: 41, unitClass: 4, name: 'T1 奥术法师', icon: '🔮', desc: '射程 5.0 · 魔法远程 AoE' },
  { id: 42, unitClass: 4, name: 'T2 烈焰法师', icon: '🔮', desc: '射程 5.0 · 进阶法师' },
]

const techCards = [
  { id: 101, name: '精耕细作', icon: '🌾', desc: '提升大地图资源采集速度' },
  { id: 102, name: '重载辎重', icon: '📦', desc: '提升出征部队资源负重上限' },
  { id: 201, name: '锋锐锻造', icon: '⚔', desc: '提升全军攻击力' },
  { id: 202, name: '精铁甲胄', icon: '🛡', desc: '提升全军防御力' },
  { id: 203, name: '强军体魄', icon: '❤', desc: '提升全军生命值' },
  { id: 204, name: '疾行军靴', icon: '💨', desc: '提升大地图行军速度' },
  { id: 205, name: '战鼓激昂', icon: '🔥', desc: '提升实时战斗怒气回复速度' },
]

const sortedBuildings = computed(() => {
  const lvMap = new Map((slg.citySnapshot?.buildings ?? []).map(b => [Number(b.buildingType), Number(b.level || 1)]))
  return buildingPlots
    .map(p => ({ ...p, level: lvMap.get(p.type) ?? 1 }))
    .sort((a, b) => a.yPct - b.yPct)
})

const filteredUnitCards = computed(() =>
  filterUnitClass.value > 0
    ? unitCards.filter(u => u.unitClass === filterUnitClass.value)
    : unitCards,
)

const castleLevel = computed(() => sortedBuildings.value.find(b => b.type === 1)?.level ?? 1)
const queues = computed(() => slg.citySnapshot?.queues ?? [])
const totalWounded = computed(() =>
  Object.values(slg.citySnapshot?.woundedTroops ?? {}).reduce((s, v) => s + Number(v || 0), 0),
)

function selectBuilding(bType: number) {
  selectedBuildingType.value = selectedBuildingType.value === bType ? null : bType
}

function openSubPanel(panel: 'barracks' | 'academy' | 'hospital', unitClass = 0) {
  filterUnitClass.value = unitClass
  activeSubPanel.value = panel
  selectedBuildingType.value = null
}

function queueForBuilding(bType: number) {
  return queues.value.find(q => {
    const qt = Number(q.queueType || 0)
    const tid = Number(q.targetId || 0)
    if (qt === 1 && tid === bType) return true
    if (qt === 2 && bType === 11) return true
    if (qt === 4 && bType === 12) return true
    if (qt === 3) {
      const cls = Math.floor(tid / 10)
      if (cls === 1 && bType === 7) return true
      if (cls === 2 && bType === 8) return true
      if (cls === 3 && bType === 9) return true
      if (cls === 4 && bType === 10) return true
    }
    return false
  })
}

function formatRes(n: number): string {
  if (n >= 100000) return `${(n / 10000).toFixed(1)}万`
  return n.toLocaleString()
}

function idleCount(unitId: number): number {
  return Number(slg.citySnapshot?.idleTroops?.[String(unitId)] ?? 0)
}

function techLevel(techId: number): number {
  return Number(slg.citySnapshot?.techLevels?.[String(techId)] ?? 0)
}

function remainSec(endMs?: number | string | null): number {
  return Math.max(0, Math.ceil((Number(endMs ?? 0) - nowMs.value) / 1000))
}

function queueLabel(q: { queueType?: number | null; targetId?: number | string | null }): string {
  const t = Number(q.queueType || 1)
  if (t === 1) return `升级建筑#${q.targetId}`
  if (t === 2) return `研究科技#${q.targetId}`
  if (t === 3) return `训练兵种#${q.targetId}`
  return '医院治疗'
}

function healAll() {
  const wounded = slg.citySnapshot?.woundedTroops ?? {}
  const req: Record<number, number> = {}
  for (const [k, v] of Object.entries(wounded)) {
    if (Number(v) > 0) req[Number(k)] = Number(v)
  }
  slg.healWounded(req)
}

function onWheel(e: WheelEvent) {
  const next = zoom.value * (e.deltaY < 0 ? 1.09 : 0.92)
  if (next < 0.72) {
    // 缩小突破边界平滑切出大地图（复刻万国觉醒无极缩放）
    emit('to-world')
    return
  }
  zoom.value = Math.max(0.78, Math.min(1.55, next))
}

function onDragStart(e: MouseEvent) {
  if ((e.target as HTMLElement).closest('button, .sub-modal')) return
  dragging = true
  lastX = e.clientX
  lastY = e.clientY
}

function onDragMove(e: MouseEvent) {
  if (!dragging) return
  panX.value = Math.max(-280, Math.min(280, panX.value + (e.clientX - lastX)))
  panY.value = Math.max(-180, Math.min(180, panY.value + (e.clientY - lastY)))
  lastX = e.clientX
  lastY = e.clientY
}

function onDragEnd() {
  dragging = false
}
</script>

<style scoped>
.rok-city-scene {
  position: fixed;
  inset: 0;
  overflow: hidden;
  background: #6c8f43;
  user-select: none;
  z-index: 400;
}
.city-stage-viewport {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  cursor: grab;
}
.city-stage-viewport:active {
  cursor: grabbing;
}
.city-stage {
  position: relative;
  width: max(100vw, 178vh);
  aspect-ratio: 16 / 9;
  transition: transform 0.08s ease-out;
  transform-origin: center center;
}
.city-terrain-img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
  pointer-events: none;
  filter: saturate(1.08) contrast(1.03);
}

/* 2.5D 等距建筑实体 */
.city-building {
  position: absolute;
  transform: translate(-50%, -62%);
  cursor: pointer;
  display: flex;
  flex-direction: column;
  align-items: center;
  transition: filter 0.16s ease, transform 0.16s ease;
}
.city-building:hover {
  filter: brightness(1.08) drop-shadow(0 0 12px rgba(254, 240, 138, 0.55));
  transform: translate(-50%, -64%) scale(1.03);
}
.city-building.selected {
  filter: brightness(1.1) drop-shadow(0 0 16px rgba(251, 191, 36, 0.85));
}
.ground-shadow {
  position: absolute;
  bottom: 14%;
  width: 78%;
  height: 24%;
  border-radius: 50%;
  background: radial-gradient(ellipse at center, rgba(24, 42, 16, 0.45) 0%, rgba(24, 42, 16, 0) 72%);
  pointer-events: none;
}
.select-ring {
  position: absolute;
  bottom: 10%;
  width: 86%;
  height: 30%;
  border-radius: 50%;
  border: 3px solid #fde047;
  box-shadow: 0 0 18px rgba(250, 204, 21, 0.8), inset 0 0 12px rgba(250, 204, 21, 0.4);
  pointer-events: none;
}
.building-sprite {
  width: 100%;
  height: auto;
  display: block;
  pointer-events: none;
  filter: drop-shadow(0 8px 10px rgba(15, 28, 12, 0.35));
}
.building-plate {
  margin-top: -12px;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 2px 9px 2px 3px;
  border-radius: 999px;
  background: rgba(18, 28, 42, 0.82);
  border: 1.5px solid rgba(244, 207, 115, 0.78);
  color: #fffbeb;
  font-size: 11px;
  font-weight: 700;
  white-space: nowrap;
  box-shadow: 0 3px 8px rgba(0, 0, 0, 0.45);
}
.lv-gem {
  display: inline-grid;
  place-items: center;
  min-width: 18px;
  height: 18px;
  border-radius: 50%;
  background: linear-gradient(180deg, #38bdf8, #1d4ed8);
  border: 1px solid #fde68a;
  font-style: normal;
  font-size: 10px;
  font-weight: 800;
  color: #fff;
}

/* 悬浮收获气泡（对标万国觉醒玉米/木材气泡） */
.harvest-bubble {
  position: absolute;
  top: -14px;
  z-index: 5;
  width: 38px;
  height: 38px;
  border-radius: 50% 50% 50% 4px;
  transform: rotate(-45deg);
  background: linear-gradient(180deg, #ffffff, #fef3c7);
  border: 2px solid #d97706;
  box-shadow: 0 6px 14px rgba(0, 0, 0, 0.35);
  display: grid;
  place-items: center;
  cursor: pointer;
  animation: bobBubble 2s ease-in-out infinite;
}
.bubble-emoji {
  transform: rotate(45deg);
  font-size: 18px;
  line-height: 1;
}
@keyframes bobBubble {
  0%, 100% { transform: rotate(-45deg) translate(0, 0); }
  50% { transform: rotate(-45deg) translate(3px, -3px); }
}

.building-progress-pill {
  position: absolute;
  top: -16px;
  z-index: 8;
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 3px 8px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.92);
  border: 1.5px solid #fbbf24;
  color: #fef08a;
  font-size: 11px;
  font-weight: 700;
  white-space: nowrap;
}
.fast-btn, .help-btn {
  border: none;
  border-radius: 50%;
  width: 20px;
  height: 20px;
  cursor: pointer;
  font-size: 11px;
  display: grid;
  place-items: center;
}
.fast-btn { background: #f59e0b; color: #1c130a; }
.help-btn { background: #0ea5e9; color: #fff; }

/* 建筑选中圆形操作气泡菜单 */
.radial-menu {
  position: absolute;
  top: calc(100% + 4px);
  display: flex;
  gap: 10px;
  padding: 8px 12px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.88);
  border: 2px solid #f59e0b;
  box-shadow: 0 12px 28px rgba(0, 0, 0, 0.55);
  z-index: 30;
}
.radial-btn {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  background: linear-gradient(180deg, #3b82f6, #1d4ed8);
  border: 2px solid #fde68a;
  color: #fff;
  border-radius: 12px;
  padding: 5px 10px;
  min-width: 68px;
  cursor: pointer;
  white-space: nowrap;
}
.radial-btn.upgrade { background: linear-gradient(180deg, #f59e0b, #b45309); }
.radial-btn.green { background: linear-gradient(180deg, #10b981, #047857); }
.radial-btn.gold { background: linear-gradient(180deg, #eab308, #a16207); }
.radial-btn .r-ico { font-size: 16px; }
.radial-btn small { font-size: 11px; font-weight: 700; }

/* ==================== ROK 经典 HUD ==================== */
.rok-top-left {
  position: fixed;
  top: 10px;
  left: 10px;
  display: flex;
  align-items: flex-start;
  gap: 8px;
  z-index: 450;
}
.rok-avatar-crest {
  position: relative;
  width: 60px;
  height: 66px;
  background: linear-gradient(180deg, #1d4ed8, #1e3a8a);
  border: 2.5px solid #f5d07a;
  border-radius: 10px 10px 30px 30px;
  display: grid;
  place-items: center;
  box-shadow: 0 6px 16px rgba(0, 0, 0, 0.5);
}
.avatar-circle {
  width: 46px;
  height: 46px;
  border-radius: 50%;
  background: radial-gradient(circle at 35% 30%, #fef08a, #b45309);
  border: 2px solid #fffbeb;
  display: grid;
  place-items: center;
  font-size: 24px;
}
.castle-lv-ribbon {
  position: absolute;
  bottom: -6px;
  padding: 1px 8px;
  border-radius: 999px;
  background: #b91c1c;
  border: 1.5px solid #fde68a;
  color: #fff;
  font-size: 10px;
  font-weight: 800;
}
.rok-power-stack {
  display: grid;
  gap: 5px;
  padding-top: 2px;
}
.power-bar-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 14px 4px 8px;
  border-radius: 6px;
  background: linear-gradient(180deg, rgba(226, 232, 240, 0.94), rgba(148, 163, 184, 0.92));
  border: 1.5px solid #475569;
  color: #0f172a;
  font-size: 15px;
  box-shadow: 0 4px 10px rgba(0, 0, 0, 0.35);
}
.vip-row {
  display: flex;
  align-items: center;
  gap: 6px;
}
.vip-pill {
  padding: 2px 8px;
  border-radius: 6px;
  background: linear-gradient(180deg, #92400e, #451a03);
  border: 1px solid #fbbf24;
  color: #fde68a;
  font-size: 11px;
  font-weight: 800;
}
.coord-mini {
  padding: 2px 8px;
  border-radius: 6px;
  background: rgba(15, 23, 42, 0.72);
  color: #e2e8f0;
  font-size: 11px;
}
.mini-collect-btn {
  padding: 2px 8px;
  border-radius: 6px;
  background: linear-gradient(180deg, #22c55e, #15803d);
  border: 1px solid #bbf7d0;
  color: #fff;
  font-size: 11px;
  font-weight: 700;
  cursor: pointer;
}

.rok-top-right {
  position: fixed;
  top: 10px;
  right: 12px;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  z-index: 450;
}
.rok-res-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 12px 4px 6px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.78);
  border: 1.5px solid rgba(244, 207, 115, 0.65);
  color: #fffbeb;
  font-size: 13px;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.35);
}
.res-dot {
  font-style: normal;
  font-size: 15px;
}

.rok-queue-column {
  position: fixed;
  top: 94px;
  left: 12px;
  display: grid;
  gap: 6px;
  width: 215px;
  z-index: 440;
}
.rok-queue-card {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 7px 10px;
  border-radius: 10px;
  background: rgba(15, 23, 42, 0.86);
  border: 1.5px solid #f59e0b;
  color: #fef3c7;
  font-size: 12px;
}
.q-info small {
  display: block;
  color: #fcd34d;
  font-size: 11px;
}
.q-btns {
  display: flex;
  gap: 4px;
}
.q-btn {
  border: none;
  border-radius: 6px;
  padding: 3px 7px;
  font-size: 11px;
  font-weight: 700;
  cursor: pointer;
}
.q-btn.gold { background: #f59e0b; color: #1c130a; }
.q-btn.blue { background: #0284c7; color: #fff; }

/* 左下角：万国觉醒标志性大圆形【大地图】切换钮 + 锤子钮 + 聊天栏 */
.rok-bottom-left {
  position: fixed;
  bottom: 12px;
  left: 12px;
  display: flex;
  align-items: flex-end;
  gap: 10px;
  z-index: 450;
}
.bl-button-col {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
}
.rok-sub-circle {
  position: relative;
  width: 50px;
  height: 50px;
  border-radius: 50%;
  background: radial-gradient(circle at 35% 30%, #38bdf8, #1d4ed8 72%, #172554);
  border: 2.5px solid #f5d07a;
  color: #fff;
  font-size: 22px;
  display: grid;
  place-items: center;
  cursor: pointer;
  box-shadow: 0 6px 16px rgba(0, 0, 0, 0.5);
}
.red-badge {
  position: absolute;
  top: -3px;
  right: -3px;
  min-width: 18px;
  height: 18px;
  border-radius: 999px;
  background: #dc2626;
  border: 1.5px solid #fff;
  color: #fff;
  font-style: normal;
  font-size: 11px;
  font-weight: 800;
  display: grid;
  place-items: center;
}
.rok-big-map-btn {
  width: 78px;
  height: 78px;
  border-radius: 50%;
  background: radial-gradient(circle at 35% 28%, #60a5fa, #1d4ed8 65%, #1e3a8a);
  border: 3.5px solid #f5d07a;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.55), inset 0 2px 6px rgba(255, 255, 255, 0.45);
  color: #fffbeb;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: transform 0.14s ease;
}
.rok-big-map-btn:hover {
  transform: scale(1.06);
  filter: brightness(1.1);
}
.big-ico {
  font-size: 28px;
  line-height: 1;
}
.big-lbl {
  font-size: 12px;
  font-weight: 800;
  margin-top: 2px;
  text-shadow: 0 1px 4px #000;
}
.rok-chat-ticker {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 12px;
  border-radius: 10px;
  background: rgba(15, 23, 42, 0.72);
  border: 1px solid rgba(244, 207, 115, 0.38);
  color: #e2e8f0;
  font-size: 11px;
  max-width: 390px;
}
.chat-ico { font-size: 18px; }
.ticker-lines b { color: #fde047; }

/* 右下角：万国觉醒圆形蓝金功能徽章排 */
.rok-bottom-right {
  position: fixed;
  bottom: 12px;
  right: 12px;
  display: flex;
  gap: 8px;
  z-index: 450;
}
.rok-medallion {
  width: 56px;
  height: 56px;
  border-radius: 50%;
  background: radial-gradient(circle at 35% 28%, #38bdf8, #1d4ed8 72%, #172554);
  border: 2.5px solid #f5d07a;
  box-shadow: 0 6px 16px rgba(0, 0, 0, 0.5), inset 0 2px 4px rgba(255, 255, 255, 0.35);
  color: #fffbeb;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: transform 0.14s ease;
}
.rok-medallion:hover {
  transform: translateY(-3px) scale(1.05);
}
.rok-medallion.crimson {
  background: radial-gradient(circle at 35% 28%, #fb7185, #b91c1c 72%, #7f1d1d);
}
.rok-medallion.exit {
  background: radial-gradient(circle at 35% 28%, #64748b, #334155 72%, #0f172a);
}
.m-ico { font-size: 20px; line-height: 1; }
.rok-medallion small { font-size: 10px; font-weight: 800; margin-top: 2px; text-shadow: 0 1px 3px #000; }

/* 子功能弹窗 */
.sub-modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(8, 13, 22, 0.72);
  display: grid;
  place-items: center;
  z-index: 620;
}
.sub-modal {
  width: min(680px, 94vw);
  max-height: 82vh;
  display: flex;
  flex-direction: column;
  background: linear-gradient(180deg, #241c15, #14110e);
  border: 2px solid #d9a441;
  border-radius: 14px;
  color: #fef3c7;
  overflow: hidden;
  box-shadow: 0 22px 54px rgba(0, 0, 0, 0.72);
}
.sub-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 13px 18px;
  background: linear-gradient(90deg, #3b2a19, #241b12);
  border-bottom: 1px solid rgba(217, 164, 65, 0.45);
}
.sub-head h3 { margin: 0; font-size: 15px; }
.close-x { background: none; border: none; color: #fcd34d; font-size: 18px; cursor: pointer; }
.sub-body { padding: 14px 18px; overflow-y: auto; }
.sub-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 10px; }
.sub-card {
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(217, 164, 65, 0.35);
  border-radius: 10px;
  padding: 11px 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.sub-card-top { display: flex; gap: 10px; align-items: center; }
.sub-ico {
  width: 36px;
  height: 36px;
  border-radius: 9px;
  background: rgba(217, 164, 65, 0.18);
  display: grid;
  place-items: center;
  font-size: 18px;
}
.sub-card-top small { display: block; color: #cbd5e1; font-size: 12px; margin-top: 2px; }
.sub-btns { display: flex; gap: 8px; }
.hospital-panel { text-align: center; padding: 24px 0; }
.muted { color: #94a3b8; font-size: 13px; }
.gold-btn {
  background: linear-gradient(180deg, #eab308, #b45309);
  color: #1c130a;
  font-weight: 800;
  border: 1px solid #fef08a;
  border-radius: 8px;
  padding: 7px 14px;
  cursor: pointer;
}
.blue-btn {
  background: linear-gradient(180deg, #38bdf8, #0369a1);
  color: #fff;
  font-weight: 700;
  border: 1px solid #bae6fd;
  border-radius: 8px;
  padding: 7px 14px;
  cursor: pointer;
}
.gold-btn.sm, .blue-btn.sm { padding: 5px 10px; font-size: 12px; }
</style>
