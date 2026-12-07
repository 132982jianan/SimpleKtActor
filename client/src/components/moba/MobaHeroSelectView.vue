<template>
  <div class="hero-select-page">
    <header class="select-header">
      <div class="team-badge" :class="moba.myTeam === 1 ? 'blue' : 'red'">
        {{ moba.myTeam === 1 ? '蓝方阵营' : '红方阵营' }} · 盲选英雄
      </div>
      <div class="countdown-box">
        <span class="cd-label">选人倒计时</span>
        <strong class="cd-num" :class="{ urgent: remainSec <= 5 }">{{ remainSec }}s</strong>
      </div>
      <div class="summoner-box">
        <span>召唤师技能：</span>
        <button class="sum-btn" :class="{ flash: summonerD === 1 }" @click="swapSummoners">
          D: {{ summonerD === 1 ? '闪现' : '治疗' }}
        </button>
        <button class="sum-btn" :class="{ flash: summonerF === 1 }" @click="swapSummoners">
          F: {{ summonerF === 1 ? '闪现' : '治疗' }}
        </button>
        <small>(点击互换)</small>
      </div>
    </header>

    <div class="select-body">
      <!-- 左侧：己方 5 席阵容 + 队内聊天 -->
      <aside class="allies-col">
        <h3>己方阵容（盲选隐藏敌方）</h3>
        <ul class="ally-list">
          <li
            v-for="ally in moba.selectAllies"
            :key="ally.seat ?? 0"
            class="ally-card"
            :class="{ me: ally.seat === moba.mySeat, locked: ally.locked }"
          >
            <span
              class="hero-dot"
              :style="{ background: ally.heroId ? getHeroDef(ally.heroId).primaryColor : '#334155' }"
            >
              {{ ally.heroId ? getHeroDef(ally.heroId).name.slice(0, 1) : '?' }}
            </span>
            <div class="ally-copy">
              <strong>
                {{ ally.nickname }}
                <small v-if="ally.isBot">[AI]</small>
                <small v-else-if="ally.seat === moba.mySeat" class="me-pill">我</small>
              </strong>
              <span>
                {{ roleLabel(ally.roleSlot) }} ·
                {{ ally.heroId ? getHeroDef(ally.heroId).name : '挑选英雄中…' }}
              </span>
            </div>
            <span class="lock-state">{{ ally.locked ? '已锁定' : '预选' }}</span>
          </li>
        </ul>

        <!-- 队内聊天（ChatTeam） -->
        <div class="team-chat">
          <div class="tc-title">队内沟通频道</div>
          <div class="tc-msgs">
            <div v-for="(msg, i) in moba.teamChats" :key="i" class="tc-line">
              <b>{{ msg.senderName }}：</b>{{ msg.content }}
            </div>
          </div>
          <div class="tc-input">
            <input
              v-model.trim="chatInput"
              class="input"
              placeholder="发队内消息..."
              @keyup.enter="sendTeamChat"
            />
            <button class="btn primary sm" @click="sendTeamChat">发</button>
          </div>
        </div>
      </aside>

      <!-- 中间：10 英雄网格 -->
      <section class="hero-pool">
        <div class="role-tabs">
          <button
            v-for="tab in roleTabs"
            :key="tab.slot"
            class="role-tab"
            :class="{ active: filterRole === tab.slot }"
            @click="filterRole = tab.slot"
          >
            {{ tab.label }}
          </button>
        </div>

        <div class="hero-grid">
          <button
            v-for="hero in filteredHeroes"
            :key="hero.heroId"
            class="hero-tile"
            :class="{
              selected: selectedHeroId === hero.heroId,
              taken: takenByOtherAlly(hero.heroId),
            }"
            :disabled="myLocked || takenByOtherAlly(hero.heroId)"
            @click="onSelectHero(hero.heroId)"
          >
            <div
              class="hero-crest"
              :style="{
                background: `radial-gradient(circle at 30% 25%, ${hero.accentColor}, ${hero.primaryColor})`,
              }"
            >
              <span>{{ hero.name.slice(0, 1) }}</span>
            </div>
            <strong>{{ hero.name }}</strong>
            <small>{{ hero.roleLabel }} · {{ hero.archetype }}</small>
          </button>
        </div>
      </section>

      <!-- 右侧：英雄详情与锁定按钮 -->
      <aside class="hero-detail" v-if="activeHero">
        <div class="detail-head">
          <div
            class="detail-avatar"
            :style="{
              background: `radial-gradient(circle at 30% 25%, ${activeHero.accentColor}, ${activeHero.primaryColor})`,
            }"
          >
            {{ activeHero.name.slice(0, 1) }}
          </div>
          <div>
            <h3>{{ activeHero.name }}</h3>
            <p>{{ activeHero.title }} · {{ activeHero.roleLabel }}</p>
          </div>
        </div>

        <div class="base-stats">
          <span>生命 {{ activeHero.baseHp }}</span>
          <span>攻击 {{ activeHero.baseAd }}</span>
          <span>法强 {{ activeHero.baseAp }}</span>
          <span>护甲 {{ activeHero.baseArmor }}</span>
          <span>射程 {{ (activeHero.attackRange / 1000).toFixed(1) }}m</span>
          <span>移速 {{ (activeHero.moveSpeed / 1000).toFixed(1) }}</span>
        </div>

        <ul class="skill-preview">
          <li v-for="sk in activeSkills" :key="sk.skillId">
            <div class="sk-head">
              <span class="sk-key">{{ sk.keyName }}</span>
              <strong>{{ sk.name }}</strong>
              <small>CD {{ (sk.cooldownMs / 1000).toFixed(0) }}s · 蓝 {{ sk.manaCost }}</small>
            </div>
            <p>{{ sk.desc }}</p>
          </li>
        </ul>

        <button
          class="btn success lock-btn"
          :disabled="myLocked || !selectedHeroId"
          @click="onLockIn"
        >
          {{ myLocked ? '已锁定 · 等待全员完成…' : `锁定 ${activeHero.name}` }}
        </button>
      </aside>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { proto } from '../../proto/game_proto'
import { getHeroDef, getHeroSkills, MOBA_HERO_LIST } from '../../moba/sim/MobaConfigData'
import { useMobaStore } from '../../stores/mobaStore'

const moba = useMobaStore()

const roleTabs = [
  { slot: 0, label: '全部英雄' },
  { slot: 1, label: '上单' },
  { slot: 2, label: '打野' },
  { slot: 3, label: '中单' },
  { slot: 4, label: '射手' },
  { slot: 5, label: '辅助' },
]

const filterRole = ref(0)
const selectedHeroId = ref(101)
const summonerD = ref(1) // 1=闪现
const summonerF = ref(2) // 2=治疗
const chatInput = ref('')
const nowMs = ref(Date.now())
let cdTimer: number | undefined

const mySeatInfo = computed(() => moba.selectAllies.find((s) => s.seat === moba.mySeat))
const myLocked = computed(() => Boolean(mySeatInfo.value?.locked))

const remainSec = computed(() => {
  const diff = moba.selectDeadlineMs - nowMs.value
  return Math.max(0, Math.ceil(diff / 1000))
})

const filteredHeroes = computed(() =>
  filterRole.value === 0
    ? MOBA_HERO_LIST
    : MOBA_HERO_LIST.filter((h) => h.roleSlot === filterRole.value),
)

const activeHero = computed(() => getHeroDef(selectedHeroId.value))
const activeSkills = computed(() => getHeroSkills(selectedHeroId.value))

function roleLabel(slot?: number | null): string {
  return ({ 1: '上单', 2: '打野', 3: '中单', 4: '射手', 5: '辅助' } as Record<number, string>)[Number(slot)] || '分路'
}

function takenByOtherAlly(heroId: number): boolean {
  return moba.selectAllies.some((a) => a.seat !== moba.mySeat && a.heroId === heroId)
}

function onSelectHero(heroId: number) {
  selectedHeroId.value = heroId
  moba.pickHero(heroId, false, summonerD.value, summonerF.value)
}

function swapSummoners() {
  if (myLocked.value) return
  const tmp = summonerD.value
  summonerD.value = summonerF.value
  summonerF.value = tmp
  moba.pickHero(selectedHeroId.value, false, summonerD.value, summonerF.value)
}

function onLockIn() {
  moba.pickHero(selectedHeroId.value, true, summonerD.value, summonerF.value)
}

function sendTeamChat() {
  if (!chatInput.value) return
  moba.sendMobaChat(proto.ChatChannel.ChatTeam, chatInput.value)
  chatInput.value = ''
}

onMounted(() => {
  if (mySeatInfo.value?.heroId) {
    selectedHeroId.value = Number(mySeatInfo.value.heroId)
  }
  cdTimer = window.setInterval(() => {
    nowMs.value = Date.now()
  }, 300)
})

onUnmounted(() => {
  window.clearInterval(cdTimer)
})
</script>

<style scoped>
.hero-select-page {
  min-height: 100vh;
  background: radial-gradient(circle at 50% 0%, #172a45 0%, #07101c 75%);
  color: #e2e8f0;
  padding: 16px 22px;
  display: grid;
  grid-template-rows: auto 1fr;
  gap: 16px;
}
.select-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  background: rgba(15, 23, 42, 0.85);
  border: 1px solid rgba(148, 163, 184, 0.28);
  border-radius: 12px;
  padding: 12px 18px;
}
.team-badge {
  padding: 6px 14px;
  border-radius: 999px;
  font-weight: 700;
  font-size: 14px;
}
.team-badge.blue {
  background: rgba(14, 165, 233, 0.22);
  color: #7dd3fc;
  border: 1px solid #38bdf8;
}
.team-badge.red {
  background: rgba(239, 68, 68, 0.22);
  color: #fca5a5;
  border: 1px solid #f87171;
}
.countdown-box {
  display: flex;
  align-items: center;
  gap: 10px;
}
.cd-label {
  font-size: 13px;
  color: #94a3b8;
}
.cd-num {
  font-size: 28px;
  color: #fbbf24;
  font-variant-numeric: tabular-nums;
}
.cd-num.urgent {
  color: #ef4444;
}
.summoner-box {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
}
.sum-btn {
  background: #1e293b;
  color: #e2e8f0;
  border: 1px solid #475569;
  border-radius: 6px;
  padding: 5px 10px;
  cursor: pointer;
  font-weight: 600;
}
.sum-btn.flash {
  border-color: #facc15;
  color: #fef08a;
}
.select-body {
  display: grid;
  grid-template-columns: 270px 1fr 310px;
  gap: 16px;
  min-height: 0;
}
.allies-col,
.hero-pool,
.hero-detail {
  background: rgba(15, 23, 42, 0.82);
  border: 1px solid rgba(148, 163, 184, 0.28);
  border-radius: 12px;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.allies-col h3 {
  margin: 0;
  font-size: 15px;
  color: #bae6fd;
}
.ally-list {
  list-style: none;
  padding: 0;
  margin: 0;
  display: grid;
  gap: 8px;
}
.ally-card {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border-radius: 8px;
  background: rgba(30, 41, 59, 0.72);
  border: 1px solid transparent;
}
.ally-card.me {
  border-color: #fbbf24;
}
.ally-card.locked {
  background: rgba(6, 78, 59, 0.35);
}
.hero-dot {
  width: 36px;
  height: 36px;
  border-radius: 8px;
  display: grid;
  place-items: center;
  font-weight: 700;
  color: #fff;
  flex-shrink: 0;
}
.ally-copy {
  flex: 1;
  min-width: 0;
  display: grid;
  font-size: 12px;
}
.ally-copy strong {
  font-size: 13px;
  color: #f8fafc;
}
.ally-copy span {
  color: #94a3b8;
}
.me-pill {
  background: #f59e0b;
  color: #111827;
  padding: 0 5px;
  border-radius: 4px;
  margin-left: 4px;
}
.lock-state {
  font-size: 11px;
  color: #34d399;
}
.team-chat {
  margin-top: auto;
  border-top: 1px solid rgba(148, 163, 184, 0.2);
  padding-top: 10px;
  display: grid;
  gap: 6px;
}
.tc-title {
  font-size: 12px;
  color: #93c5fd;
}
.tc-msgs {
  height: 110px;
  overflow-y: auto;
  font-size: 12px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.tc-line b {
  color: #38bdf8;
}
.tc-input {
  display: flex;
  gap: 6px;
}
.tc-input input {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  padding: 5px 8px;
}
.role-tabs {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.role-tab {
  background: #1e293b;
  color: #cbd5e1;
  border: 1px solid #334155;
  border-radius: 999px;
  padding: 6px 14px;
  font-size: 13px;
  cursor: pointer;
}
.role-tab.active {
  background: #2563eb;
  color: #fff;
  border-color: #60a5fa;
}
.hero-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(126px, 1fr));
  gap: 12px;
}
.hero-tile {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 14px 10px;
  border-radius: 10px;
  background: rgba(30, 41, 59, 0.78);
  border: 2px solid transparent;
  color: #f8fafc;
  cursor: pointer;
  transition: transform 0.14s, border-color 0.14s;
}
.hero-tile:hover:not(:disabled) {
  transform: translateY(-2px);
  border-color: #60a5fa;
}
.hero-tile.selected {
  border-color: #fbbf24;
  background: rgba(51, 65, 85, 0.95);
}
.hero-tile.taken {
  opacity: 0.42;
  cursor: not-allowed;
}
.hero-crest {
  width: 56px;
  height: 56px;
  border-radius: 14px;
  display: grid;
  place-items: center;
  font-size: 24px;
  font-weight: 800;
  color: #fff;
  box-shadow: 0 6px 14px rgba(0, 0, 0, 0.45);
}
.hero-tile small {
  color: #94a3b8;
  font-size: 11px;
}
.detail-head {
  display: flex;
  align-items: center;
  gap: 12px;
}
.detail-avatar {
  width: 54px;
  height: 54px;
  border-radius: 12px;
  display: grid;
  place-items: center;
  font-size: 24px;
  font-weight: 800;
  color: #fff;
}
.detail-head h3 {
  margin: 0;
  font-size: 19px;
  color: #fef3c7;
}
.detail-head p {
  margin: 4px 0 0;
  font-size: 12px;
  color: #94a3b8;
}
.base-stats {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 6px;
  font-size: 12px;
  background: rgba(15, 23, 42, 0.7);
  border-radius: 8px;
  padding: 8px;
  color: #cbd5e1;
}
.skill-preview {
  list-style: none;
  padding: 0;
  margin: 0;
  display: grid;
  gap: 8px;
  overflow-y: auto;
}
.skill-preview li {
  background: rgba(30, 41, 59, 0.7);
  border-radius: 8px;
  padding: 8px 10px;
}
.sk-head {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
}
.sk-key {
  width: 22px;
  height: 22px;
  border-radius: 4px;
  display: grid;
  place-items: center;
  background: #2563eb;
  color: #fff;
  font-weight: 700;
  font-size: 12px;
}
.sk-head small {
  margin-left: auto;
  color: #94a3b8;
  font-size: 11px;
}
.skill-preview p {
  margin: 4px 0 0;
  font-size: 12px;
  line-height: 1.45;
  color: #cbd5e1;
}
.lock-btn {
  margin-top: auto;
  width: 100%;
  padding: 12px;
  font-size: 15px;
  font-weight: 700;
}
@media (max-width: 1080px) {
  .select-body {
    grid-template-columns: 1fr;
  }
}
</style>
