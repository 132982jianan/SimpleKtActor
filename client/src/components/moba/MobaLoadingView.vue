<template>
  <div class="loading-page">
    <header class="loading-head">
      <h2>5v5 英雄峡谷 · 正在进入战场</h2>
      <p>全员资源预热与确定性逻辑核同步中（最长等待 {{ remainSec }}s）</p>
    </header>

    <section class="team-row blue">
      <div v-for="seat in blueSeats" :key="seat.seat ?? 0" class="load-card">
        <div
          class="crest"
          :style="{
            background: `radial-gradient(circle at 30% 25%, ${getHeroDef(seat.heroId || 101).accentColor}, ${getHeroDef(seat.heroId || 101).primaryColor})`,
          }"
        >
          {{ getHeroDef(seat.heroId || 101).name.slice(0, 1) }}
        </div>
        <strong>{{ getHeroDef(seat.heroId || 101).name }}</strong>
        <small>{{ seat.nickname }}<template v-if="seat.isBot"> [AI]</template></small>
        <div class="bar-wrap">
          <div class="bar-fill" :style="{ width: `${seat.loadProgress ?? 0}%` }"></div>
        </div>
        <span class="pct">{{ seat.ready ? '已就绪 100%' : `${seat.loadProgress ?? 0}%` }}</span>
      </div>
    </section>

    <div class="vs-divider">VS</div>

    <section class="team-row red">
      <div v-for="seat in redSeats" :key="seat.seat ?? 0" class="load-card">
        <div
          class="crest"
          :style="{
            background: `radial-gradient(circle at 30% 25%, ${getHeroDef(seat.heroId || 101).accentColor}, ${getHeroDef(seat.heroId || 101).primaryColor})`,
          }"
        >
          {{ getHeroDef(seat.heroId || 101).name.slice(0, 1) }}
        </div>
        <strong>{{ getHeroDef(seat.heroId || 101).name }}</strong>
        <small>{{ seat.nickname }}<template v-if="seat.isBot"> [AI]</template></small>
        <div class="bar-wrap">
          <div class="bar-fill red" :style="{ width: `${seat.loadProgress ?? 0}%` }"></div>
        </div>
        <span class="pct">{{ seat.ready ? '已就绪 100%' : `${seat.loadProgress ?? 0}%` }}</span>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { getHeroDef } from '../../moba/sim/MobaConfigData'
import { useMobaStore } from '../../stores/mobaStore'

const moba = useMobaStore()
const nowMs = ref(Date.now())
let cdTimer: number | undefined
const timers: number[] = []

const blueSeats = computed(() => moba.loadSeats.filter((s) => Number(s.seat) < 5))
const redSeats = computed(() => moba.loadSeats.filter((s) => Number(s.seat) >= 5))
const remainSec = computed(() => Math.max(0, Math.ceil((moba.loadDeadlineMs - nowMs.value) / 1000)))

onMounted(() => {
  cdTimer = window.setInterval(() => {
    nowMs.value = Date.now()
  }, 300)
  // 分阶段上报加载进度（Three.js 程序化 PBR 纹理与几何即刻就绪）
  moba.reportLoadProgress(35, false)
  timers.push(window.setTimeout(() => moba.reportLoadProgress(75, false), 220))
  timers.push(window.setTimeout(() => moba.reportLoadProgress(100, true), 460))
})

onUnmounted(() => {
  window.clearInterval(cdTimer)
  timers.forEach((t) => window.clearTimeout(t))
})
</script>

<style scoped>
.loading-page {
  min-height: 100vh;
  background: radial-gradient(circle at center, #112238 0%, #050b14 80%);
  color: #f1f5f9;
  padding: 28px 32px;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 20px;
}
.loading-head {
  text-align: center;
}
.loading-head h2 {
  margin: 0;
  font-size: 26px;
  color: #fef3c7;
}
.loading-head p {
  margin: 6px 0 0;
  color: #93c5fd;
  font-size: 13px;
}
.team-row {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 14px;
  max-width: 1120px;
  width: 100%;
  margin: 0 auto;
}
.load-card {
  background: rgba(15, 23, 42, 0.88);
  border: 1px solid rgba(56, 189, 248, 0.45);
  border-radius: 12px;
  padding: 18px 12px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
}
.team-row.red .load-card {
  border-color: rgba(248, 113, 113, 0.45);
}
.crest {
  width: 64px;
  height: 64px;
  border-radius: 16px;
  display: grid;
  place-items: center;
  font-size: 28px;
  font-weight: 800;
  color: #fff;
  box-shadow: 0 8px 18px rgba(0, 0, 0, 0.5);
}
.load-card small {
  color: #94a3b8;
  font-size: 12px;
  text-align: center;
}
.bar-wrap {
  width: 100%;
  height: 7px;
  border-radius: 999px;
  background: #1e293b;
  overflow: hidden;
  margin-top: 6px;
}
.bar-fill {
  height: 100%;
  background: linear-gradient(90deg, #0284c7, #38bdf8);
  transition: width 0.2s ease;
}
.bar-fill.red {
  background: linear-gradient(90deg, #dc2626, #f87171);
}
.pct {
  font-size: 12px;
  color: #cbd5e1;
  font-variant-numeric: tabular-nums;
}
.vs-divider {
  text-align: center;
  font-size: 28px;
  font-weight: 900;
  letter-spacing: 0.2em;
  color: #fbbf24;
}
@media (max-width: 820px) {
  .team-row {
    grid-template-columns: repeat(2, 1fr);
  }
}
</style>
