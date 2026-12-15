<template>
  <div class="slg-modal-mask" @click.self="emit('close')">
    <div class="slg-modal">
      <header class="slg-modal-head">
        <h3>📋 预设出征编队</h3>
        <button class="close-btn" @click="emit('close')">✕</button>
      </header>

      <div class="modal-body">
        <div class="slot-tabs">
          <button
            v-for="idx in [1, 2, 3]"
            :key="idx"
            class="slot-tab"
            :class="{ active: slotIndex === idx }"
            @click="selectSlot(idx)"
          >
            编队槽位 {{ idx }}
          </button>
        </div>

        <section class="panel-box">
          <h4>主副统帅配置</h4>
          <div class="commander-row">
            <label>
              <span>主将</span>
              <select v-model.number="leadHeroId" class="slg-input">
                <option v-for="h in heroList" :key="h.heroId" :value="h.heroId">
                  {{ heroName(h.heroId) }} (Lv.{{ h.level }})
                </option>
              </select>
            </label>
            <label>
              <span>副将</span>
              <select v-model.number="viceHeroId" class="slg-input">
                <option :value="0">无副将</option>
                <option v-for="h in heroList" :key="h.heroId" :value="h.heroId" :disabled="h.heroId === leadHeroId">
                  {{ heroName(h.heroId) }} (Lv.{{ h.level }})
                </option>
              </select>
            </label>
          </div>
        </section>

        <section class="panel-box">
          <div class="box-head">
            <h4>预设携兵配比（统帅带兵上限 {{ maxLeadCapacity.toLocaleString() }}）</h4>
            <button class="mini-fill" @click="fillMax">一键满编</button>
          </div>
          <div class="unit-grid">
            <div v-for="u in unitRows" :key="u.unitId" class="unit-row">
              <span>{{ u.label }}<small class="idle-hint">（城内闲置 {{ u.idle.toLocaleString() }}）</small></span>
              <input
                v-model.number="unitCounts[u.unitId]"
                type="number"
                min="0"
                :max="maxLeadCapacity"
                class="slg-input num"
              />
            </div>
          </div>
        </section>

        <footer class="modal-foot">
          <span class="total-tip">
            本编队预设兵力：<b>{{ totalSelectedUnits.toLocaleString() }}</b> / {{ maxLeadCapacity.toLocaleString() }}
          </span>
          <button class="gold-btn" @click="savePreset">💾 保存编队 {{ slotIndex }}</button>
        </footer>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useSlgStore } from '../../stores/slgStore'

const emit = defineEmits<{ close: [] }>()
const slg = useSlgStore()

const heroNames: Record<number, string> = {
  1001: '🛡 圣盾骑士·亚瑟',
  1002: '🔥 烈焰魔导·伊格尼斯',
  1003: '🐴 疾风枪骑·兰斯洛特',
  1004: '🏹 精灵神射·希尔薇',
  1005: '🌿 自然德鲁伊·奥利安',
  1006: '🪓 狂怒战斧·索尔格',
  1007: '❄ 冰霜女巫·芙蕾雅',
  1008: '👑 狮心统帅·理查德',
}

const heroList = computed(() =>
  (slg.citySnapshot?.heroes ?? []).map(h => ({
    ...h,
    heroId: Number(h.heroId || 0),
  })),
)

const unitRows = computed(() => {
  const idle = (slg.citySnapshot?.idleTroops ?? {}) as Record<string, number>
  const defs = [
    { unitId: 11, label: '🛡 T1 圣盾步兵' },
    { unitId: 21, label: '🐴 T1 疾风骑兵' },
    { unitId: 31, label: '🏹 T1 银月弓兵' },
    { unitId: 41, label: '🔮 T1 奥术法师' },
  ]
  return defs.map(d => ({
    ...d,
    idle: Number(idle[String(d.unitId)] ?? 0),
  }))
})

const slotIndex = ref(1)
const leadHeroId = ref(1001)
const viceHeroId = ref(1002)
const unitCounts = reactive<Record<number, number>>({ 11: 1000, 21: 1000, 31: 1000, 41: 0 })

const totalSelectedUnits = computed(() =>
  Object.values(unitCounts).reduce((acc, v) => acc + Math.max(0, Number(v || 0)), 0),
)

const maxLeadCapacity = computed(() => {
  const lead = heroList.value.find(h => h.heroId === leadHeroId.value)
  const vice = viceHeroId.value ? heroList.value.find(h => h.heroId === viceHeroId.value) : null
  const leadCap = Number(lead?.leadCapacity ?? 3000)
  const viceCap = vice ? Math.floor(Number(vice.leadCapacity ?? 0) * 0.5) : 0
  return Math.max(1000, leadCap + viceCap)
})

const heroPreferredUnitId: Record<number, number> = {
  1001: 11, // 亚瑟 -> 步兵
  1002: 41, // 伊格尼斯 -> 法师
  1003: 21, // 兰斯洛特 -> 骑兵
  1004: 31, // 希尔薇 -> 弓兵
}

onMounted(() => {
  slg.requestCityInfo()
})

function heroName(heroId: number): string {
  return heroNames[heroId] ?? `统帅#${heroId}`
}

function selectSlot(idx: number) {
  slotIndex.value = idx
  const preset = (slg.citySnapshot?.presets ?? []).find(f => Number(f.slotIndex) === idx)
  if (preset) {
    const heroes = (preset.heroIds ?? []).map(Number)
    if (heroes[0]) leadHeroId.value = heroes[0]
    viceHeroId.value = heroes[1] ?? 0
    const map = (preset.unitId2CountMap ?? {}) as Record<string, number>
    for (const u of unitRows.value) {
      unitCounts[u.unitId] = Number(map[String(u.unitId)] ?? 0)
    }
  }
}

watch(
  () => slg.citySnapshot?.presets,
  () => selectSlot(slotIndex.value),
  { immediate: true },
)

function fillMax() {
  let remain = maxLeadCapacity.value
  const totalIdle = unitRows.value.reduce((acc, u) => acc + u.idle, 0)
  if (totalIdle > 0) {
    // 有城内闲置兵力时，优先按主将专精兵种再到其余兵种填满至带兵上限
    const pref = heroPreferredUnitId[leadHeroId.value] ?? 11
    const ordered = [...unitRows.value].sort((a, b) => (a.unitId === pref ? -1 : b.unitId === pref ? 1 : 0))
    for (const u of ordered) {
      const take = Math.min(u.idle, remain)
      unitCounts[u.unitId] = take
      remain -= take
    }
    return
  }
  // 部队全员在外或伤兵尚未回城时，仍按统帅带兵上限生成标准满编预设（优先主/副将专精兵种，不再清零）
  const pref1 = heroPreferredUnitId[leadHeroId.value] ?? 11
  const pref2 = viceHeroId.value ? (heroPreferredUnitId[viceHeroId.value] ?? 0) : 0
  for (const u of unitRows.value) {
    unitCounts[u.unitId] = 0
  }
  if (pref2 && pref2 !== pref1) {
    const primaryCnt = Math.floor(remain * 0.6)
    unitCounts[pref1] = primaryCnt
    unitCounts[pref2] = remain - primaryCnt
  } else {
    unitCounts[pref1] = remain
  }
}

function savePreset() {
  const heroIds = [leadHeroId.value]
  if (viceHeroId.value && viceHeroId.value !== leadHeroId.value) {
    heroIds.push(viceHeroId.value)
  }
  const units: Record<number, number> = {}
  for (const [k, v] of Object.entries(unitCounts)) {
    const cnt = Math.max(0, Math.floor(Number(v || 0)))
    if (cnt > 0) units[Number(k)] = cnt
  }
  slg.saveFormation(slotIndex.value, heroIds, units)
}
</script>

<style scoped>
.slg-modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(8, 13, 22, 0.78);
  display: grid;
  place-items: center;
  z-index: 610;
}
.slg-modal {
  width: min(580px, 94vw);
  background: linear-gradient(180deg, #241c15, #14110e);
  border: 2px solid #d4a84f;
  border-radius: 14px;
  color: #fef3c7;
  overflow: hidden;
  box-shadow: 0 24px 60px rgba(0, 0, 0, 0.72);
}
.slg-modal-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 13px 18px;
  background: linear-gradient(90deg, #3f2c19, #241b12);
  border-bottom: 1px solid rgba(212, 168, 79, 0.45);
}
.slg-modal-head h3 {
  margin: 0;
  font-size: 16px;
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
.slot-tabs {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
}
.slot-tab {
  padding: 8px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(212, 168, 79, 0.3);
  color: #cbd5e1;
  font-weight: 700;
  cursor: pointer;
}
.slot-tab.active {
  background: linear-gradient(180deg, #eab308, #b45309);
  color: #1c130a;
  border-color: #fef08a;
}
.panel-box {
  padding: 12px 14px;
  border-radius: 10px;
  background: rgba(0, 0, 0, 0.28);
  border: 1px solid rgba(212, 168, 79, 0.25);
}
.panel-box h4 {
  margin: 0 0 10px;
  font-size: 13.5px;
  color: #fcd34d;
}
.box-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
}
.box-head h4 {
  margin: 0;
}
.mini-fill {
  padding: 3px 9px;
  border-radius: 6px;
  border: 1px solid #7dd3fc;
  background: rgba(14, 165, 233, 0.2);
  color: #bae6fd;
  font-size: 11.5px;
  font-weight: 700;
  cursor: pointer;
}
.commander-row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}
.commander-row label {
  display: grid;
  gap: 5px;
  font-size: 12px;
  color: #cbd5e1;
}
.unit-grid {
  display: grid;
  gap: 8px;
}
.unit-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
}
.idle-hint {
  color: #94a3b8;
  font-size: 11.5px;
  margin-left: 4px;
}
.slg-input {
  background: #111827;
  color: #fef3c7;
  border: 1px solid rgba(212, 168, 79, 0.5);
  border-radius: 7px;
  padding: 6px 8px;
}
.slg-input.num {
  width: 110px;
  text-align: right;
}
.modal-foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding-top: 6px;
}
.total-tip {
  font-size: 13px;
  color: #cbd5e1;
}
.total-tip b {
  color: #fde047;
}
.gold-btn {
  background: linear-gradient(180deg, #eab308, #b45309);
  color: #1c130a;
  font-weight: 800;
  border: 1px solid #fef08a;
  border-radius: 9px;
  padding: 8px 16px;
  cursor: pointer;
}
</style>
