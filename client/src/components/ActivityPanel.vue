<template>
  <div class="activity-panel">
    <template v-if="store.activityTabs.length">
      <nav aria-label="活动页签" class="tab-nav">
        <button
          v-for="tab in store.activityTabs"
          :key="tab.tabId!"
          class="tab"
          :aria-pressed="activeTabId === tab.tabId"
          @click="selectedTabId = tab.tabId!"
        >
          <span>{{ tab.name }}</span>
          <i v-if="tabHasReward(tab)" class="tab-dot" aria-hidden="true" />
        </button>
      </nav>

      <div v-if="activeTab" class="tab-body">
        <header class="tab-header">
          <div>
            <h3>{{ activeTab.name }}</h3>
            <small v-if="activeTab.subtitle">{{ activeTab.subtitle }}</small>
          </div>
          <span v-if="activeCloseTime > 0" class="countdown">距结束 {{ remainingText }}</span>
          <span v-else class="countdown">常驻开放</span>
        </header>

        <section
          v-for="activity in activeTab.activities"
          :key="activity.activityId!"
          class="activity-block"
        >
          <!-- 签到活动模板 -->
          <template v-if="activity.sign">
            <div class="sign-meta">
              <span>已开启第 <b>{{ activity.sign.currentDay }}</b> 天</span>
              <span>累计签到 <b>{{ activity.sign.signedCount }}</b> / {{ activity.sign.days?.length ?? 0 }} 天</span>
            </div>

            <!-- 累签宝箱进度条 -->
            <div v-if="activity.sign.milestones?.length" class="milestone-track">
              <div class="track-stage">
                <div class="track-bar">
                  <div class="track-fill" :style="{ width: `${milestoneProgressPercent(activity.sign)}%` }" />
                </div>
                <div class="track-nodes">
                  <div
                    v-for="(ms, idx) in activity.sign.milestones"
                    :key="ms.milestoneId!"
                    class="ms-node"
                    :class="{
                      reached: isMilestoneReached(activity.sign, ms),
                      claimable: isMilestoneClaimable(activity.sign, ms),
                      claimed: !!ms.claimed,
                    }"
                    :style="{ left: `${nodePercent(idx, activity.sign.milestones.length)}%` }"
                  >
                    <button
                      type="button"
                      class="chest-btn"
                      :disabled="store.claimingActivity || !isMilestoneClaimable(activity.sign, ms)"
                      @click="store.claimActivitySign(activity.activityId!, K.ActivitySignMilestone, ms.milestoneId!)"
                    >
                      <span class="chest-reward">{{ ms.rewardBeans }} 豆</span>
                      <span class="chest-icon" aria-hidden="true">
                        <svg v-if="ms.claimed" viewBox="0 0 48 44" fill="none">
                          <path d="M8 15L13 5C15 3.5 33 3.5 35 5L40 15H8Z" fill="#5e523a" stroke="#a6946c" stroke-width="1.8" stroke-linejoin="round" />
                          <path d="M9 15H39L37 22H11L9 15Z" fill="#231f18" stroke="#998761" stroke-width="1.5" stroke-linejoin="round" />
                          <rect x="8" y="20" width="32" height="19" rx="3" fill="#464d47" stroke="#9b8c68" stroke-width="1.8" />
                          <path d="M8 26H40" stroke="#8f805c" stroke-width="1.5" />
                          <rect x="20.5" y="22.5" width="7" height="7" rx="1.5" fill="#7c7055" stroke="#b6a47a" stroke-width="1.4" />
                        </svg>
                        <svg v-else viewBox="0 0 48 44" fill="none">
                          <path
                            d="M7 20C7 13.5 11 10 24 10C37 10 41 13.5 41 20H7Z"
                            :fill="isMilestoneClaimable(activity.sign, ms) ? '#b88635' : '#3b4e4c'"
                            :stroke="isMilestoneClaimable(activity.sign, ms) ? '#f7df9d' : '#7b8d84'"
                            stroke-width="1.8"
                            stroke-linejoin="round"
                          />
                          <rect
                            x="7"
                            y="20"
                            width="34"
                            height="19"
                            rx="3"
                            :fill="isMilestoneClaimable(activity.sign, ms) ? '#8d6224' : '#2a3d3f'"
                            :stroke="isMilestoneClaimable(activity.sign, ms) ? '#f7df9d' : '#7b8d84'"
                            stroke-width="1.8"
                          />
                          <path
                            d="M16 11V39M32 11V39"
                            :stroke="isMilestoneClaimable(activity.sign, ms) ? '#e8c16c' : '#5e736b'"
                            stroke-width="2"
                          />
                          <rect
                            x="20"
                            y="17.5"
                            width="8"
                            height="9.5"
                            rx="2"
                            :fill="isMilestoneClaimable(activity.sign, ms) ? '#fbe4a2' : '#657971'"
                            :stroke="isMilestoneClaimable(activity.sign, ms) ? '#6e4a14' : '#26383a'"
                            stroke-width="1.4"
                          />
                        </svg>
                      </span>
                      <span class="chest-tag">
                        {{ ms.claimed ? '已领取' : isMilestoneClaimable(activity.sign, ms) ? '可领取' : '待解锁' }}
                      </span>
                    </button>
                    <span class="node-dot" />
                    <span class="node-threshold">累签 {{ ms.needDays }} 天</span>
                  </div>
                </div>
              </div>
            </div>

            <!-- 每日签到卡片网格 -->
            <div class="sign-grid">
              <button
                v-for="item in activity.sign.days"
                :key="item.day!"
                type="button"
                class="sign-card"
                :class="{
                  grand: item.day === (activity.sign.days?.length ?? 7),
                  claimable: !!item.unlocked && !item.claimed,
                  claimed: !!item.claimed,
                  locked: !item.unlocked,
                }"
                :disabled="store.claimingActivity || !item.unlocked || !!item.claimed"
                @click="store.claimActivitySign(activity.activityId!, K.ActivitySignDay, item.day!)"
              >
                <span class="day-label">第 {{ item.day }} 天</span>
                <strong class="day-beans">+{{ item.rewardBeans }} 豆</strong>
                <span class="day-state">
                  {{ item.claimed ? '已签到' : item.unlocked ? '点击签到' : '未解锁' }}
                </span>
              </button>
            </div>
          </template>

          <!-- 定时吉时福利模板 -->
          <template v-else-if="activity.timeGift">
            <div class="time-gift-card" :class="{ claimed: !!activity.timeGift.claimed }">
              <div class="time-gift-copy">
                <h4>{{ activity.timeGift.title }}</h4>
                <p>{{ activity.timeGift.desc }}</p>
              </div>
              <div class="time-gift-reward">
                <strong>+{{ activity.timeGift.rewardBeans }} 豆</strong>
                <button
                  type="button"
                  class="btn time-gift-btn"
                  :disabled="store.claimingActivity || !!activity.timeGift.claimed"
                  @click="store.claimActivityTimeGift(activity.activityId!)"
                >
                  {{ activity.timeGift.claimed ? '本期已领取' : '立即领取' }}
                </button>
              </div>
            </div>
          </template>
        </section>
      </div>
    </template>

    <p v-else class="empty-tip" role="status">当前暂无进行中的活动</p>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { proto } from '../proto/game_proto'
import { useGameStore } from '../stores/gameStore'

const K = proto.ActivitySignKind
const store = useGameStore()
const selectedTabId = ref<number>(0)

const activeTabId = computed(() => {
  const tabs = store.activityTabs
  if (!tabs.length) {
    return 0
  }
  if (tabs.some(t => t.tabId === selectedTabId.value)) {
    return selectedTabId.value
  }
  return tabs[0].tabId ?? 0
})

const activeTab = computed(() => store.activityTabs.find(t => t.tabId === activeTabId.value) ?? null)

const activeCloseTime = computed(() => {
  const firstActivity = activeTab.value?.activities?.[0]
  return Number(firstActivity?.closeTime ?? 0)
})

const remainingText = computed(() => {
  const closeAt = activeCloseTime.value
  if (closeAt <= 0) {
    return ''
  }
  const totalSec = Math.max(0, Math.ceil((closeAt - store.serverTimeMillis) / 1000))
  const days = Math.floor(totalSec / 86400)
  const hours = Math.floor(totalSec / 3600) % 24
  const mins = Math.floor(totalSec / 60) % 60
  const secs = totalSec % 60
  const hhmmss = [hours, mins, secs].map(v => String(v).padStart(2, '0')).join(':')
  return days > 0 ? `${days}天 ${hhmmss}` : hhmmss
})

function tabHasReward(tab: { activities?: Array<{ sign?: { signedCount?: number | null; days?: Array<{ unlocked?: boolean | null; claimed?: boolean | null }> | null; milestones?: Array<{ needDays?: number | null; claimed?: boolean | null }> | null } | null; timeGift?: { claimed?: boolean | null } | null }> | null }): boolean {
  return !!tab.activities?.some(act => {
    if (act.timeGift && !act.timeGift.claimed) {
      return true
    }
    const sign = act.sign
    if (!sign) {
      return false
    }
    const signedCount = Number(sign.signedCount ?? 0)
    return !!sign.days?.some(d => d.unlocked && !d.claimed) ||
      !!sign.milestones?.some(m => !m.claimed && signedCount >= Number(m.needDays ?? 0))
  })
}

function nodePercent(index: number, count: number): number {
  if (!count) {
    return 0
  }
  return ((index + 1) / count) * 100
}

function isMilestoneReached(sign: { signedCount?: number | null }, ms: { needDays?: number | null }): boolean {
  return Number(sign.signedCount ?? 0) >= Number(ms.needDays ?? 0)
}

function isMilestoneClaimable(sign: { signedCount?: number | null }, ms: { claimed?: boolean | null; needDays?: number | null }): boolean {
  return !ms.claimed && isMilestoneReached(sign, ms)
}

function milestoneProgressPercent(sign: { signedCount?: number | null; milestones?: Array<{ needDays?: number | null }> | null }): number {
  const list = sign.milestones ?? []
  if (!list.length) {
    return 0
  }
  const value = Number(sign.signedCount ?? 0)
  if (value <= 0) {
    return 0
  }
  const segWidth = 100 / list.length
  let prev = 0
  for (let i = 0; i < list.length; i++) {
    const need = Number(list[i].needDays ?? 0)
    if (value <= need) {
      const span = Math.max(1, need - prev)
      const ratio = Math.max(0, Math.min(1, (value - prev) / span))
      return i * segWidth + ratio * segWidth
    }
    prev = need
  }
  return 100
}
</script>

<style scoped>
.activity-panel {
  display: grid;
  gap: 14px;
  color: #f1e8d2;
}

.tab-nav {
  display: flex;
  flex-wrap: wrap;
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

.tab[aria-pressed='true'] {
  background: #e2c58a;
  color: #233433;
  border-color: #e2c58a;
  font-weight: 600;
}

.tab-dot {
  position: absolute;
  top: 4px;
  right: 5px;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #d95a38;
  box-shadow: 0 0 0 1px #f8dca0;
}

.tab-body {
  display: grid;
  gap: 14px;
  border-top: 1px solid #586052;
  padding-top: 12px;
}

.tab-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.tab-header h3 {
  margin: 0 0 4px;
  font-size: 18px;
  color: #f4da9a;
}

.tab-header small {
  font-size: 12px;
  color: #b9cbc1;
}

.countdown {
  font-size: 12px;
  color: #dfcb9f;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.activity-block {
  display: grid;
  gap: 14px;
}

.sign-meta {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
  color: #c7d5cd;
}

.sign-meta b {
  color: #f4d892;
  font-size: 15px;
}

.milestone-track {
  background: linear-gradient(180deg, rgba(33, 60, 64, 0.72), rgba(22, 42, 46, 0.85));
  border: 1px solid #485e58;
  border-radius: 10px;
  padding: 14px 48px 12px 24px;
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

.ms-node {
  position: absolute;
  top: 0;
  transform: translateX(-50%);
  display: flex;
  flex-direction: column;
  align-items: center;
  width: 84px;
}

.chest-btn {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  padding: 2px 6px 4px;
  background: transparent;
  border: none;
  color: inherit;
  cursor: pointer;
  transition: transform 0.18s ease;
}

.chest-btn:disabled {
  cursor: default;
}

.ms-node.claimable .chest-btn:hover {
  transform: translateY(-2px) scale(1.06);
}

.chest-reward {
  font-size: 11px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 999px;
  background: rgba(17, 34, 38, 0.82);
  border: 1px solid #4c625c;
  color: #c7d4cc;
  white-space: nowrap;
}

.ms-node.claimable .chest-reward {
  background: rgba(235, 198, 118, 0.18);
  border-color: #ebc676;
  color: #f9e1a0;
}

.ms-node.claimed .chest-reward {
  opacity: 0.65;
}

.chest-icon {
  width: 42px;
  height: 38px;
}

.chest-icon svg {
  width: 100%;
  height: 100%;
  display: block;
}

.ms-node.claimable .chest-icon {
  filter: drop-shadow(0 0 8px rgba(247, 220, 146, 0.55));
}

.ms-node.claimed .chest-icon {
  opacity: 0.78;
}

.chest-tag {
  font-size: 10px;
  color: #90a69c;
}

.ms-node.claimable .chest-tag {
  color: #f6da8e;
  font-weight: 600;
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
}

.ms-node.reached .node-dot {
  background: #f5d88b;
  border-color: #fff1c2;
  box-shadow: 0 0 8px rgba(245, 216, 139, 0.75);
}

.ms-node.claimed .node-dot {
  background: #9f8a58;
  border-color: #d6c394;
  box-shadow: none;
}

.node-threshold {
  position: absolute;
  top: 100px;
  font-size: 11px;
  color: #a9bdb3;
  white-space: nowrap;
}

.ms-node.reached .node-threshold {
  color: #f2d895;
  font-weight: 600;
}

.sign-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 10px;
}

.sign-card {
  display: grid;
  gap: 6px;
  justify-items: center;
  padding: 12px 10px;
  border-radius: 8px;
  background: #1d3539;
  border: 1px solid #49605a;
  color: #e6dec8;
  cursor: pointer;
  transition: transform 0.16s ease, border-color 0.16s ease, box-shadow 0.16s ease;
}

.sign-card.grand {
  grid-column: span 2;
  background: linear-gradient(135deg, #274446, #32493f);
  border-color: #8f7e52;
}

.sign-card.claimable {
  border-color: #ebc676;
  background: linear-gradient(180deg, #2b4b4d, #203b3e);
  box-shadow: 0 0 12px rgba(235, 198, 118, 0.25);
}

.sign-card.claimable:hover {
  transform: translateY(-2px);
}

.sign-card.claimed {
  opacity: 0.65;
  cursor: default;
}

.sign-card.locked {
  opacity: 0.72;
  cursor: default;
}

.day-label {
  font-size: 12px;
  color: #b8cac0;
}

.day-beans {
  font-size: 18px;
  color: #f4d892;
}

.day-state {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(15, 31, 34, 0.65);
  color: #b4c6bc;
}

.sign-card.claimable .day-state {
  background: #e2c58a;
  color: #1e2f2e;
  font-weight: 600;
}

.time-gift-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 18px;
  padding: 20px 22px;
  border-radius: 10px;
  background: linear-gradient(135deg, rgba(40, 72, 74, 0.88), rgba(24, 46, 50, 0.92));
  border: 1px solid #d5b473;
  box-shadow: 0 0 18px rgba(235, 198, 118, 0.16);
}

.time-gift-card.claimed {
  border-color: #4f665f;
  box-shadow: none;
  opacity: 0.82;
}

.time-gift-copy {
  display: grid;
  gap: 6px;
}

.time-gift-copy h4 {
  margin: 0;
  font-size: 18px;
  color: #f6dc99;
}

.time-gift-copy p {
  margin: 0;
  font-size: 13px;
  line-height: 1.5;
  color: #c5d4cb;
}

.time-gift-reward {
  display: grid;
  justify-items: end;
  gap: 10px;
  flex-shrink: 0;
}

.time-gift-reward strong {
  font-size: 26px;
  color: #f8df9c;
  line-height: 1;
}

.time-gift-btn {
  min-width: 104px;
}

.empty-tip {
  text-align: center;
  padding: 24px 0;
  color: #a7bab0;
  font-size: 14px;
  margin: 0;
}

@media (max-width: 560px) {
  .sign-grid {
    grid-template-columns: repeat(2, 1fr);
  }

  .sign-card.grand {
    grid-column: span 2;
  }

  .milestone-track {
    padding: 12px 32px 10px 14px;
  }
}
</style>
