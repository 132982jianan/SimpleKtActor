<template>
  <div class="slg-modal-mask" @click.self="emit('close')">
    <div class="slg-modal">
      <header class="slg-modal-head">
        <h3>🚩 {{ title }}（目标 {{ targetX }}, {{ targetY }}）</h3>
        <button class="close-btn" @click="emit('close')">✕</button>
      </header>

      <div class="modal-body">
        <div class="section">
          <label>选择主将 / 副将（决定带兵上限与技能流派）</label>
          <div class="hero-select-row">
            <select v-model.number="leadHeroId" class="slg-input">
              <option v-for="h in availableHeroes" :key="h.heroId" :value="h.heroId">
                主将：{{ heroName(h.heroId) }} (Lv.{{ h.level }} · 带兵 {{ h.leadCapacity }})
              </option>
            </select>
            <select v-model.number="viceHeroId" class="slg-input">
              <option :value="0">无副将</option>
              <option v-for="h in availableHeroes" :key="h.heroId" :value="h.heroId">
                副将：{{ heroName(h.heroId) }} (Lv.{{ h.level }})
              </option>
            </select>
          </div>
        </div>

        <div class="section">
          <div class="troop-head">
            <label>编入兵力（总计 {{ totalSelected }} / 上限 {{ maxLeadCap }}）</label>
            <button class="btn-outline sm" @click="autoFill">一键满编</button>
          </div>
          <div class="unit-sliders">
            <div v-for="u in idleUnitRows" :key="u.unitId" class="unit-row">
              <span class="uname">{{ u.label }}（空闲 {{ u.max }}）</span>
              <input
                v-model.number="selectedUnits[u.unitId]"
                type="range"
                min="0"
                :max="u.max"
                step="50"
              />
              <input
                v-model.number="selectedUnits[u.unitId]"
                type="number"
                min="0"
                :max="u.max"
                class="num-input"
              />
            </div>
          </div>
        </div>

        <div v-if="mode === 'rallyCreate'" class="section">
          <label>集结准备倒计时</label>
          <select v-model.number="prepareSec" class="slg-input">
            <option :value="30">30 秒（快速集结）</option>
            <option :value="60">1 分钟</option>
            <option :value="180">3 分钟</option>
            <option :value="300">5 分钟</option>
          </select>
        </div>

        <footer class="foot">
          <button class="btn-outline" @click="emit('close')">取消</button>
          <button class="gold-btn" :disabled="totalSelected <= 0 || !leadHeroId" @click="submit">
            ⚔ 确认出征（{{ totalSelected }} 兵）
          </button>
        </footer>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { proto } from '../../proto/game_proto'
import { useSlgStore } from '../../stores/slgStore'

const props = defineProps<{
  mode: 'march' | 'rallyCreate' | 'rallyJoin'
  title: string
  marchType: proto.SlgMarchType
  targetX: number
  targetY: number
  targetObjId?: number
  targetTroopId?: number
  rallyId?: number
}>()

const emit = defineEmits<{ close: [] }>()
const slg = useSlgStore()

const heroNames: Record<number, string> = {
  1001: '🛡 亚瑟(步)', 1002: '🔥 伊格尼斯(法)', 1003: '🐴 兰斯洛特(骑)', 1004: '🏹 希尔薇(弓)',
  1005: '🌿 奥利安(治)', 1006: '🪓 索尔格(狂)', 1007: '❄ 芙蕾雅(控)', 1008: '👑 理查德(统)',
}
const unitNames: Record<number, string> = {
  11: '🛡 T1 步兵', 12: '🛡 T2 重步兵', 13: '🛡 T3 圣殿步兵', 14: '🛡 T4 皇家禁卫',
  21: '🐴 T1 轻骑兵', 22: '🐴 T2 枪骑兵', 23: '🐴 T3 圣骑兵', 24: '🐴 T4 狮心铁骑',
  31: '🏹 T1 弓箭手', 32: '🏹 T2 长弓手', 33: '🏹 T3 精灵射手', 34: '🏹 T4 银月神射',
  41: '🔮 T1 见习法师', 42: '🔮 T2 烈焰法师', 43: '🔮 T3 奥术魔导', 44: '🔮 T4 炽焰贤者',
}

const availableHeroes = computed(() =>
  (slg.citySnapshot?.heroes ?? [])
    .filter(h => Number(h.deployedTroopId || 0) === 0)
    .map(h => ({
      heroId: Number(h.heroId || 0),
      level: Number(h.level || 1),
      leadCapacity: Number(h.leadCapacity || 3000),
    })),
)

const idleUnitRows = computed(() => {
  const map = slg.citySnapshot?.idleTroops ?? {}
  return Object.entries(map)
    .map(([k, v]) => ({ unitId: Number(k), max: Number(v || 0), label: unitNames[Number(k)] ?? `兵种#${k}` }))
    .filter(r => r.max > 0)
    .sort((a, b) => a.unitId - b.unitId)
})

const leadHeroId = ref(0)
const viceHeroId = ref(0)
const prepareSec = ref(30)
const selectedUnits = reactive<Record<number, number>>({})

const maxLeadCap = computed(() => {
  const h1 = availableHeroes.value.find(h => h.heroId === leadHeroId.value)
  const h2 = availableHeroes.value.find(h => h.heroId === viceHeroId.value)
  return (h1?.leadCapacity ?? 3000) + Math.round((h2?.leadCapacity ?? 0) * 0.5)
})

const totalSelected = computed(() =>
  Object.values(selectedUnits).reduce((sum, n) => sum + Math.max(0, Number(n || 0)), 0),
)

function heroName(id: number): string {
  return heroNames[id] ?? `英雄#${id}`
}

function autoFill() {
  let remain = maxLeadCap.value
  for (const r of idleUnitRows.value) {
    const take = Math.min(r.max, remain)
    selectedUnits[r.unitId] = take
    remain -= take
  }
}

onMounted(() => {
  if (availableHeroes.value.length > 0) {
    leadHeroId.value = availableHeroes.value[0].heroId
  }
  if (availableHeroes.value.length > 1) {
    viceHeroId.value = availableHeroes.value[1].heroId
  }
  autoFill()
})

function submit() {
  const heroIds = [leadHeroId.value]
  if (viceHeroId.value && viceHeroId.value !== leadHeroId.value) {
    heroIds.push(viceHeroId.value)
  }
  const units: Record<number, number> = {}
  for (const [k, v] of Object.entries(selectedUnits)) {
    const cnt = Math.max(0, Math.floor(Number(v || 0)))
    if (cnt > 0) units[Number(k)] = cnt
  }
  if (props.mode === 'rallyCreate') {
    slg.createRally(props.targetObjId ?? 0, props.targetX, props.targetY, prepareSec.value, heroIds, units)
  } else if (props.mode === 'rallyJoin') {
    slg.joinRally(props.rallyId ?? 0, heroIds, units)
  } else {
    slg.createMarch({
      marchType: props.marchType,
      targetX: props.targetX,
      targetY: props.targetY,
      targetObjId: props.targetObjId ?? 0,
      targetTroopId: props.targetTroopId ?? 0,
      heroIds,
      unitId2CountMap: units,
    })
  }
  emit('close')
}
</script>

<style scoped>
.slg-modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(8, 13, 22, 0.78);
  display: grid;
  place-items: center;
  z-index: 620;
}
.slg-modal {
  width: min(560px, 95vw);
  background: linear-gradient(180deg, #241c15, #14110e);
  border: 2px solid #c59b47;
  border-radius: 14px;
  color: #fef3c7;
  overflow: hidden;
}
.slg-modal-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 13px 18px;
  background: linear-gradient(90deg, #3b2a19, #241b12);
  border-bottom: 1px solid rgba(197, 155, 71, 0.45);
}
.slg-modal-head h3 {
  margin: 0;
  font-size: 15px;
}
.close-btn {
  background: none;
  border: none;
  color: #fcd34d;
  font-size: 18px;
  cursor: pointer;
}
.modal-body {
  padding: 16px 18px;
  display: grid;
  gap: 14px;
}
.section label {
  display: block;
  font-size: 13px;
  color: #fcd34d;
  margin-bottom: 6px;
}
.hero-select-row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
}
.slg-input {
  background: #111827;
  color: #fef3c7;
  border: 1px solid rgba(197, 155, 71, 0.5);
  border-radius: 7px;
  padding: 7px 9px;
  width: 100%;
}
.troop-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.unit-sliders {
  display: grid;
  gap: 8px;
  max-height: 210px;
  overflow-y: auto;
}
.unit-row {
  display: grid;
  grid-template-columns: 170px 1fr 78px;
  align-items: center;
  gap: 8px;
  font-size: 13px;
}
.num-input {
  background: #0f172a;
  color: #fff;
  border: 1px solid #475569;
  border-radius: 6px;
  padding: 4px 6px;
  text-align: right;
}
.foot {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
.gold-btn {
  background: linear-gradient(180deg, #eab308, #b45309);
  color: #1c130a;
  font-weight: 800;
  border: 1px solid #fef08a;
  border-radius: 8px;
  padding: 8px 16px;
  cursor: pointer;
}
.gold-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.btn-outline {
  background: rgba(56, 189, 248, 0.14);
  border: 1px solid rgba(56, 189, 248, 0.45);
  color: #bae6fd;
  border-radius: 8px;
  padding: 7px 14px;
  cursor: pointer;
}
.btn-outline.sm {
  padding: 3px 9px;
  font-size: 12px;
}
</style>
