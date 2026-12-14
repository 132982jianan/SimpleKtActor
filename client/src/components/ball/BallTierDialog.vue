<template>
  <section class="ball-tiers" aria-label="球球大作战场次选择">
    <header class="tier-head">
      <div>
        <small>多人实时 AOI 吞噬竞技 · 20Hz 物理碰撞 · 60fps 丝滑渲染</small>
        <h3>选择球球大作战场次</h3>
      </div>
      <div class="head-right">
        <span class="free-counter">
          新手免费场今日领奖 <b>{{ ballStore.freeRewardUsedToday }} / {{ ballStore.freeRewardDailyLimit }}</b>
        </span>
        <button class="btn sm" :disabled="ballStore.tiersLoading" @click="ballStore.requestTierList()">
          刷新人数
        </button>
      </div>
    </header>

    <!-- 开局质量加成券状态条 -->
    <div class="boost-bar">
      <div v-if="activeBoostMass > 0" class="boost-active">
        <span class="boost-icon">🚀</span>
        <span>已激活开局首命质量 <b>+{{ activeBoostMass }}</b>，本局进房将自动生效！</span>
      </div>
      <label v-else class="boost-check" :class="{ disabled: voucherCount <= 0 }">
        <input v-model="useVoucher" type="checkbox" :disabled="voucherCount <= 0" />
        <span class="boost-icon">🚀</span>
        <span>
          开局消耗 1 张<b>球球开局质量券</b>（首命质量 +40，60 质量起跑）
          <small class="voucher-count">背包持有：{{ voucherCount }} 张</small>
        </span>
      </label>
      <button v-if="activeBoostMass <= 0 && voucherCount <= 0" class="btn sm primary" @click="$emit('gotoShop')">
        去商城获取加成券
      </button>
    </div>

    <p v-if="ballStore.tiersLoading && !ballStore.tiers.length" class="status-text">正在读取场次实时数据…</p>

    <div class="tier-grid">
      <article
        v-for="tier in ballStore.tiers"
        :key="tier.tierId!"
        class="tier-card"
        :class="[tierClass(tier.tierId), { locked: !canEnter(tier) }]"
      >
        <div class="tier-badge">{{ tierTag(tier.tierId) }}</div>
        <h4>{{ tier.tierName }}</h4>

        <div class="entry-box">
          <span>{{ Number(tier.entryBeans ?? 0) > 0 ? '入场预扣' : '免费畅玩' }}</span>
          <strong>{{ Number(tier.entryBeans ?? 0) > 0 ? String(tier.entryBeans) : 'FREE' }}</strong>
          <small v-if="Number(tier.entryBeans ?? 0) > 0">豆</small>
        </div>

        <ul class="tier-specs">
          <li><span>最低门槛</span><b>{{ Number(tier.minBeans ?? 0) > 0 ? `${tier.minBeans} 豆` : '无门槛' }}</b></li>
          <li><span>单局时长</span><b>{{ Math.round((tier.roundDurationSec ?? 180) / 60) }} 分钟（{{ tier.roundDurationSec }}s）</b></li>
          <li><span>地图规模</span><b>{{ tier.mapSize }} × {{ tier.mapSize }} · {{ tier.targetPlayerCount }} 人房</b></li>
          <li>
            <span>实时人气</span>
            <b class="queue-pill">排队 {{ tier.queueCount || 0 }} · 在玩 {{ tier.playingCount || 0 }}</b>
          </li>
        </ul>

        <p class="reward-desc">{{ tier.rewardDesc || '前 10 名赢取海量欢乐豆与宝箱掉落' }}</p>

        <div class="tier-actions">
          <button
            v-if="ballStore.matching && ballStore.matchingTierId === tier.tierId"
            class="btn danger full"
            @click="ballStore.cancelMatch()"
          >
            取消匹配（队列 {{ ballStore.matchingQueueCount }} 人）
          </button>
          <button
            v-else
            class="neon-btn full"
            :disabled="!canEnter(tier) || isBusyMatching"
            @click="enterTier(tier.tierId!)"
          >
            {{ enterButtonLabel(tier) }}
          </button>
        </div>
      </article>
    </div>

    <div v-if="needsBeans" class="bean-tip">
      <span>当前余额 <b>{{ String(gameStore.player?.beans ?? 0) }}</b> 豆，部分高阶场次未达入场门槛。</span>
      <div class="tip-links">
        <button class="btn sm primary" @click="$emit('gotoShop')">去商城补给</button>
        <button class="btn sm" @click="$emit('gotoTasks')">去任务赚豆</button>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import type { ProtoView } from '../../net/protoView'
import type { proto } from '../../proto/game_proto'
import { ITEM_ID_BALL_BOOST } from '../../config/itemCatalog'
import { useGameStore } from '../../stores/gameStore'
import { useDdzStore } from '../../stores/ddzStore'
import { useMjStore } from '../../stores/mjStore'
import { useMobaStore } from '../../stores/mobaStore'
import { useBallStore } from '../../stores/ballStore'
import { useItemStore } from '../../stores/itemStore'

const emit = defineEmits<{
  close: []
  gotoShop: []
  gotoTasks: []
}>()

const gameStore = useGameStore()
const ddzStore = useDdzStore()
const mjStore = useMjStore()
const mobaStore = useMobaStore()
const ballStore = useBallStore()
const itemStore = useItemStore()

const useVoucher = ref(false)

const myBeans = computed(() => Number(gameStore.player?.beans ?? 0))
const activeBoostMass = computed(() => Math.max(ballStore.pendingBallBoostMass, itemStore.pendingBallBoostMass))
const voucherCount = computed(() => Math.max(ballStore.boostVoucherCount, itemStore.getCount(ITEM_ID_BALL_BOOST)))
const isBusyMatching = computed(
  () => gameStore.matching || ddzStore.matching || mjStore.matching || mobaStore.matching || ballStore.matching,
)
const needsBeans = computed(() =>
  ballStore.tiers.some((t) => myBeans.value < Math.max(Number(t.minBeans ?? 0), Number(t.entryBeans ?? 0))),
)

function canEnter(tier: ProtoView<proto.IBallTierInfo>): boolean {
  const required = Math.max(Number(tier.minBeans ?? 0), Number(tier.entryBeans ?? 0))
  return myBeans.value >= required
}

function enterButtonLabel(tier: ProtoView<proto.IBallTierInfo>): string {
  const required = Math.max(Number(tier.minBeans ?? 0), Number(tier.entryBeans ?? 0))
  if (myBeans.value < required) return `需至少 ${required} 豆`
  if (isBusyMatching.value) return '正在其他队列中'
  return '立即开战'
}

function tierTag(tierId?: number | null): string {
  if (tierId === 1) return '零门槛休闲'
  if (tierId === 2) return '热门赏金'
  if (tierId === 3) return '巅峰王座'
  return '经典场'
}

function tierClass(tierId?: number | null): string {
  if (tierId === 2) return 'mid'
  if (tierId === 3) return 'high'
  return 'low'
}

function enterTier(tierId: number) {
  const shouldUseVoucher = activeBoostMass.value <= 0 && useVoucher.value && voucherCount.value > 0
  ballStore.startMatch(tierId, shouldUseVoucher)
  emit('close')
}

onMounted(() => {
  ballStore.requestTierList()
})
</script>

<style scoped>
.ball-tiers {
  color: #e2e8f0;
}
.tier-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 14px;
}
.tier-head small {
  color: #7dd3fc;
  letter-spacing: 0.1em;
  font-size: 12px;
}
.tier-head h3 {
  margin: 4px 0 0;
  font: 600 24px var(--display);
  color: #f0f9ff;
}
.head-right {
  display: flex;
  align-items: center;
  gap: 10px;
}
.free-counter {
  font-size: 12px;
  color: #bae6fd;
  background: rgba(14, 116, 144, 0.25);
  border: 1px solid rgba(56, 189, 248, 0.35);
  padding: 4px 10px;
  border-radius: 999px;
}
.free-counter b {
  color: #fde047;
}
.boost-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  padding: 10px 14px;
  margin-bottom: 14px;
  border-radius: 10px;
  background: linear-gradient(90deg, rgba(15, 23, 42, 0.85), rgba(30, 58, 138, 0.55));
  border: 1px solid rgba(56, 189, 248, 0.35);
  font-size: 13px;
}
.boost-active {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #86efac;
}
.boost-active b {
  color: #fde047;
}
.boost-check {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  color: #e0f2fe;
}
.boost-check.disabled {
  opacity: 0.65;
  cursor: not-allowed;
}
.boost-icon {
  font-size: 16px;
}
.voucher-count {
  margin-left: 8px;
  color: #93c5fd;
  font-size: 12px;
}
.status-text {
  color: #94a3b8;
  font-size: 14px;
}
.tier-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}
.tier-card {
  position: relative;
  border-radius: 12px;
  border: 1px solid rgba(56, 189, 248, 0.38);
  background: linear-gradient(165deg, rgba(12, 34, 54, 0.94), rgba(8, 18, 34, 0.97));
  padding: 16px 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.tier-card.mid {
  border-color: rgba(168, 85, 247, 0.55);
  background: linear-gradient(165deg, rgba(35, 22, 66, 0.95), rgba(14, 16, 36, 0.97));
}
.tier-card.high {
  border-color: rgba(245, 158, 11, 0.62);
  background: linear-gradient(165deg, rgba(58, 30, 18, 0.94), rgba(22, 16, 20, 0.97));
}
.tier-card.locked {
  opacity: 0.72;
}
.tier-badge {
  align-self: flex-start;
  font-size: 11px;
  padding: 2px 9px;
  border-radius: 999px;
  background: rgba(56, 189, 248, 0.16);
  color: #7dd3fc;
  border: 1px solid rgba(56, 189, 248, 0.38);
}
.tier-card.mid .tier-badge {
  background: rgba(168, 85, 247, 0.2);
  color: #d8b4fe;
  border-color: rgba(192, 132, 252, 0.45);
}
.tier-card.high .tier-badge {
  background: rgba(245, 158, 11, 0.2);
  color: #fcd34d;
  border-color: rgba(251, 191, 36, 0.48);
}
.tier-card h4 {
  margin: 0;
  font: 600 22px var(--display);
  color: #f8fafc;
}
.entry-box {
  display: flex;
  align-items: baseline;
  gap: 6px;
  padding: 8px 10px;
  border-radius: 8px;
  background: rgba(2, 6, 23, 0.55);
  border: 1px solid rgba(148, 163, 184, 0.2);
}
.entry-box span,
.entry-box small {
  font-size: 12px;
  color: #94a3b8;
}
.entry-box strong {
  font-size: 24px;
  color: #38bdf8;
  font-family: Georgia, serif;
}
.tier-card.mid .entry-box strong {
  color: #c084fc;
}
.tier-card.high .entry-box strong {
  color: #fbbf24;
}
.tier-specs {
  list-style: none;
  padding: 0;
  margin: 0;
  display: grid;
  gap: 6px;
  font-size: 12px;
}
.tier-specs li {
  display: flex;
  justify-content: space-between;
  color: #94a3b8;
}
.tier-specs b {
  color: #e2e8f0;
}
.queue-pill {
  color: #4ade80 !important;
}
.reward-desc {
  margin: 2px 0 0;
  padding: 7px 9px;
  border-radius: 8px;
  background: rgba(15, 23, 42, 0.65);
  font-size: 12px;
  line-height: 1.45;
  color: #cbd5e1;
}
.tier-actions {
  margin-top: auto;
  padding-top: 6px;
}
.neon-btn {
  border-radius: 8px;
  border: 1px solid #38bdf8;
  background: linear-gradient(100deg, #0284c7, #2563eb 55%, #7c3aed);
  color: #f8fafc;
  padding: 9px 14px;
  font: 700 15px var(--display);
  letter-spacing: 0.08em;
  cursor: pointer;
}
.neon-btn:hover:not(:disabled) {
  filter: brightness(1.12);
}
.neon-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.full {
  width: 100%;
}
.bean-tip {
  margin-top: 14px;
  padding: 10px 14px;
  border-radius: 8px;
  background: rgba(15, 23, 42, 0.85);
  border: 1px solid rgba(56, 189, 248, 0.3);
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  font-size: 13px;
  color: #cbd5e1;
}
.bean-tip b {
  color: #fde047;
}
.tip-links {
  display: flex;
  gap: 8px;
}
@media (max-width: 760px) {
  .tier-grid {
    grid-template-columns: 1fr;
  }
}
</style>
