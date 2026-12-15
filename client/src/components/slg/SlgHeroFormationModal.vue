<template>
  <div class="slg-modal-mask" @click.self="emit('close')">
    <div class="slg-modal wide">
      <header class="slg-modal-head">
        <h3>⚔ 英雄殿堂与预设编队</h3>
        <button class="close-btn" @click="emit('close')">✕</button>
      </header>

      <div class="modal-body">
        <div class="hero-grid">
          <article v-for="h in heroList" :key="h.heroId" class="hero-card" :class="{ busy: Number(h.deployedTroopId) > 0 }">
            <div class="hero-top">
              <span class="hero-badge">{{ meta(h.heroId).icon }}</span>
              <div>
                <strong>{{ meta(h.heroId).name }}</strong>
                <small>{{ meta(h.heroId).specialty }} · Lv.{{ h.level }} · {{ '★'.repeat(Number(h.star || 1)) }}</small>
              </div>
              <span v-if="Number(h.deployedTroopId) > 0" class="tag-busy">出征中</span>
            </div>
            <p class="hero-skill">主动：{{ meta(h.heroId).active }} ｜ 被动：{{ meta(h.heroId).passive }}</p>
            <div class="hero-meta">
              <span>带兵上限：<b>{{ h.leadCapacity }}</b></span>
              <span>经验：{{ h.exp }}</span>
            </div>
            <div class="hero-actions">
              <button class="gold-btn sm" @click="slg.upgradeHero(h.heroId, 1, 1)">经验升级</button>
              <button class="btn-outline sm" @click="slg.upgradeHero(h.heroId, 2, 1)">升星突破</button>
              <button class="btn-outline sm" @click="slg.upgradeHero(h.heroId, 3, 1)">技能强化</button>
            </div>
          </article>
        </div>

        <section class="formation-box">
          <h4>预设出征编队（大地图出征一键套用）</h4>
          <div class="form-row">
            <label>编队槽位</label>
            <select v-model.number="slotIndex" class="slg-input">
              <option :value="1">预设编队 1</option>
              <option :value="2">预设编队 2</option>
            </select>
            <label>主将</label>
            <select v-model.number="leadHeroId" class="slg-input">
              <option v-for="h in heroList" :key="h.heroId" :value="h.heroId">{{ meta(h.heroId).name }} (Lv.{{ h.level }})</option>
            </select>
            <label>副将</label>
            <select v-model.number="viceHeroId" class="slg-input">
              <option :value="0">无副将</option>
              <option v-for="h in heroList" :key="h.heroId" :value="h.heroId">{{ meta(h.heroId).name }}</option>
            </select>
            <button class="gold-btn" @click="savePreset">保存预设</button>
          </div>
        </section>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useSlgStore } from '../../stores/slgStore'

const emit = defineEmits<{ close: [] }>()
const slg = useSlgStore()

const heroMetaMap: Record<number, { name: string; icon: string; specialty: string; active: string; passive: string }> = {
  1001: { name: '圣盾骑士·亚瑟', icon: '🛡', specialty: '步兵坦克', active: '圣光护盾+反伤', passive: '铁壁减伤' },
  1002: { name: '烈焰魔导·伊格尼斯', icon: '🔥', specialty: '法师AoE', active: '天火流星+灼烧DOT', passive: '法力涌动' },
  1003: { name: '疾风枪骑·兰斯洛特', icon: '🐴', specialty: '骑兵突袭', active: '破甲冲锋+连击', passive: '疾风加速' },
  1004: { name: '精灵神射·希尔薇', icon: '🏹', specialty: '弓手狙击', active: '银月箭雨+沉默', passive: '鹰眼暴击' },
  1005: { name: '自然德鲁伊·奥利安', icon: '🌿', specialty: '治疗采集', active: '圣林愈合+净化', passive: '丰饶祝福' },
  1006: { name: '狂怒战斧·索尔格', icon: '🪓', specialty: '狂战收割', active: '斩杀真伤', passive: '残血狂怒' },
  1007: { name: '冰霜女巫·芙蕾雅', icon: '❄', specialty: '控场驱散', active: '永冬寒潮+眩晕', passive: '霜冻破魔' },
  1008: { name: '狮心统帅·理查德', icon: '👑', specialty: '全兵种集结', active: '帝国战吼+回怒', passive: '王者统御' },
}

const heroList = computed(() =>
  (slg.citySnapshot?.heroes ?? []).map(h => ({
    ...h,
    heroId: Number(h.heroId || 0),
  })),
)

const slotIndex = ref(1)
const leadHeroId = ref(1001)
const viceHeroId = ref(1002)

function meta(heroId: number) {
  return heroMetaMap[heroId] ?? { name: `英雄#${heroId}`, icon: '⚔', specialty: '通用', active: '怒气技', passive: '被动技' }
}

function savePreset() {
  const heroIds = [leadHeroId.value]
  if (viceHeroId.value && viceHeroId.value !== leadHeroId.value) {
    heroIds.push(viceHeroId.value)
  }
  const idle = slg.citySnapshot?.idleTroops ?? {}
  const units: Record<number, number> = {}
  for (const [k, v] of Object.entries(idle)) {
    const cnt = Math.min(Number(v || 0), 1000)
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
  z-index: 600;
}
.slg-modal.wide {
  width: min(820px, 95vw);
  max-height: 86vh;
  display: flex;
  flex-direction: column;
  background: linear-gradient(180deg, #231c15, #14110e);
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
  overflow-y: auto;
}
.hero-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(340px, 1fr));
  gap: 10px;
}
.hero-card {
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(197, 155, 71, 0.35);
  border-radius: 10px;
  padding: 11px 12px;
}
.hero-card.busy {
  border-color: rgba(56, 189, 248, 0.65);
}
.hero-top {
  display: flex;
  align-items: center;
  gap: 10px;
}
.hero-badge {
  width: 38px;
  height: 38px;
  border-radius: 50%;
  background: rgba(217, 179, 98, 0.2);
  border: 1px solid #d97706;
  display: grid;
  place-items: center;
  font-size: 18px;
}
.hero-top small {
  display: block;
  color: #cbd5e1;
  font-size: 12px;
}
.tag-busy {
  margin-left: auto;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  background: #0284c7;
  color: #fff;
}
.hero-skill {
  margin: 7px 0;
  font-size: 12px;
  color: #fde68a;
}
.hero-meta {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: #94a3b8;
  margin-bottom: 8px;
}
.hero-actions {
  display: flex;
  gap: 6px;
}
.formation-box {
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px solid rgba(197, 155, 71, 0.35);
}
.formation-box h4 {
  margin: 0 0 8px;
  font-size: 14px;
  color: #fcd34d;
}
.form-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  font-size: 13px;
}
.slg-input {
  background: #111827;
  color: #fef3c7;
  border: 1px solid rgba(197, 155, 71, 0.5);
  border-radius: 6px;
  padding: 6px 8px;
}
.gold-btn {
  background: linear-gradient(180deg, #eab308, #b45309);
  color: #1c130a;
  font-weight: 700;
  border: 1px solid #fef08a;
  border-radius: 7px;
  padding: 6px 12px;
  cursor: pointer;
}
.gold-btn.sm, .btn-outline.sm {
  padding: 4px 9px;
  font-size: 12px;
}
.btn-outline {
  background: rgba(56, 189, 248, 0.14);
  border: 1px solid rgba(56, 189, 248, 0.45);
  color: #bae6fd;
  border-radius: 7px;
  cursor: pointer;
}
</style>
