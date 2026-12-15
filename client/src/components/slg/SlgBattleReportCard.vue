<template>
  <div v-if="report" class="slg-report">
    <header class="report-banner" :class="{ win: report.attackerWon }">
      <div>
        <strong>⚔ {{ report.battleKind }} 战报</strong>
        <small>坐标 ({{ report.centerX }}, {{ report.centerY }}) · 历时 {{ report.rounds }} 秒</small>
      </div>
      <span class="outcome-pill">{{ report.attackerWon ? '攻方胜利' : '守方胜利' }}</span>
    </header>

    <div class="sides-grid">
      <div class="side-col">
        <h4>攻方军团</h4>
        <div v-for="u in attackers" :key="u.entityId" class="unit-card atk">
          <div class="unit-head">
            <strong>{{ u.ownerName }}</strong>
            <span>兵力 {{ u.remainTroops }} / {{ u.initTroops }}</span>
          </div>
          <div class="bar"><i :style="{ width: pct(u.remainTroops, u.initTroops) }"></i></div>
          <div class="stats">
            <span>击杀 <b>{{ u.kills }}</b></span>
            <span>轻伤 {{ u.lightWounded }}</span>
            <span>重伤 {{ u.heavyWounded }}</span>
            <span>阵亡 {{ u.deadTroops }}</span>
            <span>技能 {{ u.skillCasts }}次</span>
          </div>
        </div>
      </div>
      <div class="side-col">
        <h4>守方军团</h4>
        <div v-for="u in defenders" :key="u.entityId" class="unit-card def">
          <div class="unit-head">
            <strong>{{ u.ownerName }}</strong>
            <span>兵力 {{ u.remainTroops }} / {{ u.initTroops }}</span>
          </div>
          <div class="bar"><i :style="{ width: pct(u.remainTroops, u.initTroops) }"></i></div>
          <div class="stats">
            <span>击杀 <b>{{ u.kills }}</b></span>
            <span>轻伤 {{ u.lightWounded }}</span>
            <span>重伤 {{ u.heavyWounded }}</span>
            <span>阵亡 {{ u.deadTroops }}</span>
            <span>技能 {{ u.skillCasts }}次</span>
          </div>
        </div>
      </div>
    </div>

    <div v-if="report.keyLogs?.length" class="logs-box">
      <h5>关键战拍日志</h5>
      <ul>
        <li v-for="(line, i) in report.keyLogs" :key="i">{{ line }}</li>
      </ul>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

interface ReportUnit {
  entityId: number
  side: number
  ownerName: string
  leadHeroId: number
  unitClass: number
  initTroops: number
  remainTroops: number
  lightWounded: number
  heavyWounded: number
  deadTroops: number
  kills: number
  damageDealt: number
  skillCasts: number
}

interface ReportData {
  battleId: number
  mapId: number
  battleKind: string
  centerX: number
  centerY: number
  rounds: number
  attackerWon: boolean
  participants: ReportUnit[]
  keyLogs: string[]
}

const props = defineProps<{ extraJson?: string | null }>()

const report = computed<ReportData | null>(() => {
  if (!props.extraJson) return null
  try {
    return JSON.parse(props.extraJson) as ReportData
  } catch {
    return null
  }
})

const attackers = computed(() => (report.value?.participants ?? []).filter(u => u.side === 1))
const defenders = computed(() => (report.value?.participants ?? []).filter(u => u.side === 2))

function pct(cur: number, max: number): string {
  return `${Math.max(0, Math.min(100, Math.round((cur / Math.max(1, max)) * 100)))}%`
}
</script>

<style scoped>
.slg-report {
  margin-top: 12px;
  border: 1px solid rgba(217, 179, 98, 0.45);
  border-radius: 10px;
  background: rgba(15, 23, 42, 0.72);
  padding: 12px;
}
.report-banner {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding-bottom: 10px;
  margin-bottom: 10px;
  border-bottom: 1px solid rgba(217, 179, 98, 0.28);
}
.report-banner small {
  display: block;
  color: #94a3b8;
  margin-top: 2px;
}
.outcome-pill {
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 700;
  background: #b91c1c;
  color: #fef2f2;
}
.report-banner.win .outcome-pill {
  background: #047857;
}
.sides-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}
.side-col h4 {
  margin: 0 0 6px;
  font-size: 13px;
  color: #f4cf73;
}
.unit-card {
  background: rgba(30, 41, 59, 0.8);
  border-radius: 8px;
  padding: 8px;
  margin-bottom: 6px;
  font-size: 12px;
}
.unit-head {
  display: flex;
  justify-content: space-between;
  margin-bottom: 4px;
}
.bar {
  height: 6px;
  border-radius: 3px;
  background: #0f172a;
  overflow: hidden;
  margin-bottom: 6px;
}
.unit-card.atk .bar i {
  display: block;
  height: 100%;
  background: #22c55e;
}
.unit-card.def .bar i {
  display: block;
  height: 100%;
  background: #ef4444;
}
.stats {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  color: #cbd5e1;
}
.logs-box {
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px solid rgba(148, 163, 184, 0.2);
}
.logs-box h5 {
  margin: 0 0 6px;
  color: #fbbf24;
  font-size: 12px;
}
.logs-box ul {
  margin: 0;
  padding-left: 16px;
  font-size: 12px;
  color: #cbd5e1;
  max-height: 120px;
  overflow-y: auto;
}
</style>
