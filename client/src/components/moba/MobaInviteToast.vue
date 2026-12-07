<template>
  <aside v-if="invite && remainSec > 0" class="moba-invite-toast" role="alert">
    <div class="invite-head">
      <span class="invite-tag">5v5 英雄峡谷 · 好友约战邀请</span>
      <span class="invite-timer">{{ remainSec }}s</span>
    </div>
    <p class="invite-body">
      <strong>{{ invite.inviterNickname || '好友' }}</strong> 邀请你加入约战房 #{{ invite.lobbyId }}
    </p>
    <div class="invite-meta">
      <span>当前真人：{{ invite.humanCount ?? 1 }} / 10</span>
      <span>AI 难度：{{ diffText(invite.aiDifficulty) }}</span>
    </div>
    <div class="invite-actions">
      <button class="btn success sm" @click="accept">立即接受</button>
      <button class="btn sm" @click="decline">婉拒</button>
    </div>
  </aside>
</template>

<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { proto } from '../../proto/game_proto'
import { useMobaStore } from '../../stores/mobaStore'

const moba = useMobaStore()
const invite = computed(() => moba.incomingInvite)
const nowMs = ref(Date.now())
let timer: number | undefined

const remainSec = computed(() => {
  if (!invite.value) return 0
  const expire = Number(invite.value.expireAtMs ?? 0)
  return Math.max(0, Math.ceil((expire - nowMs.value) / 1000))
})

function diffText(diff?: number | null): string {
  if (diff === proto.MobaAiDifficulty.MobaAiEasy) return '简单'
  if (diff === proto.MobaAiDifficulty.MobaAiHard) return '困难'
  return '普通'
}

function accept() {
  if (!invite.value?.lobbyId) return
  moba.joinCustomLobby(String(invite.value.lobbyId))
}

function decline() {
  moba.incomingInvite = null
}

watch(
  invite,
  (val) => {
    window.clearInterval(timer)
    if (!val) return
    nowMs.value = Date.now()
    timer = window.setInterval(() => {
      nowMs.value = Date.now()
      if (remainSec.value <= 0) {
        moba.incomingInvite = null
        window.clearInterval(timer)
      }
    }, 500)
  },
  { immediate: true },
)

onUnmounted(() => {
  window.clearInterval(timer)
})
</script>

<style scoped>
.moba-invite-toast {
  position: fixed;
  right: 20px;
  bottom: 24px;
  z-index: 980;
  width: 320px;
  max-width: calc(100vw - 32px);
  padding: 14px 16px;
  border-radius: 12px;
  background: linear-gradient(155deg, rgba(14, 34, 52, 0.96), rgba(9, 20, 34, 0.98));
  border: 1px solid #38bdf8;
  box-shadow: 0 14px 36px rgba(0, 0, 0, 0.6);
  color: #f1f5f9;
  display: grid;
  gap: 8px;
}
.invite-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12px;
}
.invite-tag {
  color: #7dd3fc;
  font-weight: 600;
}
.invite-timer {
  background: rgba(245, 158, 11, 0.22);
  color: #fde68a;
  padding: 2px 8px;
  border-radius: 999px;
  font-variant-numeric: tabular-nums;
}
.invite-body {
  margin: 0;
  font-size: 14px;
  line-height: 1.45;
}
.invite-body strong {
  color: #fde047;
}
.invite-meta {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: #94a3b8;
}
.invite-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 4px;
}
</style>
