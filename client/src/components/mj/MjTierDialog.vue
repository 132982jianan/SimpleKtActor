<template>
  <section class="mj-tiers" aria-label="麻将场次选择">
    <header class="tier-head">
      <div>
        <small>四人经典大众麻将 · 136 张无花 · 一炮多响翻倍</small>
        <h3>选择麻将场次</h3>
      </div>
      <button class="btn sm" :disabled="mjStore.tiersLoading" @click="mjStore.requestTierList()">刷新人数</button>
    </header>

    <p v-if="mjStore.tiersLoading && !mjStore.tiers.length" class="status-text">正在加载麻将场次配置…</p>

    <div class="tier-grid">
      <article
        v-for="tier in mjStore.tiers"
        :key="tier.tierId!"
        class="tier-card"
        :class="[tierClass(tier.tierId), { locked: !canEnter(tier) }]"
      >
        <div class="tier-badge">{{ tierTag(tier.tierId) }}</div>
        <h4>{{ tier.name }}</h4>
        <div class="base-score">
          <span>底分</span>
          <strong>{{ String(tier.baseScore ?? 0) }}</strong>
          <small>豆</small>
        </div>
        <ul class="tier-specs">
          <li><span>入场门槛</span><b>{{ String(tier.minBeans ?? 0) }} 豆</b></li>
          <li><span>封顶倍数</span><b>{{ tier.maxMultiplier }} 倍</b></li>
          <li><span>胜负积分</span><b>+{{ tier.scoreWinDelta }} / {{ tier.scoreLoseDelta }}</b></li>
          <li><span>当前排队</span><b class="queue-pill">{{ tier.queueSize || 0 }} / 4 人</b></li>
        </ul>

        <div class="tier-actions">
          <button
            v-if="mjStore.matching && mjStore.matchingTierId === tier.tierId"
            class="btn danger full"
            @click="mjStore.cancelMatch()"
          >
            取消匹配 ({{ mjStore.matchingQueueSize }} / 4)
          </button>
          <button
            v-else
            class="gold-btn full"
            :disabled="!canEnter(tier) || isBusyMatching"
            @click="enterTier(tier.tierId!)"
          >
            {{ enterButtonLabel(tier) }}
          </button>
        </div>
      </article>
    </div>

    <div v-if="needsBeans" class="bean-tip">
      <span>当前余额 <b>{{ String(gameStore.player?.beans ?? 0) }}</b> 豆，部分场次未达门槛。</span>
      <div class="tip-links">
        <button class="btn sm primary" @click="$emit('gotoShop')">去商城领免费豆</button>
        <button class="btn sm" @click="$emit('gotoTasks')">去任务赚豆</button>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted } from 'vue'
import type { ProtoView } from '../../net/protoView'
import type { proto } from '../../proto/game_proto'
import { useGameStore } from '../../stores/gameStore'
import { useDdzStore } from '../../stores/ddzStore'
import { useMjStore } from '../../stores/mjStore'

const emit = defineEmits<{
  close: []
  gotoShop: []
  gotoTasks: []
}>()

const gameStore = useGameStore()
const ddzStore = useDdzStore()
const mjStore = useMjStore()

const myBeans = computed(() => Number(gameStore.player?.beans ?? 0))
const isBusyMatching = computed(() => gameStore.matching || ddzStore.matching || mjStore.matching)
const needsBeans = computed(() => mjStore.tiers.some((t) => myBeans.value < Number(t.minBeans ?? 0)))

function canEnter(tier: ProtoView<proto.IMjTierInfo>): boolean {
  const minB = Number(tier.minBeans ?? 0)
  const maxB = Number(tier.maxBeans ?? 0)
  return myBeans.value >= minB && (maxB === 0 || myBeans.value <= maxB)
}

function enterButtonLabel(tier: ProtoView<proto.IMjTierInfo>): string {
  const minB = Number(tier.minBeans ?? 0)
  const maxB = Number(tier.maxBeans ?? 0)
  if (myBeans.value < minB) return `需至少 ${minB} 豆`
  if (maxB > 0 && myBeans.value > maxB) return `超过上限 ${maxB} 豆`
  if (isBusyMatching.value) return '正在其他队列中'
  return '开始匹配'
}

function tierTag(tierId?: number | null): string {
  if (tierId === 1) return '休闲入门'
  if (tierId === 2) return '进阶雀局'
  if (tierId === 3) return '雀神大师'
  return '经典大众'
}

function tierClass(tierId?: number | null): string {
  if (tierId === 2) return 'mid'
  if (tierId === 3) return 'high'
  return 'low'
}

function enterTier(tierId: number) {
  mjStore.startMatch(tierId)
  emit('close')
}

onMounted(() => {
  mjStore.requestTierList()
})
</script>

<style scoped>
.mj-tiers {
  color: #ede6d4;
}
.tier-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
}
.tier-head small {
  color: #8ee0c9;
  letter-spacing: 0.12em;
  font-size: 12px;
}
.tier-head h3 {
  margin: 4px 0 0;
  font: 600 24px var(--display);
  color: #f6dfaf;
}
.status-text {
  color: #b5c6bc;
  font-size: 14px;
}
.tier-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}
.tier-card {
  position: relative;
  border-radius: 10px;
  border: 1px solid #6bb8a266;
  background: linear-gradient(165deg, rgba(16, 48, 45, 0.94), rgba(9, 26, 28, 0.96));
  padding: 16px 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.tier-card.mid {
  border-color: #d9a85399;
  background: linear-gradient(165deg, rgba(24, 52, 46, 0.94), rgba(11, 25, 29, 0.96));
}
.tier-card.high {
  border-color: #f0be67b5;
  background: linear-gradient(165deg, rgba(46, 38, 28, 0.94), rgba(16, 20, 26, 0.97));
}
.tier-card.locked {
  opacity: 0.7;
}
.tier-badge {
  align-self: flex-start;
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(94, 234, 212, 0.16);
  border: 1px solid rgba(94, 234, 212, 0.4);
  color: #99f6e4;
}
.tier-card h4 {
  margin: 0;
  font: 600 20px var(--display);
  color: #fff2d2;
}
.base-score {
  display: flex;
  align-items: baseline;
  gap: 6px;
  color: #d6c59d;
}
.base-score strong {
  font: 700 30px Georgia, serif;
  color: #fcd34d;
}
.tier-specs {
  list-style: none;
  margin: 0;
  padding: 8px 0;
  border-top: 1px solid rgba(181, 151, 97, 0.25);
  border-bottom: 1px solid rgba(181, 151, 97, 0.25);
  display: grid;
  gap: 7px;
  font-size: 13px;
}
.tier-specs li {
  display: flex;
  justify-content: space-between;
  color: #b7cbc2;
}
.tier-specs b {
  color: #f4ebd8;
}
.queue-pill {
  color: #5eead4 !important;
}
.tier-actions {
  margin-top: auto;
}
.full {
  width: 100%;
}
.gold-btn {
  padding: 9px 14px;
  border-radius: 7px;
  border: 1px solid #e6c67c;
  background: linear-gradient(180deg, #ecd393, #c49b4e);
  color: #2c2112;
  font-weight: 700;
  cursor: pointer;
}
.gold-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.bean-tip {
  margin-top: 14px;
  padding: 10px 14px;
  border-radius: 8px;
  background: rgba(15, 34, 38, 0.85);
  border: 1px solid rgba(226, 189, 114, 0.35);
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  font-size: 13px;
}
.tip-links {
  display: flex;
  gap: 8px;
}
@media (max-width: 720px) {
  .tier-grid {
    grid-template-columns: 1fr;
  }
}
</style>
