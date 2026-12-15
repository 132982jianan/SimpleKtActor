<template>
  <div class="rank-panel">
    <div class="rank-top">
      <div class="switch-group">
        <button
          class="btn"
          :class="{ primary: store.rankType === proto.RankType.RankScore }"
          @click="store.requestRankList(proto.RankType.RankScore)"
        >
          积分排行榜
        </button>
        <button
          class="btn"
          :class="{ primary: store.rankType === proto.RankType.RankBeans }"
          @click="store.requestRankList(proto.RankType.RankBeans)"
        >
          豆子排行榜
        </button>
        <button
          class="btn"
          :class="{ primary: store.rankType === proto.RankType.RankSlgPower }"
          @click="store.requestRankList(proto.RankType.RankSlgPower)"
        >
          SLG战力榜
        </button>
        <button
          class="btn"
          :class="{ primary: store.rankType === proto.RankType.RankSlgKill }"
          @click="store.requestRankList(proto.RankType.RankSlgKill)"
        >
          SLG击杀榜
        </button>
        <button
          class="btn"
          :class="{ primary: store.rankType === proto.RankType.RankSlgKvkScore }"
          @click="store.requestRankList(proto.RankType.RankSlgKvkScore)"
        >
          跨服KvK榜
        </button>
      </div>
      <div class="my-rank">
        我的排名：<strong>{{ store.myRank > 0 ? `第 ${store.myRank} 名` : '未上榜' }}</strong> ·
        {{ metric }} {{ store.myRankScore }}
      </div>
      <button class="btn sm" @click="store.requestRankList(store.rankType)">刷新</button>
    </div>

    <table class="rank-table">
      <thead>
        <tr>
          <th>名次</th>
          <th>玩家</th>
          <th>{{ metric }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="e in store.rankEntries" :key="e.playerId || ''" :class="{ self: e.playerId === store.myPlayerId }">
          <td><strong class="rank-num" :class="rankMedalClass(e.rank)">#{{ e.rank }}</strong></td>
          <td>
            <span v-if="e.playerId === store.myPlayerId" class="self-prefix">(我)</span>{{ e.nickname }}
          </td>
          <td :class="{ beans: isBeans }">{{ String(e.score ?? 0) }}</td>
        </tr>
        <tr v-if="store.rankEntries.length === 0">
          <td colspan="3" class="empty">暂无排行数据</td>
        </tr>
      </tbody>
    </table>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { proto } from '../proto/game_proto'
import { useGameStore } from '../stores/gameStore'

const store = useGameStore()
const isBeans = computed(() => store.rankType === proto.RankType.RankBeans)
const metric = computed(() => {
  if (store.rankType === proto.RankType.RankBeans) return '豆子'
  if (store.rankType === proto.RankType.RankSlgPower) return 'SLG战力'
  if (store.rankType === proto.RankType.RankSlgKill) return '击杀数'
  if (store.rankType === proto.RankType.RankSlgKvkScore) return 'KvK积分'
  return '积分'
})

function rankMedalClass(rank?: number | null): string {
  if (rank === 1) return 'top1'
  if (rank === 2) return 'top2'
  if (rank === 3) return 'top3'
  return ''
}

</script>

<style scoped>
.rank-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 14px;
}
.switch-group {
  display: flex;
  gap: 8px;
}
.my-rank {
  font-size: 13px;
  color: #cbd5e1;
}
.rank-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}
th, td {
  padding: 10px 8px;
  text-align: left;
  border-bottom: 1px solid #334155;
}
th {
  color: #94a3b8;
}
tr.self {
  background: linear-gradient(90deg, rgba(242, 207, 115, 0.16), rgba(37, 99, 235, 0.14));
  box-shadow: inset 3px 0 0 #f4cf73;
}
.self-prefix {
  color: #f4d386;
  font-weight: 700;
  margin-right: 4px;
}
.rank-num {
  display: inline-block;
  min-width: 30px;
}
.rank-num.top1 { color: #ffd966; font-size: 15px; text-shadow: 0 0 8px rgba(255, 217, 102, 0.55); }
.rank-num.top2 { color: #e2e8f0; font-size: 14px; }
.rank-num.top3 { color: #e09f6d; font-size: 14px; }
.beans {
  color: #fbbf24;
  font-weight: 600;
}
.empty {
  text-align: center;
  color: #64748b;
  padding: 32px;
}
</style>
