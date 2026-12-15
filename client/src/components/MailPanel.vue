<template>
  <section class="mail-panel">
    <div class="mail-toolbar">
      <div class="mail-tabs">
        <button :class="{ active: filter === 'all' }" @click="filter = 'all'">
          全部 ({{ mailStore.mails.length }}/{{ mailStore.maxInboxCount }})
        </button>
        <button :class="{ active: filter === 'marked' }" @click="filter = 'marked'">
          ★ 收藏 ({{ markedCount }})
        </button>
      </div>
      <div class="mail-actions">
        <button class="btn primary sm" :disabled="mailStore.busy || mailStore.unclaimedCount === 0" @click="mailStore.claimMails([])">
          一键领取 ({{ mailStore.unclaimedCount }})
        </button>
        <button class="btn danger sm" :disabled="mailStore.busy" @click="mailStore.deleteMails([])">
          一键删已读
        </button>
        <button class="btn sm" @click="mailStore.requestList()">刷新</button>
      </div>
    </div>

    <div class="mail-body">
      <aside class="mail-list">
        <div v-if="mailStore.loading" class="empty-tip">正在加载邮件…</div>
        <div v-else-if="!filteredMails.length" class="empty-tip">当前暂无邮件</div>
        <button
          v-for="m in filteredMails"
          :key="String(m.mailId)"
          class="mail-row"
          :class="{
            selected: selectedId === String(m.mailId),
            unread: !isMailRead(m),
          }"
          @click="selectMail(m)"
        >
          <div class="row-top">
            <span class="row-title">
              <em v-if="!isMailRead(m)" class="dot-unread">●</em>
              <em v-if="isMailMarked(m)" class="star">★</em>
              <em v-if="isMailLocked(m)" class="lock">🔒</em>
              {{ m.title }}
            </span>
            <span v-if="hasClaimableReward(m)" class="tag-reward">有附件</span>
          </div>
          <div class="row-meta">
            <span>{{ formatTime(m.createdAtMs) }}</span>
            <span>{{ remainDaysText(m.expireAtMs) }}</span>
          </div>
        </button>
      </aside>

      <article class="mail-detail">
        <div v-if="!selectedMail" class="empty-tip">点击左侧邮件查看详情与领取附件</div>
        <template v-else>
          <header class="detail-head">
            <div>
              <h3>{{ selectedMail.title }}</h3>
              <p class="detail-time">
                发送：{{ formatTime(selectedMail.createdAtMs) }} · {{ remainDaysText(selectedMail.expireAtMs) }}
              </p>
            </div>
            <div class="detail-flags">
              <button
                class="btn sm"
                :class="{ warn: isMailMarked(selectedMail) }"
                @click="mailStore.toggleMark(String(selectedMail.mailId), !isMailMarked(selectedMail))"
              >
                {{ isMailMarked(selectedMail) ? '★ 已收藏' : '☆ 收藏' }}
              </button>
              <button
                class="btn sm"
                :class="{ primary: isMailLocked(selectedMail) }"
                @click="mailStore.toggleLock(String(selectedMail.mailId), !isMailLocked(selectedMail))"
              >
                {{ isMailLocked(selectedMail) ? '🔒 已锁定' : '🔓 锁定' }}
              </button>
            </div>
          </header>

          <div class="detail-content">{{ selectedMail.content || '（无正文内容）' }}</div>

          <SlgBattleReportCard
            v-if="Number(selectedMail.mailCategory) === 1 && selectedMail.extraJson"
            :extra-json="selectedMail.extraJson"
          />

          <div v-if="selectedMail.rewards && selectedMail.rewards.length" class="reward-box">
            <div class="reward-title">
              附件奖励
              <small v-if="isMailShowOnly(selectedMail)">（纯展示附件）</small>
              <small v-else-if="isMailClaimed(selectedMail)">（已领取至背包）</small>
            </div>
            <div class="reward-chips">
              <div
                v-for="(r, idx) in selectedMail.rewards"
                :key="idx"
                class="reward-chip"
                :style="{ borderColor: qualityColor(getItemMeta(r.itemId ?? 0).quality) }"
              >
                <span class="chip-emoji">{{ itemEmoji(getItemMeta(r.itemId ?? 0).iconKey) }}</span>
                <div>
                  <strong>{{ getItemMeta(r.itemId ?? 0).name }}</strong>
                  <span>× {{ r.count }}</span>
                </div>
              </div>
            </div>
          </div>

          <footer class="detail-foot">
            <button
              v-if="hasClaimableReward(selectedMail)"
              class="btn success"
              :disabled="mailStore.busy"
              @click="mailStore.claimMails([String(selectedMail.mailId)])"
            >
              领取附件至背包
            </button>
            <button
              class="btn danger"
              :disabled="mailStore.busy || isMailLocked(selectedMail) || hasClaimableReward(selectedMail)"
              @click="mailStore.deleteMails([String(selectedMail.mailId)])"
            >
              删除邮件
            </button>
          </footer>
        </template>
      </article>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import {
  hasClaimableReward,
  isMailClaimed,
  isMailLocked,
  isMailMarked,
  isMailRead,
  isMailShowOnly,
  useMailStore,
  type MailItemView,
} from '../stores/mailStore'
import { useGameStore } from '../stores/gameStore'
import { getItemMeta, itemEmoji, qualityColor } from '../config/itemCatalog'
import SlgBattleReportCard from './slg/SlgBattleReportCard.vue'

const mailStore = useMailStore()
const gameStore = useGameStore()

const filter = ref<'all' | 'marked'>('all')
const selectedId = ref('')

const markedCount = computed(() => mailStore.mails.filter((m) => isMailMarked(m)).length)
const filteredMails = computed(() => {
  const list = filter.value === 'marked' ? mailStore.mails.filter((m) => isMailMarked(m)) : mailStore.mails
  return list.slice().sort((a, b) => {
    const am = isMailMarked(a) ? 1 : 0
    const bm = isMailMarked(b) ? 1 : 0
    if (am !== bm) return bm - am
    return Number(b.createdAtMs ?? 0) - Number(a.createdAtMs ?? 0)
  })
})

const selectedMail = computed(() => mailStore.mails.find((m) => String(m.mailId) === selectedId.value) ?? null)

function selectMail(mail: MailItemView) {
  selectedId.value = String(mail.mailId ?? '')
  if (!isMailRead(mail)) {
    mailStore.readMail(selectedId.value)
  }
}

function formatTime(ms?: string | number | null): string {
  const n = Number(ms ?? 0)
  if (!n) return '-'
  return new Date(n).toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })
}

function remainDaysText(expireMs?: string | number | null): string {
  const diff = Number(expireMs ?? 0) - gameStore.serverTimeMillis
  if (diff <= 0) return '即将过期'
  const days = Math.ceil(diff / (24 * 3600 * 1000))
  return `剩余 ${days} 天`
}

watch(filteredMails, (list) => {
  if (list.length > 0 && !list.some((m) => String(m.mailId) === selectedId.value)) {
    selectedId.value = String(list[0].mailId ?? '')
  } else if (list.length === 0) {
    selectedId.value = ''
  }
})

onMounted(() => {
  mailStore.requestList()
})
</script>

<style scoped>
.mail-panel { display: flex; flex-direction: column; gap: 12px; min-height: 440px; color: #e2e8f0; }
.mail-toolbar { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; }
.mail-tabs { display: flex; gap: 6px; }
.mail-tabs button { background: #1e293b; color: #cbd5e1; border: 1px solid #475569; border-radius: 6px; padding: 6px 12px; cursor: pointer; font-size: 13px; }
.mail-tabs button.active { background: #2563eb; border-color: #60a5fa; color: #fff; }
.mail-actions { display: flex; gap: 8px; }
.mail-body { display: grid; grid-template-columns: 280px 1fr; gap: 14px; flex: 1; min-height: 380px; }
.mail-list { display: flex; flex-direction: column; gap: 6px; max-height: 420px; overflow-y: auto; padding-right: 4px; border-right: 1px solid rgba(148, 163, 184, 0.2); }
.mail-row { text-align: left; background: #1e293b; border: 1px solid #334155; border-radius: 8px; padding: 10px; cursor: pointer; color: #cbd5e1; }
.mail-row.unread { border-color: #38bdf8; background: rgba(14, 116, 144, 0.22); }
.mail-row.selected { border-color: #f59e0b; background: rgba(245, 158, 11, 0.14); color: #fff; }
.row-top { display: flex; justify-content: space-between; align-items: center; gap: 6px; }
.row-title { font-size: 13px; font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.dot-unread { color: #38bdf8; font-style: normal; margin-right: 4px; }
.star { color: #facc15; font-style: normal; margin-right: 4px; }
.lock { font-style: normal; margin-right: 4px; }
.tag-reward { font-size: 11px; background: #059669; color: #fff; padding: 2px 6px; border-radius: 999px; flex-shrink: 0; }
.row-meta { display: flex; justify-content: space-between; font-size: 11px; color: #94a3b8; margin-top: 6px; }
.mail-detail { display: flex; flex-direction: column; background: rgba(15, 23, 42, 0.65); border: 1px solid #334155; border-radius: 10px; padding: 16px; }
.detail-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 10px; border-bottom: 1px solid rgba(148, 163, 184, 0.2); padding-bottom: 12px; }
.detail-head h3 { margin: 0; font-size: 17px; color: #f8fafc; }
.detail-time { margin: 4px 0 0; font-size: 12px; color: #94a3b8; }
.detail-flags { display: flex; gap: 6px; flex-shrink: 0; }
.detail-content { flex: 1; padding: 14px 0; line-height: 1.7; font-size: 14px; color: #e2e8f0; white-space: pre-wrap; }
.reward-box { background: rgba(30, 41, 59, 0.8); border: 1px solid #475569; border-radius: 8px; padding: 12px; margin-bottom: 14px; }
.reward-title { font-size: 13px; font-weight: 600; color: #fde68a; margin-bottom: 8px; }
.reward-chips { display: flex; flex-wrap: wrap; gap: 8px; }
.reward-chip { display: flex; align-items: center; gap: 8px; background: #0f172a; border: 1.5px solid #64748b; border-radius: 8px; padding: 6px 10px; }
.chip-emoji { font-size: 20px; }
.reward-chip strong { display: block; font-size: 12px; color: #f8fafc; }
.reward-chip span { font-size: 12px; color: #38bdf8; }
.detail-foot { display: flex; justify-content: flex-end; gap: 10px; }
.empty-tip { text-align: center; color: #94a3b8; padding: 48px 12px; font-size: 13px; }
@media (max-width: 720px) { .mail-body { grid-template-columns: 1fr; } }
</style>
