<template>
  <div class="slg-modal-mask" @click.self="emit('close')">
    <div class="slg-modal">
      <header class="slg-modal-head">
        <h3>🛡 统帅殿堂</h3>
        <div class="head-right">
          <button class="switch-formation-btn" @click="emit('open-formation')">📋 预设编队</button>
          <button class="close-btn" @click="emit('close')">✕</button>
        </div>
      </header>

      <div class="commander-layout">
        <!-- 左侧：统帅列表（点击切换当前查看的单个统帅） -->
        <aside class="roster-rail">
          <div class="rail-title">已招募统帅 ({{ heroList.length }})</div>
          <button
            v-for="h in heroList"
            :key="h.heroId"
            class="roster-item"
            :class="{ active: selectedHeroId === h.heroId, busy: Number(h.deployedTroopId) > 0 }"
            @click="selectedHeroId = h.heroId"
          >
            <span class="roster-avatar">{{ meta(h.heroId).icon }}</span>
            <div class="roster-info">
              <strong>{{ meta(h.heroId).shortName }}</strong>
              <small>Lv.{{ h.level }} · {{ meta(h.heroId).specialty }}</small>
            </div>
            <span v-if="Number(h.deployedTroopId) > 0" class="busy-dot" title="出征中">⚔</span>
          </button>
        </aside>

        <!-- 右侧：单个统帅专属详情与独立养成操作区 -->
        <main v-if="activeHero" class="detail-stage">
          <div class="detail-hero-banner">
            <div class="hero-crest-big">{{ meta(activeHero.heroId).icon }}</div>
            <div class="hero-headline">
              <div class="name-line">
                <h2>{{ meta(activeHero.heroId).name }}</h2>
                <span class="spec-pill">{{ meta(activeHero.heroId).specialty }}</span>
                <span v-if="Number(activeHero.deployedTroopId) > 0" class="status-pill busy">出征中</span>
                <span v-else class="status-pill idle">城内待命</span>
              </div>
              <div class="stars-line">
                <span v-for="i in 5" :key="i" class="star" :class="{ lit: i <= Number(activeHero.star || 1) }">★</span>
                <span class="lv-chip">Lv.{{ activeHero.level }}</span>
              </div>
              <div class="exp-bar-wrap">
                <div class="exp-bar-track">
                  <div class="exp-bar-fill" :style="{ width: `${expPct}%` }" />
                </div>
                <small>经验值：{{ Number(activeHero.exp || 0).toLocaleString() }} / {{ nextExpNeed.toLocaleString() }}</small>
              </div>
            </div>
          </div>

          <div class="stat-strip">
            <div class="stat-box">
              <span>带兵容量上限</span>
              <strong>{{ Number(activeHero.leadCapacity || 0).toLocaleString() }}</strong>
            </div>
            <div class="stat-box">
              <span>专精兵种</span>
              <strong>{{ meta(activeHero.heroId).unitType }}</strong>
            </div>
            <div class="stat-box">
              <span>当前星级</span>
              <strong>{{ Number(activeHero.star || 1) }} 星</strong>
            </div>
          </div>

          <section class="skill-section">
            <h4>统帅技能</h4>
            <div class="skill-cards">
              <article class="skill-card">
                <div class="skill-head">
                  <span class="skill-tag active">主动怒气技</span>
                  <strong>{{ meta(activeHero.heroId).activeTitle }}</strong>
                  <span class="skill-lv">Lv.{{ activeSkillLv }}</span>
                </div>
                <p>{{ meta(activeHero.heroId).activeDesc }}</p>
              </article>

              <article class="skill-card">
                <div class="skill-head">
                  <span class="skill-tag passive">被动光环技</span>
                  <strong>{{ meta(activeHero.heroId).passiveTitle }}</strong>
                  <span class="skill-lv">Lv.{{ passiveSkillLv }}</span>
                </div>
                <p>{{ meta(activeHero.heroId).passiveDesc }}</p>
              </article>
            </div>
          </section>

          <footer class="upgrade-bar">
            <button class="rok-btn gold" @click="slg.upgradeHero(activeHero.heroId, 1, 1)">
              📘 经验升级
            </button>
            <button class="rok-btn blue" @click="slg.upgradeHero(activeHero.heroId, 2, 1)">
              ⭐ 升星突破
            </button>
            <button class="rok-btn emerald" @click="slg.upgradeHero(activeHero.heroId, 3, 1)">
              ✨ 技能强化
            </button>
          </footer>
        </main>

        <main v-else class="detail-empty">
          暂无已招募统帅
        </main>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useSlgStore } from '../../stores/slgStore'

const emit = defineEmits<{ close: []; 'open-formation': [] }>()
const slg = useSlgStore()

interface CommanderMeta {
  name: string
  shortName: string
  icon: string
  specialty: string
  unitType: string
  activeTitle: string
  activeDesc: string
  passiveTitle: string
  passiveDesc: string
}

const commanderMetaMap: Record<number, CommanderMeta> = {
  1001: {
    name: '圣盾骑士·亚瑟',
    shortName: '亚瑟',
    icon: '🛡',
    specialty: '步兵坦克',
    unitType: '步兵',
    activeTitle: '圣光庇护',
    activeDesc: '展开高额护盾吸收伤害，并向近战攻击者反弹神圣反伤。',
    passiveTitle: '铁壁方阵',
    passiveDesc: '率领步兵时常驻全伤害减免，稳固前排阵线。',
  },
  1002: {
    name: '烈焰魔导·伊格尼斯',
    shortName: '伊格尼斯',
    icon: '🔥',
    specialty: '法师 AoE',
    unitType: '法师',
    activeTitle: '天火流星',
    activeDesc: '对扇形区域多个敌方部队倾泻烈焰，并附加持续灼烧 DOT。',
    passiveTitle: '法力涌动',
    passiveDesc: '提升法术暴击与怒气回复效率，加速主动技能循环。',
  },
  1003: {
    name: '疾风枪骑·兰斯洛特',
    shortName: '兰斯洛特',
    icon: '🐴',
    specialty: '骑兵突袭',
    unitType: '骑兵',
    activeTitle: '破甲冲锋',
    activeDesc: '高速突袭敌阵造成高额单体爆发，附带破甲与连击伤害。',
    passiveTitle: '疾风铁骑',
    passiveDesc: '大幅提升骑兵大地图行军移速与野外绕后截杀能力。',
  },
  1004: {
    name: '精灵神射·希尔薇',
    shortName: '希尔薇',
    icon: '🏹',
    specialty: '弓手狙击',
    unitType: '弓兵',
    activeTitle: '银月箭雨',
    activeDesc: '远程精准齐射目标并施加沉默，压制敌方统帅大招释放。',
    passiveTitle: '鹰眼狙杀',
    passiveDesc: '提升远程弓兵攻击力与暴击伤害，擅长放风筝拉扯。',
  },
  1005: {
    name: '自然德鲁伊·奥利安',
    shortName: '奥利安',
    icon: '🌿',
    specialty: '治疗采集',
    unitType: '全兵种',
    activeTitle: '圣林愈合',
    activeDesc: '持续恢复轻伤兵力并净化友军身上的负面减益效果。',
    passiveTitle: '丰饶祝福',
    passiveDesc: '提高野外资源采集速度与部队负载上限。',
  },
  1006: {
    name: '狂怒战斧·索尔格',
    shortName: '索尔格',
    icon: '🪓',
    specialty: '狂战收割',
    unitType: '步兵',
    activeTitle: '裂地斩杀',
    activeDesc: '对低血量敌军造成无视防御的真实斩杀伤害。',
    passiveTitle: '血怒狂潮',
    passiveDesc: '兵力越低攻击越猛，绝境反打能力极强。',
  },
  1007: {
    name: '冰霜女巫·芙蕾雅',
    shortName: '芙蕾雅',
    icon: '❄',
    specialty: '控场驱散',
    unitType: '法师',
    activeTitle: '永冬寒潮',
    activeDesc: '范围冻结减速并短暂眩晕敌军，打断敌方进攻节奏。',
    passiveTitle: '霜冻破魔',
    passiveDesc: '削弱目标护盾与抗性，配合法系集火输出。',
  },
  1008: {
    name: '狮心统帅·理查德',
    shortName: '理查德',
    icon: '👑',
    specialty: '全兵种集结',
    unitType: '全兵种',
    activeTitle: '帝国战吼',
    activeDesc: '鼓舞友军全属性并额外回复怒气，团战核心引擎。',
    passiveTitle: '王者统御',
    passiveDesc: '担任联盟集结主将时，大幅提升集结部队容量与攻防。',
  },
}

const heroList = computed(() =>
  (slg.citySnapshot?.heroes ?? []).map(h => ({
    ...h,
    heroId: Number(h.heroId || 0),
  })),
)

const selectedHeroId = ref<number>(1001)

watch(
  heroList,
  list => {
    if (list.length && !list.some(h => h.heroId === selectedHeroId.value)) {
      selectedHeroId.value = list[0].heroId
    }
  },
  { immediate: true },
)

const activeHero = computed(() => heroList.value.find(h => h.heroId === selectedHeroId.value) ?? heroList.value[0] ?? null)

const nextExpNeed = computed(() => {
  const lv = Number(activeHero.value?.level ?? 1)
  return lv * 500
})

const expPct = computed(() => {
  const exp = Number(activeHero.value?.exp ?? 0)
  return Math.min(100, Math.round((exp / Math.max(1, nextExpNeed.value)) * 100))
})

const activeSkillLv = computed(() => Number(activeHero.value?.activeSkillLv ?? 1))

const passiveSkillLv = computed(() => Number(activeHero.value?.passiveSkillLv ?? 1))

function meta(heroId: number): CommanderMeta {
  return (
    commanderMetaMap[heroId] ?? {
      name: `统帅#${heroId}`,
      shortName: `统帅#${heroId}`,
      icon: '⚔',
      specialty: '通用',
      unitType: '全兵种',
      activeTitle: '怒气战技',
      activeDesc: '蓄满怒气后释放强力统帅战技。',
      passiveTitle: '统帅光环',
      passiveDesc: '为所率军团提供常驻属性加成。',
    }
  )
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
.slg-modal {
  width: min(820px, 95vw);
  max-height: 86vh;
  display: flex;
  flex-direction: column;
  background: linear-gradient(180deg, #251d16, #14110e);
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
.head-right {
  display: flex;
  align-items: center;
  gap: 10px;
}
.switch-formation-btn {
  padding: 5px 12px;
  border-radius: 999px;
  border: 1px solid #7dd3fc;
  background: linear-gradient(180deg, #0284c7, #0369a1);
  color: #ffffff;
  font-size: 12px;
  font-weight: 700;
  cursor: pointer;
}
.close-btn {
  background: none;
  border: none;
  color: #fcd34d;
  font-size: 18px;
  cursor: pointer;
}
.commander-layout {
  display: grid;
  grid-template-columns: 210px 1fr;
  min-height: 430px;
  overflow: hidden;
}
.roster-rail {
  background: rgba(0, 0, 0, 0.34);
  border-right: 1px solid rgba(212, 168, 79, 0.28);
  padding: 12px 10px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 7px;
}
.rail-title {
  font-size: 12px;
  font-weight: 700;
  color: #cbd5e1;
  padding: 0 4px 4px;
}
.roster-item {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 8px 9px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid transparent;
  color: #f8fafc;
  text-align: left;
  cursor: pointer;
  transition: background 0.14s ease, border-color 0.14s ease;
}
.roster-item:hover {
  background: rgba(255, 255, 255, 0.08);
}
.roster-item.active {
  background: linear-gradient(90deg, rgba(217, 159, 44, 0.28), rgba(217, 159, 44, 0.08));
  border-color: #f59e0b;
}
.roster-avatar {
  width: 36px;
  height: 36px;
  border-radius: 50%;
  background: radial-gradient(circle at 35% 30%, #3b82f6, #1e3a8a);
  border: 2px solid #e6be6a;
  display: grid;
  place-items: center;
  font-size: 18px;
  flex-shrink: 0;
}
.roster-info strong {
  display: block;
  font-size: 13px;
}
.roster-info small {
  display: block;
  font-size: 11px;
  color: #cbd5e1;
  margin-top: 2px;
}
.busy-dot {
  margin-left: auto;
  font-size: 12px;
  color: #38bdf8;
}
.detail-stage {
  padding: 18px 20px;
  display: flex;
  flex-direction: column;
  gap: 16px;
  overflow-y: auto;
}
.detail-hero-banner {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 14px 16px;
  border-radius: 12px;
  background: linear-gradient(135deg, rgba(212, 168, 79, 0.18), rgba(15, 23, 42, 0.45));
  border: 1px solid rgba(212, 168, 79, 0.42);
}
.hero-crest-big {
  width: 74px;
  height: 74px;
  border-radius: 50%;
  background: radial-gradient(circle at 32% 28%, #60a5fa, #1d4ed8 65%, #172554);
  border: 3.5px solid #f0cb75;
  box-shadow: 0 8px 20px rgba(0, 0, 0, 0.45);
  display: grid;
  place-items: center;
  font-size: 36px;
  flex-shrink: 0;
}
.hero-headline {
  flex: 1;
}
.name-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.name-line h2 {
  margin: 0;
  font-size: 19px;
}
.spec-pill {
  padding: 2px 9px;
  border-radius: 999px;
  background: rgba(251, 191, 36, 0.2);
  border: 1px solid rgba(251, 191, 36, 0.55);
  color: #fde68a;
  font-size: 11px;
  font-weight: 700;
}
.status-pill {
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 700;
}
.status-pill.idle {
  background: rgba(16, 185, 129, 0.2);
  color: #86efac;
  border: 1px solid rgba(52, 211, 153, 0.5);
}
.status-pill.busy {
  background: rgba(14, 165, 233, 0.25);
  color: #7dd3fc;
  border: 1px solid rgba(56, 189, 248, 0.6);
}
.stars-line {
  display: flex;
  align-items: center;
  gap: 3px;
  margin: 6px 0;
}
.star {
  font-size: 16px;
  color: rgba(255, 255, 255, 0.2);
}
.star.lit {
  color: #fbbf24;
  text-shadow: 0 0 8px rgba(251, 191, 36, 0.6);
}
.lv-chip {
  margin-left: 8px;
  padding: 1px 8px;
  border-radius: 6px;
  background: rgba(15, 23, 42, 0.65);
  border: 1px solid rgba(255, 255, 255, 0.2);
  font-size: 12px;
  font-weight: 800;
  color: #f8fafc;
}
.exp-bar-wrap small {
  display: block;
  margin-top: 4px;
  font-size: 11.5px;
  color: #cbd5e1;
}
.exp-bar-track {
  height: 7px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.7);
  overflow: hidden;
}
.exp-bar-fill {
  height: 100%;
  background: linear-gradient(90deg, #38bdf8, #4ade80);
  transition: width 0.2s ease;
}
.stat-strip {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
}
.stat-box {
  padding: 10px 12px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(212, 168, 79, 0.25);
}
.stat-box span {
  display: block;
  font-size: 11.5px;
  color: #94a3b8;
}
.stat-box strong {
  display: block;
  margin-top: 3px;
  font-size: 16px;
  color: #fde68a;
}
.skill-section h4 {
  margin: 0 0 8px;
  font-size: 13.5px;
  color: #fcd34d;
}
.skill-cards {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}
.skill-card {
  padding: 11px 12px;
  border-radius: 10px;
  background: rgba(0, 0, 0, 0.28);
  border: 1px solid rgba(255, 255, 255, 0.1);
}
.skill-head {
  display: flex;
  align-items: center;
  gap: 7px;
  margin-bottom: 6px;
  font-size: 13px;
}
.skill-tag {
  padding: 1px 6px;
  border-radius: 4px;
  font-size: 10px;
  font-weight: 800;
}
.skill-tag.active {
  background: #b91c1c;
  color: #ffffff;
}
.skill-tag.passive {
  background: #0369a1;
  color: #ffffff;
}
.skill-lv {
  margin-left: auto;
  font-size: 11.5px;
  color: #fde047;
  font-weight: 700;
}
.skill-card p {
  margin: 0;
  font-size: 12px;
  line-height: 1.5;
  color: #cbd5e1;
}
.upgrade-bar {
  margin-top: auto;
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
  padding-top: 8px;
  border-top: 1px solid rgba(212, 168, 79, 0.28);
}
.rok-btn {
  padding: 10px 12px;
  border-radius: 10px;
  border: 1.5px solid rgba(255, 255, 255, 0.28);
  font-size: 13.5px;
  font-weight: 800;
  cursor: pointer;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.35);
}
.rok-btn.gold {
  background: linear-gradient(180deg, #f59e0b, #b45309);
  color: #1c130a;
  border-color: #fef08a;
}
.rok-btn.blue {
  background: linear-gradient(180deg, #0ea5e9, #0369a1);
  color: #ffffff;
  border-color: #bae6fd;
}
.rok-btn.emerald {
  background: linear-gradient(180deg, #10b981, #047857);
  color: #ffffff;
  border-color: #a7f3d0;
}
.detail-empty {
  display: grid;
  place-items: center;
  color: #94a3b8;
}
</style>
