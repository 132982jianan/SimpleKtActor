<template>
  <div v-if="data" class="settle-mask" role="dialog" aria-label="球球大作战结算">
    <div class="settle-card">
      <header class="settle-head" :class="rankTierClass">
        <div class="rank-medal">
          <span class="rank-num">#{{ data.myRank }}</span>
          <small>/ {{ data.totalPlayers }} 人</small>
        </div>
        <div class="head-copy">
          <small>{{ data.tierName || '球球大作战' }} · 局终结算</small>
          <h2>{{ rankHeadline }}</h2>
        </div>
      </header>

      <!-- 核心战绩四格 -->
      <div class="stats-grid">
        <div class="stat-box">
          <span>终局质量</span>
          <b>{{ data.finalMass ?? 0 }}</b>
        </div>
        <div class="stat-box">
          <span>最高质量</span>
          <b>{{ data.maxMass ?? 0 }}</b>
        </div>
        <div class="stat-box">
          <span>吞噬击杀</span>
          <b>{{ data.killCount ?? 0 }}</b>
        </div>
        <div class="stat-box">
          <span>吞食彩豆</span>
          <b>{{ data.foodCount ?? 0 }}</b>
        </div>
      </div>

      <!-- 奖励明细 -->
      <section class="reward-section">
        <h3>本局奖励</h3>
        <div class="reward-chips">
          <div class="reward-chip beans">
            <span class="chip-icon">🪙</span>
            <div>
              <small>欢乐豆</small>
              <b>+{{ String(data.rewardBeans ?? 0) }}</b>
            </div>
          </div>
          <div class="reward-chip score" :class="{ neg: (data.scoreDelta ?? 0) < 0 }">
            <span class="chip-icon">🏆</span>
            <div>
              <small>竞技积分</small>
              <b>{{ (data.scoreDelta ?? 0) >= 0 ? `+${data.scoreDelta ?? 0}` : String(data.scoreDelta) }}</b>
            </div>
          </div>
          <div
            v-if="rewardItemMeta && Number(data.rewardItemCount ?? 0) > 0"
            class="reward-chip item"
            :style="{ borderColor: qualityColor(rewardItemMeta.quality) }"
          >
            <span class="chip-icon">{{ itemEmoji(rewardItemMeta.iconKey) }}</span>
            <div>
              <small :style="{ color: qualityColor(rewardItemMeta.quality) }">{{ rewardItemMeta.name }}</small>
              <b>×{{ String(data.rewardItemCount) }}</b>
            </div>
          </div>
        </div>
        <p v-if="data.freeRewardLimitReached" class="limit-note">
          今日新手免费场领奖次数已达上限，赏金进阶场与巅峰王座场奖励不限次。
        </p>
      </section>

      <!-- 终局前 10 榜 -->
      <section v-if="(data.finalTopRanks?.length ?? 0) > 0" class="top-section">
        <h3>本局 Top 10 榜单</h3>
        <div class="top-list">
          <div
            v-for="entry in data.finalTopRanks"
            :key="`${entry.rank}-${entry.playerId}`"
            class="top-row"
            :class="{ me: String(entry.playerId) === myId }"
          >
            <span class="col-rank">#{{ entry.rank }}</span>
            <span class="col-name">
              {{ entry.nickname }}
              <em v-if="entry.isBot" class="bot-tag">AI</em>
              <em v-else-if="String(entry.playerId) === myId" class="me-tag">我</em>
            </span>
            <span class="col-kill">{{ entry.killCount ?? 0 }} 杀</span>
            <span class="col-mass">{{ entry.totalMass ?? 0 }}</span>
          </div>
        </div>
      </section>

      <footer class="settle-actions">
        <button class="btn primary" @click="playAgain">再来一局</button>
        <button class="btn" @click="ballStore.exitToLobby()">返回大厅</button>
      </footer>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { getItemMeta, itemEmoji, qualityColor } from '../../config/itemCatalog'
import { useGameStore } from '../../stores/gameStore'
import { useBallStore } from '../../stores/ballStore'

const gameStore = useGameStore()
const ballStore = useBallStore()

const data = computed(() => ballStore.gameOverData)
const myId = computed(() => ballStore.myPlayerId || gameStore.myPlayerId)

const rewardItemMeta = computed(() => {
  const id = data.value?.rewardItemId ?? 0
  return id > 0 ? getItemMeta(id) : null
})

const rankTierClass = computed(() => {
  const rank = data.value?.myRank ?? 99
  if (rank === 1) return 'gold'
  if (rank <= 3) return 'silver'
  if (rank <= 10) return 'top10'
  return 'normal'
})

const rankHeadline = computed(() => {
  const rank = data.value?.myRank ?? 99
  if (rank === 1) return '吞噬之王 · 夺冠成功！'
  if (rank <= 3) return `登上领奖台 · 第 ${rank} 名！`
  if (rank <= 10) return `进入十强 · 第 ${rank} 名`
  return '再接再厉 · 期待逆袭'
})

function playAgain() {
  const lastTierId = data.value?.tierId || ballStore.tierId || 1
  ballStore.exitToLobby()
  ballStore.requestTierList()
  ballStore.startMatch(lastTierId, false)
}
</script>

<style scoped>
.settle-mask {
  position: fixed;
  inset: 0;
  z-index: 60;
  background: rgba(2, 6, 23, 0.82);
  backdrop-filter: blur(8px);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
}
.settle-card {
  width: min(560px, 96vw);
  max-height: 92vh;
  overflow-y: auto;
  border-radius: 16px;
  background: linear-gradient(165deg, #0f172a, #111c36);
  border: 1px solid rgba(56, 189, 248, 0.45);
  box-shadow: 0 24px 60px rgba(0, 0, 0, 0.7);
  padding: 20px;
  display: grid;
  gap: 16px;
  color: #f1f5f9;
}
.settle-head {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 14px 16px;
  border-radius: 12px;
  background: linear-gradient(90deg, rgba(14, 116, 144, 0.35), rgba(30, 41, 59, 0.6));
  border: 1px solid rgba(56, 189, 248, 0.4);
}
.settle-head.gold {
  background: linear-gradient(90deg, rgba(202, 138, 4, 0.42), rgba(120, 53, 15, 0.4));
  border-color: #f59e0b;
}
.settle-head.silver {
  background: linear-gradient(90deg, rgba(124, 58, 237, 0.4), rgba(30, 58, 138, 0.45));
  border-color: #a78bfa;
}
.rank-medal {
  display: flex;
  align-items: baseline;
  gap: 2px;
  padding: 8px 14px;
  border-radius: 10px;
  background: rgba(2, 6, 23, 0.6);
  border: 1px solid rgba(255, 255, 255, 0.16);
}
.rank-num {
  font: 700 32px Georgia, serif;
  color: #fde047;
}
.rank-medal small {
  font-size: 12px;
  color: #94a3b8;
}
.head-copy small {
  font-size: 12px;
  color: #93c5fd;
}
.head-copy h2 {
  margin: 4px 0 0;
  font-size: 20px;
}
.stats-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}
.stat-box {
  background: rgba(15, 23, 42, 0.8);
  border: 1px solid rgba(148, 163, 184, 0.22);
  border-radius: 10px;
  padding: 10px 8px;
  text-align: center;
  display: grid;
  gap: 4px;
}
.stat-box span {
  font-size: 11px;
  color: #94a3b8;
}
.stat-box b {
  font-size: 20px;
  color: #38bdf8;
  font-family: Georgia, serif;
}
.reward-section h3,
.top-section h3 {
  margin: 0 0 8px;
  font-size: 13px;
  color: #94a3b8;
  letter-spacing: 0.08em;
}
.reward-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
.reward-chip {
  flex: 1 1 130px;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 10px;
  background: rgba(15, 23, 42, 0.85);
  border: 1px solid rgba(148, 163, 184, 0.3);
}
.reward-chip.beans {
  border-color: rgba(250, 204, 21, 0.5);
}
.reward-chip.score {
  border-color: rgba(56, 189, 248, 0.45);
}
.reward-chip.score.neg b {
  color: #f87171;
}
.chip-icon {
  font-size: 22px;
}
.reward-chip small {
  display: block;
  font-size: 11px;
  color: #94a3b8;
}
.reward-chip b {
  font-size: 18px;
  color: #fde047;
}
.limit-note {
  margin: 8px 0 0;
  font-size: 12px;
  color: #fbbf24;
}
.top-list {
  display: grid;
  gap: 4px;
  max-height: 200px;
  overflow-y: auto;
  padding-right: 4px;
}
.top-row {
  display: grid;
  grid-template-columns: 42px 1fr 56px 64px;
  align-items: center;
  gap: 6px;
  padding: 6px 10px;
  border-radius: 8px;
  background: rgba(15, 23, 42, 0.65);
  font-size: 13px;
}
.top-row.me {
  background: rgba(14, 116, 144, 0.38);
  border: 1px solid rgba(56, 189, 248, 0.55);
}
.col-rank {
  font-weight: 700;
  color: #fde047;
}
.col-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.bot-tag,
.me-tag {
  font-style: normal;
  font-size: 10px;
  padding: 1px 5px;
  border-radius: 4px;
  margin-left: 5px;
}
.bot-tag {
  background: rgba(148, 163, 184, 0.2);
  color: #94a3b8;
}
.me-tag {
  background: rgba(56, 189, 248, 0.25);
  color: #7dd3fc;
}
.col-kill {
  text-align: right;
  color: #fda4af;
  font-size: 12px;
}
.col-mass {
  text-align: right;
  font-weight: 700;
  color: #38bdf8;
  font-variant-numeric: tabular-nums;
}
.settle-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding-top: 4px;
}
</style>
