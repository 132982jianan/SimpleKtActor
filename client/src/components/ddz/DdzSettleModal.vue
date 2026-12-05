<template>
  <div class="settle-mask">
    <div class="settle-card" :class="{ win: iWon, lose: !iWon }">
      <header class="settle-header">
        <span class="role-pill">{{ data.landlordWon ? '地主获胜' : '农民获胜' }}</span>
        <h2>{{ iWon ? '本局大胜' : '惜败一局' }}</h2>
        <p class="formula">
          {{ data.tierName }} · 底分 {{ String(data.baseScore ?? 0) }} ×
          叫分 {{ data.bidScore }}
          <template v-if="data.bombCount"> × 炸弹 2<sup>{{ data.bombCount }}</sup></template>
          <template v-if="springLabel"> × {{ springLabel }} ×2</template>
          = <b>{{ data.finalMultiplier }} 倍</b>
        </p>
      </header>

      <div class="detail-list">
        <div
          v-for="item in data.details"
          :key="item.playerId!"
          class="detail-row"
          :class="{ self: item.playerId === myPlayerId }"
        >
          <div class="player-meta">
            <span class="badge" :class="item.isLandlord ? 'lord' : 'farmer'">
              {{ item.isLandlord ? '地主' : '农民' }}
            </span>
            <strong>{{ item.nickname }}<small v-if="item.playerId === myPlayerId">（我）</small></strong>
          </div>

          <div class="remain-cards">
            <span v-if="!item.remainCards?.length" class="clear-tag">已出完</span>
            <div v-else class="mini-fan">
              <DdzCard
                v-for="(c, i) in item.remainCards"
                :key="c"
                :card-id="c"
                size="tiny"
                :style="{ marginLeft: i === 0 ? '0px' : '-14px' }"
              />
            </div>
          </div>

          <div class="delta-col">
            <span class="beans-delta" :class="Number(item.beansDelta) >= 0 ? 'pos' : 'neg'">
              {{ Number(item.beansDelta) >= 0 ? '+' : '' }}{{ String(item.beansDelta ?? 0) }} 豆
            </span>
            <small v-if="item.bankrupt" class="bankrupt-tag">豆子已清零</small>
            <small class="score-delta">
              积分 {{ (item.scoreDelta ?? 0) >= 0 ? '+' : '' }}{{ item.scoreDelta ?? 0 }}
            </small>
          </div>
        </div>
      </div>

      <footer class="settle-footer">
        <button class="btn" @click="$emit('backLobby')">返回大厅</button>
        <button class="gold-btn" @click="$emit('rematch')">再来一局（{{ data.tierName }}）</button>
      </footer>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { proto } from '../../proto/game_proto'
import type { ProtoView } from '../../net/protoView'
import DdzCard from './DdzCard.vue'

const props = defineProps<{
  data: ProtoView<proto.IDdzGameOverPush>
  myPlayerId: string
}>()

defineEmits<{
  backLobby: []
  rematch: []
}>()

const myDetail = computed(() => props.data.details?.find((d) => d.playerId === props.myPlayerId))
const iWon = computed(() => {
  if (!myDetail.value) return false
  return myDetail.value.isLandlord ? !!props.data.landlordWon : !props.data.landlordWon
})

const springLabel = computed(() => {
  if (props.data.springType === proto.DdzSpringType.DdzSpringLandlord) return '春天'
  if (props.data.springType === proto.DdzSpringType.DdzSpringFarmer) return '反春'
  return ''
})
</script>

<style scoped>
.settle-mask {
  position: fixed;
  inset: 0;
  background: rgba(5, 14, 18, 0.78);
  display: grid;
  place-items: center;
  z-index: 800;
  padding: 16px;
}
.settle-card {
  width: 640px;
  max-width: 96vw;
  border-radius: 14px;
  background: linear-gradient(170deg, #163034 0%, #0d1f23 100%);
  border: 1px solid #cba869;
  box-shadow: 0 22px 50px rgba(0, 0, 0, 0.6);
  padding: 22px 24px;
  color: #f3ecd9;
}
.settle-header {
  text-align: center;
  margin-bottom: 18px;
}
.role-pill {
  display: inline-block;
  padding: 3px 12px;
  border-radius: 999px;
  background: rgba(237, 205, 136, 0.16);
  border: 1px solid rgba(237, 205, 136, 0.45);
  color: #f4d695;
  font-size: 12px;
}
.settle-header h2 {
  margin: 8px 0 6px;
  font: 700 34px var(--display);
  letter-spacing: 0.14em;
}
.settle-card.win h2 {
  color: #ffe08a;
}
.settle-card.lose h2 {
  color: #c7d4d6;
}
.formula {
  margin: 0;
  font-size: 13px;
  color: #c4d3ca;
}
.formula b {
  color: #ffd87a;
  font-size: 15px;
}
.detail-list {
  display: grid;
  gap: 10px;
  margin-bottom: 18px;
}
.detail-row {
  display: grid;
  grid-template-columns: 150px 1fr 110px;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 10px;
  background: rgba(9, 22, 26, 0.72);
  border: 1px solid rgba(173, 148, 100, 0.28);
}
.detail-row.self {
  border-color: rgba(242, 204, 122, 0.68);
  background: rgba(28, 56, 56, 0.65);
}
.player-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.player-meta strong {
  font-size: 14px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.player-meta small {
  color: #efd498;
}
.badge {
  font-size: 11px;
  padding: 2px 6px;
  border-radius: 4px;
  font-weight: 700;
  flex-shrink: 0;
}
.badge.lord {
  background: #b54229;
  color: #ffebc2;
}
.badge.farmer {
  background: #2b6457;
  color: #d9f5e8;
}
.remain-cards {
  display: flex;
  align-items: center;
  overflow-x: auto;
}
.mini-fan {
  display: flex;
  align-items: center;
}
.clear-tag {
  font-size: 12px;
  color: #79e6a8;
  padding: 3px 8px;
  border-radius: 4px;
  background: rgba(74, 222, 128, 0.14);
}
.delta-col {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
}
.beans-delta {
  font-size: 16px;
  font-weight: 700;
}
.beans-delta.pos {
  color: #6ee7a8;
}
.beans-delta.neg {
  color: #f88989;
}
.bankrupt-tag {
  font-size: 10px;
  color: #fca5a5;
  background: rgba(220, 38, 38, 0.25);
  padding: 1px 5px;
  border-radius: 4px;
}
.score-delta {
  font-size: 11px;
  color: #b4c4bc;
}
.settle-footer {
  display: flex;
  justify-content: center;
  gap: 14px;
}
.gold-btn {
  border-radius: 6px;
  border: 1px solid #d4b472;
  background: linear-gradient(100deg, #bc9b59, #f2d99b 50%, #cca964);
  color: #2c2416;
  padding: 9px 22px;
  font: 700 16px var(--display);
  letter-spacing: 0.08em;
}
@media (max-width: 600px) {
  .detail-row {
    grid-template-columns: 1fr auto;
  }
  .remain-cards {
    grid-column: 1 / -1;
    order: 3;
  }
}
</style>
