<template>
  <div v-if="candidates.length" class="ting-bar" role="status" aria-label="听牌提示">
    <div class="ting-badge">
      <strong>听</strong>
      <small>打 {{ tileShortName(discardTile) }} 后听 {{ candidates.length }} 张</small>
    </div>
    <div class="ting-list">
      <div v-for="item in candidates" :key="item.tile" class="ting-item">
        <MjTile :tile="item.tile" size="xs" stance="flat" />
        <div class="ting-meta">
          <b>{{ tileShortName(item.tile) }}</b>
          <small :class="{ empty: item.remainCount === 0 }">余 {{ item.remainCount }} 张</small>
          <span class="fan-tag">{{ item.estFan > 0 ? `约 ${item.estFan} 番` : '平胡' }}</span>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import type { MjTingCandidate } from '../../utils/mjRules'
import { tileShortName } from '../../utils/mjRules'
import MjTile from './MjTile.vue'

defineProps<{
  discardTile: number
  candidates: MjTingCandidate[]
}>()
</script>

<style scoped>
.ting-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 8px 14px;
  border-radius: 10px;
  background: rgba(10, 32, 34, 0.92);
  border: 1px solid rgba(244, 206, 122, 0.65);
  box-shadow: 0 8px 22px rgba(0, 0, 0, 0.48);
  max-width: min(92vw, 760px);
  overflow-x: auto;
}
.ting-badge {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
  padding-right: 10px;
  border-right: 1px solid rgba(244, 206, 122, 0.3);
}
.ting-badge strong {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: linear-gradient(145deg, #f59e0b, #b45309);
  color: #fffbeb;
  font-size: 15px;
}
.ting-badge small {
  color: #fde68a;
  font-size: 12px;
  white-space: nowrap;
}
.ting-list {
  display: flex;
  gap: 10px;
  align-items: center;
}
.ting-item {
  display: flex;
  align-items: center;
  gap: 6px;
  background: rgba(255, 255, 255, 0.05);
  padding: 4px 8px;
  border-radius: 7px;
}
.ting-meta {
  display: flex;
  flex-direction: column;
  gap: 1px;
  font-size: 11px;
  white-space: nowrap;
}
.ting-meta b {
  color: #fff7e0;
  font-size: 12px;
}
.ting-meta small {
  color: #6ee7b7;
}
.ting-meta small.empty {
  color: #94a3b8;
}
.fan-tag {
  color: #fbbf24;
  font-size: 10px;
}
</style>
