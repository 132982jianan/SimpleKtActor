<template>
  <div class="task-panel">
    <nav aria-label="任务周期">
      <button
        v-for="tab in tabs"
        :key="tab.period"
        class="tab"
        :aria-pressed="period === tab.period"
        @click="period = tab.period"
      >
        {{ tab.name }}
        <span v-if="hasTabClaimable(tab.period)" class="tab-dot" aria-label="有可领取奖励" />
      </button>
    </nav>

    <template v-if="page">
      <div class="summary">
        <div class="activity-score">
          <small>{{ period === P.TaskDaily ? '今日' : '本周' }}活跃度</small>
          <strong>{{ currentActivity }}</strong>
          <span v-if="maxThreshold > 0" class="activity-max">/ {{ maxThreshold }}</span>
        </div>
        <div class="actions">
          <small>距刷新 {{ remaining }}</small>
          <button
            class="btn"
            :class="{ claimable: canClaim && !busy }"
            :disabled="busy || !canClaim"
            @click="store.claimTask(page, K.TaskClaimAll)"
          >
            一键领取
          </button>
        </div>
      </div>

      <section v-if="tiers.length" aria-label="活跃度奖励进度" class="activity-track">
        <div class="track-stage">
          <div class="track-bar" role="progressbar" :aria-valuenow="currentActivity" :aria-valuemin="0" :aria-valuemax="maxThreshold">
            <div class="track-fill" :style="{ width: `${progressPercent}%` }" />
          </div>

          <div class="track-nodes">
            <div
              v-for="(tier, idx) in tiers"
              :key="tier.tierId!"
              class="tier-node"
              :class="{
                reached: isTierReached(tier),
                claimable: isTierClaimable(tier),
                claimed: !!tier.claimed,
              }"
              :style="{ left: `${nodePercent(idx)}%` }"
            >
              <button
                type="button"
                class="chest-btn"
                :disabled="busy || !isTierClaimable(tier)"
                :title="tierTooltip(tier)"
                @click="store.claimTask(page, K.TaskClaimTier, tier.tierId!)"
              >
                <span class="chest-reward">{{ tier.beans }} 豆</span>
                <span class="chest-icon" aria-hidden="true">
                  <!-- 已领取：开盖宝箱 -->
                  <svg v-if="tier.claimed" viewBox="0 0 48 44" fill="none">
                    <!-- 掀开的箱盖 -->
                    <path d="M8 15L13 5C15 3.5 33 3.5 35 5L40 15H8Z" fill="#5e523a" stroke="#a6946c" stroke-width="1.8" stroke-linejoin="round" />
                    <path d="M13 8H35" stroke="#c7b281" stroke-width="1.3" stroke-linecap="round" opacity="0.65" />
                    <!-- 箱体内腔 -->
                    <path d="M9 15H39L37 22H11L9 15Z" fill="#231f18" stroke="#998761" stroke-width="1.5" stroke-linejoin="round" />
                    <!-- 箱身 -->
                    <rect x="8" y="20" width="32" height="19" rx="3" fill="#464d47" stroke="#9b8c68" stroke-width="1.8" />
                    <path d="M8 26H40" stroke="#8f805c" stroke-width="1.5" />
                    <rect x="20.5" y="22.5" width="7" height="7" rx="1.5" fill="#7c7055" stroke="#b6a47a" stroke-width="1.4" />
                    <!-- 轻微散落微光 -->
                    <circle cx="24" cy="13" r="1.5" fill="#e2c58a" opacity="0.55" />
                  </svg>
                  <!-- 未领取（待解锁 / 可领取）：合盖宝箱 -->
                  <svg v-else viewBox="0 0 48 44" fill="none">
                    <ellipse v-if="isTierClaimable(tier)" cx="24" cy="24" rx="20" ry="15" :fill="`url(#chestGlow-${tier.tierId})`" />
                    <!-- 箱盖 -->
                    <path
                      d="M7 20C7 13.5 11 10 24 10C37 10 41 13.5 41 20H7Z"
                      :fill="isTierClaimable(tier) ? '#b88635' : '#3b4e4c'"
                      :stroke="isTierClaimable(tier) ? '#f7df9d' : '#7b8d84'"
                      stroke-width="1.8"
                      stroke-linejoin="round"
                    />
                    <!-- 箱盖竖向包边 -->
                    <path
                      d="M16 11V20M32 11V20"
                      :stroke="isTierClaimable(tier) ? '#f4d586' : '#6f8279'"
                      stroke-width="2"
                      stroke-linecap="round"
                    />
                    <!-- 箱身 -->
                    <rect
                      x="7"
                      y="20"
                      width="34"
                      height="19"
                      rx="3"
                      :fill="isTierClaimable(tier) ? '#8d6224' : '#2a3d3f'"
                      :stroke="isTierClaimable(tier) ? '#f7df9d' : '#7b8d84'"
                      stroke-width="1.8"
                    />
                    <!-- 竖向金属箍 -->
                    <path
                      d="M16 20V39M32 20V39"
                      :stroke="isTierClaimable(tier) ? '#e8c16c' : '#5e736b'"
                      stroke-width="2"
                    />
                    <!-- 中央锁扣 -->
                    <rect
                      x="20"
                      y="17.5"
                      width="8"
                      height="9.5"
                      rx="2"
                      :fill="isTierClaimable(tier) ? '#fbe4a2' : '#657971'"
                      :stroke="isTierClaimable(tier) ? '#6e4a14' : '#26383a'"
                      stroke-width="1.4"
                    />
                    <circle cx="24" cy="22.3" r="1.4" :fill="isTierClaimable(tier) ? '#6e4a14' : '#26383a'" />
                    <defs>
                      <radialGradient :id="`chestGlow-${tier.tierId}`" cx="0" cy="0" r="1" gradientUnits="userSpaceOnUse" gradientTransform="translate(24 24) rotate(90) scale(15 20)">
                        <stop stop-color="#f7dc92" stop-opacity="0.55" />
                        <stop offset="1" stop-color="#f7dc92" stop-opacity="0" />
                      </radialGradient>
                    </defs>
                  </svg>
                </span>
                <span class="chest-tag">
                  {{ tier.claimed ? '已领取' : isTierClaimable(tier) ? '可领取' : '待解锁' }}
                </span>
              </button>

              <span class="node-dot" />
              <span class="node-threshold">{{ tier.threshold }}</span>
            </div>
          </div>
        </div>
      </section>

      <ul class="task-list">
        <li
          v-for="item in page.items"
          :key="item.taskId!"
          :class="{ claimable: isItemClaimable(item), done: !!item.claimed }"
        >
          <div class="details">
            <b>{{ item.name }}</b>
            <small>{{ item.beans }} 豆 · {{ item.activity }} 活跃度</small>
          </div>
          <span class="progress">{{ item.progress }} / {{ item.target }}</span>
          <button
            class="btn"
            :class="{ claimable: isItemClaimable(item) && !busy }"
            :disabled="busy || !isItemClaimable(item)"
            @click="store.claimTask(page, K.TaskClaimItem, item.taskId!)"
          >
            {{ item.claimed ? '已领取' : isItemClaimable(item) ? '可领取' : '进行中' }}
          </button>
        </li>
      </ul>
    </template>
    <p v-else role="status">正在读取任务清单…</p>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { proto } from '../proto/game_proto'
import { useGameStore } from '../stores/gameStore'

const P = proto.TaskPeriod
const K = proto.TaskClaimKind
const tabs = [
  { period: P.TaskDaily, name: '日常任务' },
  { period: P.TaskWeekly, name: '周常任务' },
]

const period = ref(P.TaskDaily)
const store = useGameStore()
const page = computed(() => store.taskPages.find(entry => entry.period === period.value))
const tiers = computed(() => page.value?.tiers ?? [])
const currentActivity = computed(() => Number(page.value?.activity ?? 0))
const maxThreshold = computed(() => {
  const list = tiers.value
  return list.length ? Number(list[list.length - 1].threshold ?? 0) : 0
})

const seconds = computed(() => Math.max(0, Math.ceil((Number(page.value?.expiresAt ?? 0) - store.serverTimeMillis) / 1000)))
const busy = computed(() => store.claimingTask || !seconds.value)
const remaining = computed(() => {
  const time = seconds.value
  return (time >= 86400 ? Math.floor(time / 86400) + '天 ' : '') +
    [Math.floor(time / 3600) % 24, Math.floor(time / 60) % 60, time % 60]
      .map(v => String(v).padStart(2, '0'))
      .join(':')
})

const canClaim = computed(() =>
  page.value?.items?.some(t => !t.claimed && Number(t.progress) >= Number(t.target)) ||
  tiers.value.some(t => isTierClaimable(t)),
)

function nodePercent(index: number): number {
  const count = tiers.value.length
  if (!count) {
    return 0
  }
  return ((index + 1) / count) * 100
}

// 分段线性映射：每个宝箱均匀排布在进度条节点上，填充宽度在相邻档位间平滑推进并精准停在对应节点。
const progressPercent = computed(() => {
  const list = tiers.value
  if (!list.length) {
    return 0
  }
  const value = currentActivity.value
  if (value <= 0) {
    return 0
  }
  const segWidth = 100 / list.length
  let prevThreshold = 0
  for (let i = 0; i < list.length; i++) {
    const threshold = Number(list[i].threshold ?? 0)
    if (value <= threshold) {
      const span = Math.max(1, threshold - prevThreshold)
      const ratio = Math.max(0, Math.min(1, (value - prevThreshold) / span))
      return i * segWidth + ratio * segWidth
    }
    prevThreshold = threshold
  }
  return 100
})

function isTierReached(tier: { threshold?: number | null }): boolean {
  return currentActivity.value >= Number(tier.threshold ?? 0)
}

function isTierClaimable(tier: { claimed?: boolean | null; threshold?: number | null }): boolean {
  return !tier.claimed && isTierReached(tier)
}

function isItemClaimable(item: { claimed?: boolean | null; progress?: number | string | null; target?: number | string | null }): boolean {
  return !item.claimed && Number(item.progress) >= Number(item.target)
}

function hasTabClaimable(tabPeriod: proto.TaskPeriod): boolean {
  const targetPage = store.taskPages.find(entry => entry.period === tabPeriod)
  if (!targetPage) {
    return false
  }
  const activity = Number(targetPage.activity ?? 0)
  return !!targetPage.items?.some(item => isItemClaimable(item)) ||
    !!targetPage.tiers?.some(tier => !tier.claimed && activity >= Number(tier.threshold ?? 0))
}

function tierTooltip(tier: { claimed?: boolean | null; threshold?: number | null; beans?: number | null }): string {
  const status = tier.claimed ? '已领取' : isTierReached(tier) ? '点击领取' : '待解锁'
  return `${tier.threshold} 活跃度 · ${tier.beans} 豆（${status}）`
}
</script>

<style scoped>
.task-panel {
  display: grid;
  gap: 14px;
  color: #f1e8d2;
}

.task-panel nav {
  display: flex;
  gap: 8px;
}

.tab {
  position: relative;
  background: #213c40;
  color: #d7e1db;
  border: 1px solid #52665d;
  border-radius: 6px;
  cursor: pointer;
  padding: 8px 18px;
}

.tab-dot {
  position: absolute;
  top: -4px;
  right: -4px;
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: #ff5b36;
  border: 2px solid #162b2d;
  box-shadow: 0 0 8px rgba(255, 91, 54, 0.85);
}

.tab[aria-pressed='true'] {
  background: #e2c58a;
  color: #233433;
  border-color: #e2c58a;
}

.summary,
.actions,
.task-list li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.summary {
  border-top: 1px solid #586052;
  padding-top: 12px;
}

.activity-score {
  display: flex;
  align-items: baseline;
  gap: 6px;
}

.activity-score strong {
  font: 32px var(--display);
  color: #f2d895;
  margin-left: 4px;
  line-height: 1;
}

.activity-max {
  font-size: 13px;
  color: #9bb1a6;
}

.task-panel small,
.task-panel p {
  font-size: 12px;
  color: #c0cfc4;
}

.task-panel p {
  margin: 0;
}

/* 活跃度进度条与宝箱区域 */
.activity-track {
  background: linear-gradient(180deg, rgba(33, 60, 64, 0.72), rgba(22, 42, 46, 0.85));
  border: 1px solid #485e58;
  border-radius: 10px;
  padding: 14px 44px 12px 24px;
}

.track-stage {
  position: relative;
  height: 122px;
}

.track-bar {
  position: absolute;
  left: 0;
  right: 0;
  top: 84px;
  height: 10px;
  border-radius: 999px;
  background: #14272b;
  border: 1px solid #3f5854;
  overflow: hidden;
  box-shadow: inset 0 1px 3px rgba(0, 0, 0, 0.45);
}

.track-fill {
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, #b88a3c 0%, #e7c87e 65%, #fae5a8 100%);
  box-shadow: 0 0 10px rgba(242, 216, 149, 0.55);
  transition: width 0.35s ease;
}

.track-nodes {
  position: absolute;
  inset: 0;
}

.tier-node {
  position: absolute;
  top: 0;
  transform: translateX(-50%);
  display: flex;
  flex-direction: column;
  align-items: center;
  width: 78px;
}

.chest-btn {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  padding: 2px 6px 4px;
  background: transparent;
  border: none;
  border-radius: 8px;
  color: inherit;
  cursor: pointer;
  transition: transform 0.18s ease, opacity 0.18s ease;
}

.chest-btn:disabled {
  cursor: default;
}

.tier-node.claimable .chest-btn:hover {
  transform: translateY(-2px) scale(1.06);
}

.chest-reward {
  font-size: 11px;
  font-weight: 600;
  line-height: 1.2;
  padding: 1px 6px;
  border-radius: 999px;
  background: rgba(17, 34, 38, 0.82);
  border: 1px solid #4c625c;
  color: #c7d4cc;
  white-space: nowrap;
}

.tier-node.claimable .chest-reward {
  background: rgba(235, 198, 118, 0.18);
  border-color: #ebc676;
  color: #f9e1a0;
}

.tier-node.claimed .chest-reward {
  opacity: 0.65;
  color: #9cb0a5;
}

.chest-icon {
  width: 42px;
  height: 38px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.chest-icon svg {
  width: 100%;
  height: 100%;
  display: block;
}

.tier-node.claimable .chest-icon {
  animation: chest-wiggle 2.2s ease-in-out infinite;
  filter: drop-shadow(0 0 8px rgba(247, 220, 146, 0.55));
}

.tier-node.claimed .chest-icon {
  opacity: 0.78;
}

.chest-tag {
  font-size: 10px;
  line-height: 1.1;
  color: #90a69c;
}

.tier-node.claimable .chest-tag {
  color: #f6da8e;
  font-weight: 600;
}

.tier-node.claimed .chest-tag {
  color: #8ca097;
}

.node-dot {
  position: absolute;
  top: 82px;
  width: 14px;
  height: 14px;
  border-radius: 50%;
  background: #1b3135;
  border: 2px solid #587169;
  box-sizing: border-box;
  transition: border-color 0.25s ease, background 0.25s ease, box-shadow 0.25s ease;
}

.tier-node.reached .node-dot {
  background: #f5d88b;
  border-color: #fff1c2;
  box-shadow: 0 0 8px rgba(245, 216, 139, 0.75);
}

.tier-node.claimed .node-dot {
  background: #9f8a58;
  border-color: #d6c394;
  box-shadow: none;
}

.node-threshold {
  position: absolute;
  top: 100px;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  color: #a9bdb3;
}

.tier-node.reached .node-threshold {
  color: #f2d895;
  font-weight: 600;
}

@keyframes chest-wiggle {
  0%, 72%, 100% {
    transform: rotate(0deg) scale(1);
  }
  78% {
    transform: rotate(-6deg) scale(1.06);
  }
  84% {
    transform: rotate(6deg) scale(1.06);
  }
  90% {
    transform: rotate(-4deg) scale(1.04);
  }
  95% {
    transform: rotate(3deg) scale(1.02);
  }
}

.task-list {
  list-style: none;
  margin: 0;
  padding: 0;
}

.task-list li {
  padding: 11px 10px;
  border-bottom: 1px solid #435956;
  border-left: 3px solid transparent;
  border-radius: 6px;
  transition: background 0.2s ease, border-color 0.2s ease;
}

.task-list li.claimable {
  background: linear-gradient(90deg, rgba(243, 206, 116, 0.16), rgba(243, 206, 116, 0.04));
  border-left-color: #f4cf73;
  box-shadow: inset 0 0 0 1px rgba(244, 207, 115, 0.22);
}

.task-list li.claimable .progress {
  color: #ffe394;
  font-weight: 700;
}

.task-list li.done {
  opacity: 0.72;
}

.task-list li:last-child {
  border-bottom: none;
}

.details {
  display: grid;
  gap: 4px;
  flex: 1;
}

.progress {
  font-variant-numeric: tabular-nums;
  color: #dbceb0;
  font-size: 13px;
}

.task-list :disabled {
  cursor: default;
}

.btn:disabled {
  opacity: 0.52;
}

.btn {
  white-space: nowrap;
  min-width: 74px;
}

.btn.claimable {
  background: linear-gradient(180deg, #fae094 0%, #e0a93e 55%, #c58822 100%);
  color: #2b1803;
  border: 1px solid #fff0be;
  font-weight: 700;
  box-shadow: 0 0 14px rgba(245, 205, 107, 0.55), inset 0 1px 0 rgba(255, 255, 255, 0.55);
  animation: claim-pulse 1.8s ease-in-out infinite;
}

.btn.claimable:hover {
  filter: brightness(1.08);
  transform: translateY(-1px);
}

@keyframes claim-pulse {
  0%, 100% {
    box-shadow: 0 0 10px rgba(245, 205, 107, 0.45), inset 0 1px 0 rgba(255, 255, 255, 0.55);
  }
  50% {
    box-shadow: 0 0 18px rgba(255, 223, 128, 0.85), inset 0 1px 0 rgba(255, 255, 255, 0.75);
  }
}

@media (max-width: 500px) {
  .actions {
    align-items: end;
    flex-direction: column;
    gap: 4px;
  }

  .details b {
    font-size: 14px;
  }

  .summary {
    align-items: end;
  }

  .activity-track {
    padding: 12px 30px 10px 14px;
  }

  .tier-node {
    width: 64px;
  }

  .chest-icon {
    width: 36px;
    height: 32px;
  }

  .task-list li {
    gap: 7px;
  }
}
</style>
