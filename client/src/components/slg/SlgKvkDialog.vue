<template>
  <div class="slg-modal-mask" @click.self="emit('close')">
    <div class="slg-modal">
      <header class="slg-modal-head">
        <h3>🔥 跨服 KvK 失落王国战场</h3>
        <button class="close-btn" @click="emit('close')">✕</button>
      </header>

      <div v-if="!kvk" class="loading-box">正在同步跨服赛季情报…</div>
      <div v-else class="modal-body">
        <div class="season-banner">
          <div>
            <strong>第 {{ kvk.seasonId }} 赛季 · {{ kvk.seasonName || '三域王座争霸' }}</strong>
            <small>战场图 ID：{{ kvk.kvkMapId }} · 我的积分：{{ kvk.myKvkScore ?? 0 }} · 传送令：{{ kvk.teleportItemCount ?? 0 }}</small>
          </div>
          <span class="phase-badge">{{ phaseLabel(kvk.phase ?? 0) }}</span>
        </div>

        <div class="phase-steps">
          <span v-for="(name, idx) in phaseNames" :key="idx" :class="{ active: (kvk.phase ?? 0) === idx }">
            {{ name }}
          </span>
        </div>

        <h4 class="sec-title">参战王国阵营积分榜</h4>
        <div class="score-list">
          <div v-for="(s, idx) in kvk.sectorScores ?? []" :key="s.sectorId || idx" class="score-row">
            <span class="rank">#{{ idx + 1 }}</span>
            <strong>{{ s.sectorName || `${s.sectorId}服` }}</strong>
            <span>总分 <b>{{ s.score ?? 0 }}</b></span>
            <span>击杀 {{ s.totalKills ?? 0 }}</span>
          </div>
        </div>

        <footer class="kvk-actions">
          <button
            v-if="!kvk.inKvkMap"
            class="gold-btn lg"
            :disabled="(kvk.phase ?? 0) !== 3"
            @click="slg.enterKvk(); emit('close')"
          >
            ⚔ 传送进入跨服战场（原服主城自动开启保护虚影）
          </button>
          <button
            v-else
            class="blue-btn lg"
            @click="slg.exitKvk(); emit('close')"
          >
            🏠 主动返回本服大地图
          </button>
          <small v-if="!kvk.inKvkMap && (kvk.phase ?? 0) !== 3" class="hint">
            当前阶段暂未开放战场传送（运维可在 Insight 推进至“激战期”立即体验）
          </small>
        </footer>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { useSlgStore } from '../../stores/slgStore'

const emit = defineEmits<{ close: [] }>()
const slg = useSlgStore()
const kvk = computed(() => slg.kvkInfo)
const phaseNames = ['休战期', '预告期', '备战期', '激战期', '结算期']

function phaseLabel(p: number): string {
  return phaseNames[p] ?? `阶段${p}`
}

onMounted(() => {
  slg.requestKvkInfo()
})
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
  width: min(580px, 94vw);
  background: linear-gradient(180deg, #241819, #161114);
  border: 2px solid #d97706;
  border-radius: 14px;
  color: #fef3c7;
  overflow: hidden;
  box-shadow: 0 24px 60px rgba(0, 0, 0, 0.7);
}
.slg-modal-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 14px 18px;
  background: linear-gradient(90deg, #451a03, #291409);
  border-bottom: 1px solid rgba(217, 119, 6, 0.45);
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
.modal-body, .loading-box {
  padding: 16px 18px;
}
.season-banner {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 12px;
  border-radius: 10px;
  background: rgba(0, 0, 0, 0.35);
  margin-bottom: 12px;
}
.season-banner small {
  display: block;
  color: #cbd5e1;
  margin-top: 3px;
}
.phase-badge {
  background: #dc2626;
  color: #fff;
  padding: 5px 12px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 700;
}
.phase-steps {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 6px;
  margin-bottom: 14px;
}
.phase-steps span {
  text-align: center;
  padding: 6px 4px;
  border-radius: 6px;
  font-size: 12px;
  background: rgba(255, 255, 255, 0.06);
  color: #94a3b8;
}
.phase-steps span.active {
  background: linear-gradient(180deg, #f59e0b, #b45309);
  color: #1c130a;
  font-weight: 700;
}
.sec-title {
  margin: 0 0 8px;
  font-size: 14px;
  color: #fcd34d;
}
.score-list {
  display: grid;
  gap: 8px;
  margin-bottom: 16px;
}
.score-row {
  display: grid;
  grid-template-columns: 44px 1fr 120px 100px;
  align-items: center;
  padding: 9px 12px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.05);
  font-size: 13px;
}
.score-row .rank {
  color: #fbbf24;
  font-weight: 800;
}
.kvk-actions {
  display: grid;
  gap: 8px;
  text-align: center;
}
.gold-btn.lg {
  background: linear-gradient(180deg, #f59e0b, #b45309);
  color: #1c130a;
  font-weight: 800;
  border: 1px solid #fef08a;
  border-radius: 10px;
  padding: 11px 16px;
  cursor: pointer;
}
.gold-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.blue-btn.lg {
  background: linear-gradient(180deg, #0ea5e9, #0369a1);
  color: #fff;
  font-weight: 700;
  border: 1px solid #bae6fd;
  border-radius: 10px;
  padding: 11px 16px;
  cursor: pointer;
}
.hint {
  color: #fca5a5;
  font-size: 12px;
}
</style>
