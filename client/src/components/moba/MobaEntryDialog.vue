<template>
  <section class="moba-entry">
    <header class="entry-head">
      <div>
        <small>5V5 HERO CANYON · 20HZ 确定性帧同步</small>
        <h3>选择英雄峡谷对战模式</h3>
      </div>
      <div class="queue-pill">
        <span class="dot"></span>
        5v5 真人排队中：<b>{{ moba.pvpQueueSize }} / 10</b>
      </div>
    </header>

    <div v-if="moba.entryActionLoading" class="entry-loading-banner" role="status">
      <span class="spinner"></span>
      <span>{{ loadingLabel }}</span>
    </div>

    <div class="mode-cards">
      <!-- 模式 1：快速人机 -->
      <article class="mode-card bot-card">
        <div class="card-badge">单人秒开 · 1 真人 + 9 AI</div>
        <h4>快速人机对战</h4>
        <p class="mode-desc">
          单人随时秒开 5v5 峡谷实战！4 名友方 AI 协同对线打团，对抗 5 名敌方智能 AI，完整支持 25s 盲选、3D 写实峡谷、随时认输与 72h 帧同步回放。
        </p>

        <div class="diff-row">
          <span>AI 难度</span>
          <div class="diff-btns">
            <button
              v-for="opt in diffOptions"
              :key="opt.value"
              class="diff-btn"
              :class="{ active: selectedDiff === opt.value }"
              @click="selectedDiff = opt.value"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>

        <div class="reward-row">
          <span>免费入场</span>
          <span class="highlight">
            胜局鼓励 +30 豆（今日剩余 {{ moba.botRewardRemaining }} / 3 次）
          </span>
        </div>

        <button class="btn primary action-btn" :disabled="busy || moba.matching" @click="onStartBot">
          <span v-if="moba.entryActionLoading === 'bot'" class="spinner sm"></span>
          {{ moba.entryActionLoading === 'bot' ? '正在创建人机局…' : '立即秒开人机局 ›' }}
        </button>
      </article>

      <!-- 模式 2：好友约战 -->
      <article class="mode-card custom-card">
        <div class="card-badge">2~10 人邀友开黑 / 内战</div>
        <h4>好友约战房</h4>
        <p class="mode-desc">
          创建 10 座备战厅，自由选择蓝/红阵营分路席位，一键弹窗邀请在线好友或输入房号加入，空位开战时自动补齐对应难度 AI！
        </p>

        <div class="custom-join-row">
          <input
            v-model.trim="joinLobbyInput"
            class="input lobby-input"
            placeholder="输入好友约战房号加入..."
            @keyup.enter="onJoinCustom"
          />
          <button class="btn" :disabled="!joinLobbyInput || busy || moba.matching" @click="onJoinCustom">
            {{ moba.entryActionLoading === 'custom_join' ? '加入中…' : '凭房号加入' }}
          </button>
        </div>

        <div class="reward-row">
          <span>免费入场 · 不计排位分</span>
          <span>完整 72h 帧同步回放</span>
        </div>

        <button class="btn success action-btn" :disabled="busy || moba.matching" @click="onCreateCustom">
          <span v-if="moba.entryActionLoading === 'custom_create'" class="spinner sm"></span>
          {{ moba.entryActionLoading === 'custom_create' ? '正在创建约战房…' : '创建好友约战房 ›' }}
        </button>
      </article>

      <!-- 模式 3：5v5 真人公共匹配 -->
      <article class="mode-card pvp-card">
        <div class="card-badge">竞技排位 · 10 人巅峰对决</div>
        <h4>5v5 真人公共匹配</h4>
        <p class="mode-desc">
          公平竞技 5v5 峡谷排位！开局预扣 {{ pvpMode?.entryFeeBeans ?? 50 }} 豆，胜方每人赢得 {{ pvpMode?.winRewardBeans ?? 90 }} 豆与 +{{ pvpMode?.scoreWinDelta ?? 25 }} 积分，MVP 额外 +{{ pvpMode?.mvpBonusScore ?? 10 }} 积分！
        </p>

        <div class="pvp-stats">
          <div>
            <small>入场预扣</small>
            <strong>{{ pvpMode?.entryFeeBeans ?? 50 }} 豆</strong>
          </div>
          <div>
            <small>胜方奖励</small>
            <strong class="gold">+{{ pvpMode?.winRewardBeans ?? 90 }} 豆</strong>
          </div>
          <div>
            <small>排位积分</small>
            <strong>+{{ pvpMode?.scoreWinDelta ?? 25 }} / {{ pvpMode?.scoreLoseDelta ?? -15 }}</strong>
          </div>
        </div>

        <div class="reward-row">
          <span>匹配超时 45s 满 2 人自动补 AI 开战</span>
          <span>取消全额退豆</span>
        </div>

        <button
          v-if="moba.matching"
          class="btn danger action-btn"
          @click="moba.cancelPvpMatch()"
        >
          取消 5v5 匹配（{{ moba.pvpQueueSize }} / 10）
        </button>
        <button
          v-else
          class="btn warn action-btn"
          :disabled="busy"
          @click="onStartPvp"
        >
          <span v-if="moba.entryActionLoading === 'pvp'" class="spinner sm"></span>
          {{ moba.entryActionLoading === 'pvp' ? '正在进入匹配队列…' : `开始 5v5 匹配（${pvpMode?.entryFeeBeans ?? 50} 豆） ›` }}
        </button>
      </article>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { proto } from '../../proto/game_proto'
import { useMobaStore } from '../../stores/mobaStore'

const emit = defineEmits<{ close: [] }>()
const moba = useMobaStore()

const diffOptions = [
  { value: proto.MobaAiDifficulty.MobaAiEasy, label: '简单' },
  { value: proto.MobaAiDifficulty.MobaAiNormal, label: '普通' },
  { value: proto.MobaAiDifficulty.MobaAiHard, label: '困难' },
]

const selectedDiff = ref<proto.MobaAiDifficulty>(proto.MobaAiDifficulty.MobaAiNormal)
const joinLobbyInput = ref('')
const busy = computed(() => moba.entryActionLoading !== '')
const loadingLabel = computed(() => {
  switch (moba.entryActionLoading) {
    case 'bot':
      return '正在分配峡谷房间与 9 名 AI 对手，请稍候…'
    case 'custom_create':
      return '正在创建好友约战备战厅，请稍候…'
    case 'custom_join':
      return '正在进入好友约战备战厅，请稍候…'
    case 'pvp':
      return '正在校验入场豆并加入 5v5 公共匹配队列…'
    default:
      return ''
  }
})

const pvpMode = computed(() =>
  moba.modes.find((m) => m.modeType === proto.MobaModeType.MobaModePvpMatch),
)

function onStartBot() {
  moba.startBotGame(selectedDiff.value)
}

function onCreateCustom() {
  moba.createCustomLobby(selectedDiff.value)
}

function onJoinCustom() {
  if (!joinLobbyInput.value) return
  moba.joinCustomLobby(joinLobbyInput.value)
}

function onStartPvp() {
  moba.startPvpMatch()
}

// 建房成功进入房间态或成功进入匹配队列后自动关闭入口弹窗
watch(
  () => [moba.phase, moba.matching] as const,
  ([phase, matching]) => {
    if (phase !== 'idle' || matching) {
      emit('close')
    }
  },
)

onMounted(() => {
  moba.requestModeInfo()
})
</script>

<style scoped>
.moba-entry {
  display: grid;
  gap: 16px;
  color: #e2e8f0;
}
.entry-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.entry-head small {
  color: #93c5fd;
  letter-spacing: 0.14em;
  font-size: 11px;
}
.entry-head h3 {
  margin: 4px 0 0;
  font-size: 22px;
  color: #fef3c7;
}
.queue-pill {
  display: flex;
  align-items: center;
  gap: 8px;
  background: rgba(15, 23, 42, 0.85);
  border: 1px solid rgba(56, 189, 248, 0.45);
  padding: 6px 14px;
  border-radius: 999px;
  font-size: 13px;
}
.queue-pill .dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #38bdf8;
  box-shadow: 0 0 8px #38bdf8;
}
.mode-cards {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}
.mode-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 18px;
  border-radius: 12px;
  background: linear-gradient(160deg, rgba(15, 29, 44, 0.94), rgba(10, 18, 30, 0.98));
  border: 1px solid rgba(148, 163, 184, 0.3);
}
.bot-card {
  border-color: rgba(56, 189, 248, 0.55);
}
.custom-card {
  border-color: rgba(52, 211, 153, 0.55);
}
.pvp-card {
  border-color: rgba(245, 158, 11, 0.65);
}
.card-badge {
  align-self: flex-start;
  font-size: 11px;
  padding: 3px 10px;
  border-radius: 999px;
  background: rgba(56, 189, 248, 0.16);
  color: #bae6fd;
  border: 1px solid rgba(56, 189, 248, 0.35);
}
.custom-card .card-badge {
  background: rgba(16, 185, 129, 0.16);
  color: #a7f3d0;
  border-color: rgba(16, 185, 129, 0.35);
}
.pvp-card .card-badge {
  background: rgba(245, 158, 11, 0.18);
  color: #fde68a;
  border-color: rgba(245, 158, 11, 0.4);
}
.mode-card h4 {
  margin: 0;
  font-size: 19px;
  color: #fff7ed;
}
.mode-desc {
  margin: 0;
  font-size: 13px;
  line-height: 1.55;
  color: #cbd5e1;
  min-height: 62px;
}
.diff-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 13px;
  color: #cbd5e1;
}
.diff-btns {
  display: flex;
  gap: 6px;
}
.diff-btn {
  background: #1e293b;
  color: #cbd5e1;
  border: 1px solid #334155;
  border-radius: 6px;
  padding: 4px 10px;
  font-size: 12px;
  cursor: pointer;
}
.diff-btn.active {
  background: #0284c7;
  color: #fff;
  border-color: #38bdf8;
}
.custom-join-row {
  display: flex;
  gap: 6px;
}
.lobby-input {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  padding: 6px 10px;
}
.pvp-stats {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
  background: rgba(15, 23, 42, 0.7);
  border-radius: 8px;
  padding: 8px;
  text-align: center;
}
.pvp-stats small {
  display: block;
  font-size: 11px;
  color: #94a3b8;
}
.pvp-stats strong {
  font-size: 14px;
  color: #f8fafc;
}
.pvp-stats strong.gold {
  color: #fbbf24;
}
.reward-row {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12px;
  color: #94a3b8;
}
.reward-row .highlight {
  color: #fde047;
}
.action-btn {
  margin-top: auto;
  width: 100%;
  padding: 10px 14px;
  font-size: 14px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
}
.entry-loading-banner {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 14px;
  border-radius: 10px;
  background: rgba(14, 165, 233, 0.16);
  border: 1px solid rgba(56, 189, 248, 0.5);
  color: #e0f2fe;
  font-size: 13px;
}
.spinner {
  width: 16px;
  height: 16px;
  border: 2px solid rgba(255, 255, 255, 0.3);
  border-top-color: #38bdf8;
  border-radius: 50%;
  animation: moba-spin 0.75s linear infinite;
  flex-shrink: 0;
}
.spinner.sm {
  width: 13px;
  height: 13px;
  border-top-color: #ffffff;
}
@keyframes moba-spin {
  to {
    transform: rotate(360deg);
  }
}
@media (max-width: 820px) {
  .mode-cards {
    grid-template-columns: 1fr;
  }
}
</style>
