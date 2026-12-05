<template>
  <div class="settle-mask" role="dialog" aria-label="麻将终局结算">
    <div class="settle-card">
      <header class="settle-head">
        <div>
          <span class="end-badge" :class="endBadgeClass">{{ endTypeLabel(data.endType) }}</span>
          <h2>{{ headline }}</h2>
          <small>
            {{ data.tierName }} · 底分 {{ String(data.baseScore ?? 0) }} 豆 · 余牌 {{ data.wallRemainCount ?? 0 }} 张
            <template v-if="(data.winningTile ?? -1) >= 0"> · 胡牌 {{ tileShortName(data.winningTile!) }}</template>
          </small>
        </div>
        <div v-if="(data.winningTile ?? -1) >= 0" class="win-tile-box">
          <small>胡张</small>
          <MjTile :tile="data.winningTile!" size="sm" stance="flat" highlight />
        </div>
      </header>

      <div class="details-list">
        <article
          v-for="detail in data.details || []"
          :key="detail.seat!"
          class="seat-row"
          :class="{ winner: detail.isWinner, loser: detail.outcome === 2, me: detail.seat === mySeat }"
        >
          <div class="seat-top">
            <div class="who">
              <strong>{{ detail.nickname }}</strong>
              <span v-if="detail.isDealer" class="tag dealer">庄</span>
              <span v-if="detail.seat === mySeat" class="tag me">我</span>
              <span v-if="detail.isWinner" class="tag win">胡牌</span>
              <span v-else-if="detail.seat === data.loserSeat" class="tag lose">点炮</span>
              <span v-else-if="detail.outcome === 2" class="tag lose">付豆</span>
              <span v-else class="tag draw">平局</span>
              <span v-if="detail.bankrupt" class="tag bankrupt">豆子已清零</span>
            </div>
            <div class="deltas">
              <span class="beans-delta" :class="Number(detail.beansDelta ?? 0) >= 0 ? 'pos' : 'neg'">
                {{ formatDelta(detail.beansDelta) }} 豆
              </span>
              <span class="score-delta">积分 {{ formatDelta(detail.scoreDelta) }}</span>
              <small>余额 {{ String(detail.newBeans ?? 0) }}</small>
            </div>
          </div>

          <!-- 番型明细 -->
          <div v-if="detail.isWinner && detail.fans?.length" class="fan-line">
            <span v-for="(f, fIdx) in detail.fans" :key="fIdx" class="fan-pill">
              {{ fanTypeLabel(f.fanType) }}
              <template v-if="(f.count ?? 1) > 1">×{{ f.count }}</template>
              <template v-if="(f.fanCount ?? 0) > 0">+{{ f.fanCount }}番</template>
            </span>
            <strong class="fan-formula">
              = {{ detail.totalFan ?? 0 }} 番 → {{ detail.finalMultiplier ?? 1 }} 倍
            </strong>
          </div>

          <!-- 终局摊牌（副露 + 暗手） -->
          <div class="showdown-row">
            <div v-for="(meld, mIdx) in detail.melds || []" :key="`m-${mIdx}`" class="show-meld">
              <MjTile v-for="(t, tIdx) in meld.tiles || []" :key="tIdx" :tile="t" size="xs" stance="flat" />
            </div>
            <div class="show-hand">
              <MjTile
                v-for="(t, hIdx) in detail.remainCards || []"
                :key="`h-${hIdx}-${t}`"
                :tile="t"
                size="xs"
                stance="flat"
                :highlight="!!detail.isWinner && t === data.winningTile && hIdx === (detail.remainCards || []).lastIndexOf(data.winningTile!)"
              />
            </div>
          </div>
        </article>
      </div>

      <footer class="settle-actions">
        <button class="btn" @click="$emit('back')">返回大厅</button>
        <button class="gold-btn" @click="$emit('rematch')">再来一局（{{ data.tierName }}）</button>
      </footer>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { proto } from '../../proto/game_proto'
import type { ProtoView } from '../../net/protoView'
import { endTypeLabel, fanTypeLabel, tileShortName } from '../../utils/mjRules'
import MjTile from './MjTile.vue'

const props = defineProps<{
  data: ProtoView<proto.IMjGameOverPush>
  mySeat: number
}>()

defineEmits<{
  back: []
  rematch: []
}>()

const myDetail = computed(() => (props.data.details || []).find((d) => d.seat === props.mySeat))

const headline = computed(() => {
  if (props.data.endType === proto.MjEndType.MjEndDraw) return '牌墙已空 · 荒庄流局'
  if (myDetail.value?.isWinner) return '恭喜胡牌 · 满载而归'
  if (myDetail.value?.outcome === 2) return '惜败一局 · 再接再厉'
  return '本局结束 · 平安过关'
})

const endBadgeClass = computed(() => {
  if (props.data.endType === proto.MjEndType.MjEndDraw) return 'draw'
  if (myDetail.value?.isWinner) return 'win'
  if (myDetail.value?.outcome === 2) return 'lose'
  return 'draw'
})

function formatDelta(val: string | number | null | undefined): string {
  const num = Number(val ?? 0)
  return (num > 0 ? '+' : '') + String(num)
}
</script>

<style scoped>
.settle-mask {
  position: fixed;
  inset: 0;
  background: rgba(5, 14, 18, 0.8);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 800;
  padding: 16px;
}
.settle-card {
  width: min(860px, 96vw);
  max-height: 92vh;
  overflow: auto;
  border-radius: 16px;
  border: 1px solid #d9b873;
  background: linear-gradient(165deg, #102a2e, #09171b);
  padding: 20px 22px;
  color: #f3ecd9;
  box-shadow: 0 22px 60px rgba(0, 0, 0, 0.7);
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.settle-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  border-bottom: 1px solid rgba(217, 184, 115, 0.3);
  padding-bottom: 12px;
}
.settle-head h2 {
  margin: 6px 0 4px;
  font: 700 26px var(--display, serif);
  color: #ffefc4;
}
.settle-head small {
  color: #b7cbc0;
  font-size: 13px;
}
.end-badge {
  display: inline-block;
  padding: 3px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 700;
}
.end-badge.win { background: rgba(34, 197, 94, 0.22); color: #86efac; border: 1px solid #4ade80; }
.end-badge.lose { background: rgba(239, 68, 68, 0.22); color: #fca5a5; border: 1px solid #f87171; }
.end-badge.draw { background: rgba(234, 179, 8, 0.2); color: #fde68a; border: 1px solid #facc15; }
.win-tile-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
}
.details-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.seat-row {
  padding: 11px 14px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(181, 151, 97, 0.25);
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.seat-row.winner {
  background: rgba(22, 78, 59, 0.42);
  border-color: #fbbf24;
}
.seat-row.me {
  box-shadow: inset 0 0 0 1px rgba(94, 234, 212, 0.45);
}
.seat-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.who {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.tag {
  font-size: 11px;
  padding: 1px 6px;
  border-radius: 4px;
  font-weight: 700;
}
.tag.dealer { background: #d97706; color: #fffbeb; }
.tag.me { background: #0f766e; color: #ccfbf1; }
.tag.win { background: #15803d; color: #dcfce7; }
.tag.lose { background: #b91c1c; color: #fee2e2; }
.tag.draw { background: #475569; color: #e2e8f0; }
.tag.bankrupt { background: #7f1d1d; color: #fecaca; border: 1px solid #f87171; }
.deltas {
  display: flex;
  align-items: baseline;
  gap: 10px;
}
.beans-delta {
  font: 700 18px Georgia, serif;
}
.beans-delta.pos { color: #4ade80; }
.beans-delta.neg { color: #f87171; }
.score-delta {
  font-size: 12px;
  color: #cbd5e1;
}
.deltas small {
  font-size: 12px;
  color: #94a3b8;
}
.fan-line {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.fan-pill {
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(245, 158, 11, 0.22);
  border: 1px solid rgba(251, 191, 36, 0.55);
  color: #fef08a;
}
.fan-formula {
  font-size: 13px;
  color: #fcd34d;
  margin-left: 4px;
}
.showdown-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.show-meld {
  display: flex;
  gap: 2px;
  padding: 2px 4px;
  border-radius: 5px;
  background: rgba(0, 0, 0, 0.28);
}
.show-hand {
  display: flex;
  gap: 2px;
  flex-wrap: wrap;
}
.settle-actions {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
  padding-top: 6px;
}
.gold-btn {
  padding: 9px 20px;
  border-radius: 8px;
  border: 1px solid #e6c67c;
  background: linear-gradient(180deg, #ecd393, #c49b4e);
  color: #2c2112;
  font-weight: 700;
  cursor: pointer;
}
</style>
