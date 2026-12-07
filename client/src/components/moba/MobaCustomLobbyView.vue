<template>
  <div class="custom-lobby-page">
    <header class="lobby-header">
      <div class="header-left">
        <span class="badge-tag">5v5 英雄峡谷 · 好友约战备战厅</span>
        <h2>房号 #{{ lobby?.lobbyId ?? moba.roomId }}</h2>
        <span class="human-count">当前真人：{{ humanCount }} / 10</span>
      </div>
      <div class="header-right">
        <div class="diff-ctrl">
          <label>补位 AI 难度：</label>
          <select
            class="input sm-select"
            :value="lobby?.aiDifficulty ?? 2"
            :disabled="!isOwner"
            @change="onDifficultyChange"
          >
            <option :value="proto.MobaAiDifficulty.MobaAiEasy">简单 AI</option>
            <option :value="proto.MobaAiDifficulty.MobaAiNormal">普通 AI</option>
            <option :value="proto.MobaAiDifficulty.MobaAiHard">困难 AI</option>
          </select>
        </div>
        <button class="btn primary" @click="openInviteModal">邀请在线好友</button>
        <button v-if="isOwner" class="btn success" @click="moba.startCustomMatch()">
          空位补 AI 并开战 ›
        </button>
        <button class="btn danger" @click="moba.leaveCustomLobby()">退出房间</button>
      </div>
    </header>

    <div class="lobby-main">
      <!-- 蓝方 5 席 -->
      <section class="team-panel blue-panel">
        <header class="team-head">
          <h3>蓝方阵营（Blue）</h3>
          <small>点击空位即可换座</small>
        </header>
        <ul class="seat-list">
          <li
            v-for="seat in blueSeats"
            :key="seat.seat ?? 0"
            class="seat-row"
            :class="{ occupied: seat.occupied, self: seat.playerId === gameStore.myPlayerId }"
            @click="!seat.occupied && moba.switchCustomSeat(Number(seat.seat))"
          >
            <span class="role-pill">{{ roleLabel(seat.roleSlot) }}</span>
            <div class="seat-info">
              <strong v-if="seat.occupied">
                {{ seat.nickname }}
                <em v-if="seat.isOwner" class="owner-tag">房主</em>
                <em v-if="seat.playerId === gameStore.myPlayerId" class="me-tag">我</em>
              </strong>
              <span v-else class="empty-copy">空位（开战自动补 AI · 点击入座）</span>
            </div>
            <div v-if="isOwner && seat.occupied && seat.playerId !== gameStore.myPlayerId" class="seat-ops" @click.stop>
              <button class="btn sm" @click="transferOwner(String(seat.playerId))">移交房主</button>
              <button class="btn danger sm" @click="kickPlayer(String(seat.playerId))">踢出</button>
            </div>
          </li>
        </ul>
      </section>

      <!-- 红方 5 席 -->
      <section class="team-panel red-panel">
        <header class="team-head">
          <h3>红方阵营（Red）</h3>
          <small>支持 1v1~5v5 自由分组</small>
        </header>
        <ul class="seat-list">
          <li
            v-for="seat in redSeats"
            :key="seat.seat ?? 0"
            class="seat-row"
            :class="{ occupied: seat.occupied, self: seat.playerId === gameStore.myPlayerId }"
            @click="!seat.occupied && moba.switchCustomSeat(Number(seat.seat))"
          >
            <span class="role-pill red">{{ roleLabel(seat.roleSlot) }}</span>
            <div class="seat-info">
              <strong v-if="seat.occupied">
                {{ seat.nickname }}
                <em v-if="seat.isOwner" class="owner-tag">房主</em>
                <em v-if="seat.playerId === gameStore.myPlayerId" class="me-tag">我</em>
              </strong>
              <span v-else class="empty-copy">空位（开战自动补 AI · 点击入座）</span>
            </div>
            <div v-if="isOwner && seat.occupied && seat.playerId !== gameStore.myPlayerId" class="seat-ops" @click.stop>
              <button class="btn sm" @click="transferOwner(String(seat.playerId))">移交房主</button>
              <button class="btn danger sm" @click="kickPlayer(String(seat.playerId))">踢出</button>
            </div>
          </li>
        </ul>
      </section>
    </div>

    <!-- 备战厅聊天区 -->
    <section class="lobby-chat">
      <div class="chat-messages">
        <div v-if="!moba.roomChats.length" class="chat-empty">备战厅聊天：可在此与好友沟通分路与阵容…</div>
        <div v-for="(msg, idx) in moba.roomChats" :key="idx" class="chat-line">
          <b class="sender">{{ msg.senderName }}：</b>
          <span>{{ msg.content }}</span>
        </div>
      </div>
      <div class="chat-input-row">
        <input
          v-model.trim="chatText"
          class="input chat-input"
          placeholder="发送约战房聊天消息..."
          @keyup.enter="sendChat"
        />
        <button class="btn primary" @click="sendChat">发送</button>
      </div>
    </section>

    <!-- 邀请在线好友弹窗 -->
    <div v-if="showInviteModal" class="modal-mask" @click.self="showInviteModal = false">
      <div class="modal-card invite-modal">
        <h3>邀请在线好友加入约战房</h3>
        <div v-if="!onlineFriends.length" class="empty-friends">
          暂无空闲在线好友，你也可以把房号 <b>#{{ lobby?.lobbyId }}</b> 告诉好友凭房号加入。
        </div>
        <ul v-else class="friend-list">
          <li v-for="f in onlineFriends" :key="f.brief?.playerId!">
            <div class="f-meta">
              <strong>{{ f.brief?.nickname }}</strong>
              <small>ID: {{ f.brief?.playerId }}</small>
            </div>
            <button
              class="btn primary sm"
              @click="moba.inviteFriendToCustom(String(f.brief?.playerId ?? ''))"
            >
              发送邀请
            </button>
          </li>
        </ul>
        <div class="modal-foot">
          <button class="btn" @click="showInviteModal = false">关闭</button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { proto } from '../../proto/game_proto'
import { useGameStore } from '../../stores/gameStore'
import { useMobaStore } from '../../stores/mobaStore'

const gameStore = useGameStore()
const moba = useMobaStore()

const chatText = ref('')
const showInviteModal = ref(false)

const lobby = computed(() => moba.customLobby)
const seats = computed(() => lobby.value?.seats ?? [])
const blueSeats = computed(() => seats.value.filter((s) => Number(s.seat) < 5))
const redSeats = computed(() => seats.value.filter((s) => Number(s.seat) >= 5))
const humanCount = computed(() => seats.value.filter((s) => s.occupied).length)
const isOwner = computed(() => String(lobby.value?.ownerPlayerId ?? '') === gameStore.myPlayerId)

const inLobbyIds = computed(() => new Set(seats.value.filter((s) => s.occupied).map((s) => String(s.playerId))))
const onlineFriends = computed(() =>
  gameStore.friends.filter(
    (f) => f.brief?.online && f.brief?.playerId && !inLobbyIds.value.has(String(f.brief.playerId)),
  ),
)

function roleLabel(roleSlot?: number | null): string {
  return ({ 1: '上单', 2: '打野', 3: '中单', 4: '射手', 5: '辅助' } as Record<number, string>)[Number(roleSlot)] || '自由'
}

function openInviteModal() {
  gameStore.requestFriendList()
  showInviteModal.value = true
}

function onDifficultyChange(e: Event) {
  const val = Number((e.target as HTMLSelectElement).value) as proto.MobaAiDifficulty
  moba.updateCustomSetting(proto.MobaCustomSettingAction.MobaCustomActionSetDifficulty, { aiDifficulty: val })
}

function kickPlayer(targetPlayerId: string) {
  moba.updateCustomSetting(proto.MobaCustomSettingAction.MobaCustomActionKickPlayer, { targetPlayerId })
}

function transferOwner(targetPlayerId: string) {
  moba.updateCustomSetting(proto.MobaCustomSettingAction.MobaCustomActionTransferOwner, { targetPlayerId })
}

function sendChat() {
  if (!chatText.value) return
  moba.sendMobaChat(proto.ChatChannel.ChatRoom, chatText.value)
  chatText.value = ''
}
</script>

<style scoped>
.custom-lobby-page {
  min-height: 100vh;
  background: radial-gradient(circle at top, #13293d 0%, #09131f 70%);
  color: #f1f5f9;
  padding: 20px 28px;
  display: grid;
  grid-template-rows: auto 1fr auto;
  gap: 18px;
}
.lobby-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  background: rgba(15, 23, 42, 0.8);
  border: 1px solid rgba(56, 189, 248, 0.35);
  border-radius: 12px;
  padding: 14px 18px;
}
.header-left {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}
.badge-tag {
  background: rgba(16, 185, 129, 0.2);
  border: 1px solid rgba(52, 211, 153, 0.45);
  color: #a7f3d0;
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 12px;
}
.header-left h2 {
  margin: 0;
  font-size: 20px;
  color: #fde68a;
}
.human-count {
  font-size: 13px;
  color: #93c5fd;
}
.header-right {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.diff-ctrl {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
}
.sm-select {
  padding: 6px 10px;
  font-size: 13px;
}
.lobby-main {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 18px;
  align-items: start;
}
.team-panel {
  background: rgba(15, 23, 42, 0.82);
  border-radius: 12px;
  padding: 16px;
  border: 1px solid rgba(148, 163, 184, 0.3);
}
.blue-panel {
  border-color: rgba(56, 189, 248, 0.5);
}
.red-panel {
  border-color: rgba(248, 113, 113, 0.5);
}
.team-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
}
.team-head h3 {
  margin: 0;
  font-size: 17px;
}
.blue-panel .team-head h3 {
  color: #38bdf8;
}
.red-panel .team-head h3 {
  color: #f87171;
}
.team-head small {
  color: #94a3b8;
  font-size: 12px;
}
.seat-list {
  list-style: none;
  padding: 0;
  margin: 0;
  display: grid;
  gap: 10px;
}
.seat-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 14px;
  border-radius: 10px;
  background: rgba(30, 41, 59, 0.55);
  border: 1px dashed rgba(148, 163, 184, 0.35);
  cursor: pointer;
  transition: background 0.15s, border-color 0.15s;
}
.seat-row:hover:not(.occupied) {
  background: rgba(56, 189, 248, 0.14);
  border-color: #38bdf8;
}
.seat-row.occupied {
  border-style: solid;
  background: rgba(30, 41, 59, 0.9);
  cursor: default;
}
.seat-row.self {
  border-color: #fbbf24;
  box-shadow: 0 0 12px rgba(251, 191, 36, 0.2);
}
.role-pill {
  padding: 4px 10px;
  border-radius: 6px;
  font-size: 12px;
  font-weight: 600;
  background: rgba(14, 165, 233, 0.2);
  color: #7dd3fc;
}
.role-pill.red {
  background: rgba(239, 68, 68, 0.2);
  color: #fca5a5;
}
.seat-info {
  flex: 1;
  min-width: 0;
}
.empty-copy {
  color: #94a3b8;
  font-size: 13px;
}
.owner-tag,
.me-tag {
  font-style: normal;
  font-size: 11px;
  padding: 2px 6px;
  border-radius: 4px;
  margin-left: 6px;
}
.owner-tag {
  background: rgba(245, 158, 11, 0.25);
  color: #fde68a;
}
.me-tag {
  background: rgba(34, 197, 94, 0.25);
  color: #86efac;
}
.seat-ops {
  display: flex;
  gap: 6px;
}
.lobby-chat {
  background: rgba(15, 23, 42, 0.85);
  border: 1px solid rgba(148, 163, 184, 0.3);
  border-radius: 12px;
  padding: 12px 14px;
  display: grid;
  gap: 8px;
}
.chat-messages {
  height: 110px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 13px;
}
.chat-empty {
  color: #64748b;
}
.sender {
  color: #7dd3fc;
}
.chat-input-row {
  display: flex;
  gap: 8px;
}
.chat-input {
  flex: 1;
}
.invite-modal {
  width: 440px;
  text-align: left;
}
.empty-friends {
  color: #cbd5e1;
  font-size: 13px;
  line-height: 1.6;
  padding: 16px 0;
}
.friend-list {
  list-style: none;
  padding: 0;
  margin: 0 0 14px;
  max-height: 280px;
  overflow-y: auto;
  display: grid;
  gap: 8px;
}
.friend-list li {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 10px;
  border-radius: 8px;
  background: rgba(15, 23, 42, 0.8);
}
.f-meta {
  display: grid;
}
.f-meta small {
  color: #94a3b8;
  font-size: 11px;
}
.modal-foot {
  display: flex;
  justify-content: flex-end;
}
@media (max-width: 820px) {
  .lobby-main {
    grid-template-columns: 1fr;
  }
}
</style>
