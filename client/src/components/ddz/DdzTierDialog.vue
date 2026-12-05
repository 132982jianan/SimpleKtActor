<template>
  <section class="ddz-tiers" aria-label="斗地主场次选择">
    <header class="tier-head">
      <div>
        <small>经典三人叫分 · 炸弹春天翻倍</small>
        <h3>选择斗地主场次</h3>
      </div>
      <button class="btn sm" :disabled="ddzStore.tiersLoading" @click="ddzStore.requestTierList()">刷新人数</button>
    </header>

    <p v-if="ddzStore.tiersLoading && !ddzStore.tiers.length" class="status-text">正在加载场次配置…</p>

    <div class="tier-grid">
      <article
        v-for="tier in ddzStore.tiers"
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
          <li><span>当前排队</span><b class="queue-pill">{{ tier.queueSize || 0 }} / 3 人</b></li>
        </ul>

        <div class="tier-actions">
          <button
            v-if="ddzStore.matching && ddzStore.matchingTierId === tier.tierId"
            class="btn danger full"
            @click="ddzStore.cancelMatch()"
          >
            取消匹配 ({{ ddzStore.matchingQueueSize }} / 3)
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
const needsBeans = computed(() => ddzStore.tiers.some((t) => myBeans.value < Number(t.minBeans ?? 0)))

function canEnter(tier: ProtoView<proto.IDdzTierInfo>): boolean {
  const minB = Number(tier.minBeans ?? 0)
  const maxB = Number(tier.maxBeans ?? 0)
  return myBeans.value >= minB && (maxB === 0 || myBeans.value <= maxB)
}

function enterButtonLabel(tier: ProtoView<proto.IDdzTierInfo>): string {
  const minB = Number(tier.minBeans ?? 0)
  const maxB = Number(tier.maxBeans ?? 0)
  if (myBeans.value < minB) return `需至少 ${minB} 豆`
  if (maxB > 0 && myBeans.value > maxB) return `超过上限 ${maxB} 豆`
  if (isBusyMatching.value) return '正在其他队列中'
  return '开始匹配'
}

function tierTag(tierId?: number | null): string {
  if (tierId === 1) return '入门休闲'
  if (tierId === 2) return '人气热场'
  if (tierId === 3) return '高手博弈'
  return '经典场'
}

function tierClass(tierId?: number | null): string {
  if (tierId === 2) return 'mid'
  if (tierId === 3) return 'high'
  return 'low'
}

function enterTier(tierId: number) {
  ddzStore.startMatch(tierId)
  emit('close')
}

onMounted(() => {
  ddzStore.requestTierList()
})
</script>

<style scoped>
.ddz-tiers {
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
  color: #ccb37e;
  letter-spacing: 0.14em;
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
  border: 1px solid #b5976166;
  background: linear-gradient(165deg, rgba(20, 46, 48, 0.92), rgba(11, 27, 30, 0.96));
  padding: 16px 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.tier-card.mid {
  border-color: #d9b46c99;
  background: linear-gradient(165deg, rgba(33, 52, 46, 0.95), rgba(14, 29, 30, 0.97));
}
.tier-card.high {
  border-color: #d87f4f99;
  background: linear-gradient(165deg, rgba(53, 35, 31, 0.94), rgba(20, 22, 26, 0.97));
}
.tier-card.locked {
  opacity: 0.72;
}
.tier-badge {
  align-self: flex-start;
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(237, 205, 136, 0.16);
  color: #efd498;
  border: 1px solid rgba(237, 205, 136, 0.35);
}
.tier-card h4 {
  margin: 0;
  font: 600 22px var(--display);
  color: #fff0cc;
}
.base-score {
  display: flex;
  align-items: baseline;
  gap: 6px;
  padding: 8px 10px;
  border-radius: 8px;
  background: rgba(6, 17, 20, 0.55);
  border: 1px solid rgba(201, 172, 114, 0.25);
}
.base-score span,
.base-score small {
  font-size: 12px;
  color: #c2cdb8;
}
.base-score strong {
  font-size: 26px;
  color: #ffd982;
  font-family: Georgia, serif;
}
.tier-specs {
  list-style: none;
  padding: 0;
  margin: 0;
  display: grid;
  gap: 6px;
  font-size: 13px;
}
.tier-specs li {
  display: flex;
  justify-content: space-between;
  color: #b7c6bd;
}
.tier-specs b {
  color: #f3e6ca;
}
.queue-pill {
  color: #7ee3b0 !important;
}
.tier-actions {
  margin-top: auto;
  padding-top: 6px;
}
.gold-btn {
  border-radius: 6px;
  border: 1px solid #d4b472;
  background: linear-gradient(100deg, #bc9b59, #f2d99b 50%, #cca964);
  color: #2c2416;
  padding: 9px 14px;
  font: 700 15px var(--display);
  letter-spacing: 0.08em;
}
.gold-btn:hover:not(:disabled) {
  filter: brightness(1.08);
}
.full {
  width: 100%;
}
.bean-tip {
  margin-top: 14px;
  padding: 10px 14px;
  border-radius: 8px;
  background: rgba(15, 34, 38, 0.85);
  border: 1px solid rgba(204, 174, 115, 0.35);
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  font-size: 13px;
  color: #d5ddcf;
}
.bean-tip b {
  color: #ffdc89;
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
