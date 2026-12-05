<template>
  <section class="chat-window" aria-label="聊天室">
    <h3 v-if="room">房间聊天</h3>
    <nav v-else class="channels" aria-label="聊天频道">
      <button v-for="tab in tabs" :key="tab.channel" class="btn sm" :class="{ primary: channel === tab.channel }"
        :aria-pressed="channel === tab.channel" @click="store.chatChannel = tab.channel">{{ tab.label }}<NoticeDot v-if="tab.channel === C.ChatWorld ? store.unreadWorld : tab.channel === C.ChatGuild ? store.unreadGuild : store.hasPrivateUnread" label="有未读消息" /></button>
    </nav>
    <div v-if="channel === C.ChatGuild && !store.myGuild" class="prompt">
      <strong>加入公会后即可聊天</strong>
      <span>加入一个公会，就能在这里和成员交流。</span>
      <button v-if="store.stage === 'lobby'" class="btn primary" @click="emit('join-guild')">去加入公会</button>
      <small v-else>对局结束后可在大厅加入公会。</small>
    </div>
    <div v-else class="workspace" :class="{ private: channel === C.ChatPrivate }">
      <aside v-if="channel === C.ChatPrivate" class="contacts" aria-label="私聊会话">
        <div class="caption">最近联系人 <span>{{ peers.length }}</span></div>
        <button v-for="peer in peers" :key="peer.id" class="contact" :class="{ selected: peer.id === store.selectedPeer }"
          :aria-pressed="peer.id === store.selectedPeer" @click="store.selectedPeer = peer.id">
          <span class="avatar" :style="{ background: avatarColor(peer.id) }">{{ initial(peer.name) }}</span>
          <span class="details">
            <span class="who"><strong>{{ peer.name }}<NoticeDot v-if="store.unreadPeers.has(peer.id)" label="有未读私聊" /></strong><time v-if="peer.lastAt">{{ shortTime(peer.lastAt) }}</time></span>
            <small>{{ peer.preview || '尚无消息' }}</small>
          </span>
        </button>
        <small v-if="!peers.length">暂无会话</small>
      </aside>
      <div v-if="channel !== C.ChatPrivate || selected" class="thread">
        <header v-if="selected && channel === C.ChatPrivate" class="thread-head">
          <strong>{{ selected.name }}</strong><small>ID {{ selected.id }}</small>
        </header>
        <div ref="log" class="log" role="log" aria-live="polite">
          <div v-for="msg in messages" :key="msg.msgUid || ''" class="line"
            :class="{ bubble: channel === C.ChatPrivate, mine: msg.senderId === store.myPlayerId }">
            <template v-if="channel === C.ChatPrivate">
              <span class="avatar mini" :style="{ background: avatarColor(msg.senderId || '') }">{{ initial(msg.senderName || '') }}</span>
              <div class="message-body">
                <div class="byline">{{ msg.senderId === store.myPlayerId ? '我' : msg.senderName }} <time>{{ shortTime(Number(msg.timestamp)) }}</time></div>
                <div class="message-text">{{ msg.content }}</div>
              </div>
            </template>
            <template v-else><time>{{ timeText(msg.timestamp) }}</time> <b>{{ msg.senderName }}</b>　{{ msg.content }}</template>
          </div>
          <span v-if="!messages.length" class="muted">暂无消息，发出第一条问候吧。</span>
        </div>
        <form class="composer" @submit.prevent="send">
          <input v-model="draft" class="input" :placeholder="placeholder" :maxlength="globalConfig.chatMaxContentLen" :aria-label="placeholder" />
          <button class="btn primary" :disabled="!draft.trim()" type="submit">发送</button>
        </form>
      </div>
      <div v-else class="prompt"><strong>选择一个私聊会话</strong><span>也可以在好友列表点“私聊”开始聊天。</span></div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import NoticeDot from './NoticeDot.vue'
import { proto } from '../proto/game_proto'
import { globalConfig } from '../config/globalConfig'
import { useGameStore } from '../stores/gameStore'

const props = defineProps<{ room?: boolean }>()
const emit = defineEmits<{ 'join-guild': [] }>()
const store = useGameStore()
const C = proto.ChatChannel
const tabs = [{ channel: C.ChatWorld, label: '世界' }, { channel: C.ChatGuild, label: '公会' }, { channel: C.ChatPrivate, label: '私聊' }]
const channel = computed(() => props.room ? C.ChatRoom : store.chatChannel)
const peers = computed(() => {
  const names = new Map(store.friends.map(f => [f.brief?.playerId, f.brief?.nickname]))
  return Object.values(store.privatePeers).map(p => ({ ...p, name: names.get(p.id) || p.nickname || p.id }))
    .sort((a, b) => b.lastAt - a.lastAt)
})
const selected = computed(() => peers.value.find(p => p.id === store.selectedPeer))
const messages = computed(() => {
  if (channel.value === C.ChatPrivate) return store.privateChats[store.selectedPeer] || []
  if (channel.value === C.ChatGuild) return store.guildChats
  if (channel.value === C.ChatRoom) return store.roomChats
  return store.worldChats
})
const placeholder = computed(() => channel.value === C.ChatPrivate ? '输入私聊消息…' : channel.value === C.ChatGuild ? '在公会频道发言…' : channel.value === C.ChatRoom ? '在房间内发言…' : '在世界频道发言…')
const draft = ref('')
const log = ref<HTMLElement>()
watch(channel, c => {
  if (c === C.ChatPrivate) store.requestChatHistory(C.ChatPrivate)
}, { immediate: true })
watch([channel, () => channel.value === C.ChatPrivate ? store.selectedPeer : '', () => channel.value === C.ChatGuild ? store.myGuild?.guildId : ''], ([c, peer, guildId]) => {
  draft.value = ''
  if ((c === C.ChatGuild && !guildId) || (c === C.ChatPrivate && !peer)) return
  store.requestChatHistory(c, c === C.ChatPrivate ? peer : '')
}, { immediate: true })
watch([channel, peers], ([c, items]) => {
  if (c === C.ChatPrivate && !store.selectedPeer && items.length) store.selectedPeer = items[0].id
}, { immediate: true })
watch(messages, async () => {
  await nextTick()
  if (log.value) log.value.scrollTop = log.value.scrollHeight
}, { immediate: true })
// 房间聊天面板独立常驻，不能把大厅的频道标成已读。
function updateVisibleChat() {
  if (props.room) {
    return
  }
  if (document.hidden || (channel.value === C.ChatGuild && !store.myGuild)) {
    store.setVisibleChat()
  } else {
    store.setVisibleChat(channel.value, store.selectedPeer)
  }
}
onMounted(() => {
  updateVisibleChat()
  document.addEventListener('visibilitychange', updateVisibleChat)
})
watch([channel, () => store.selectedPeer, () => store.myGuild?.guildId], updateVisibleChat, { flush: 'post' })
onBeforeUnmount(() => {
  document.removeEventListener('visibilitychange', updateVisibleChat)
  if (!props.room) {
    store.setVisibleChat()
  }
})
function initial(name: string) {
  return Array.from(name.trim())[0]?.toUpperCase() || '友'
}
const colors = ['#246a84', '#6d5194', '#9a5835', '#3a725b', '#705d9c', '#4064a3']
function avatarColor(id: string) {
  return colors[(Number(id.slice(-4)) || 0) % colors.length]
}
function shortTime(ms: number) {
  const day = new Date(ms)
  return day.toDateString() === new Date(store.serverTimeMillis).toDateString()
    ? day.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit', hour12: false })
    : day.toLocaleDateString('zh-CN', { month: 'numeric', day: 'numeric' })
}
function timeText(value: unknown) {
  return new Date(Number(value)).toLocaleTimeString('zh-CN', { hour12: false })
}
function send() {
  if (!draft.value.trim()) return
  store.sendChat(channel.value, draft.value.trim(), channel.value === C.ChatPrivate ? store.selectedPeer : '')
  draft.value = ''
}
</script>

<style scoped>
.chat-window, .thread, .contacts, .prompt { display: flex; flex-direction: column; gap: 10px; min-width: 0; }
.chat-window { height: 420px; }
h3 { margin: 0; }
.channels, .composer { display: flex; gap: 8px; }
.channels { padding-bottom: 4px; }
.channels button { min-width: 64px; }
.workspace { display: grid; flex: 1; min-height: 0; }
.workspace.private { grid-template-columns: minmax(150px, 225px) minmax(0, 1fr); gap: 12px; }
.contacts, .log, .prompt { background: #0f172a; border-radius: 9px; padding: 12px; }
.contacts, .log { overflow: auto; }
.contacts { padding: 5px; gap: 2px; }
.caption { padding: 8px 9px; font-size: 12px; color: #a8b9cd; }
.caption span { margin-left: 4px; }
.contact { display: flex; flex: 0 0 auto; align-items: center; gap: 10px; width: 100%; padding: 10px 8px; border: 0; border-radius: 6px; color: inherit; background: transparent; text-align: left; cursor: pointer; }
.contact:hover { background: #1a2739; }
.contact.selected { background: #223e60; box-shadow: inset 3px 0 #65b6ff; }
.avatar { flex: 0 0 auto; display: grid; place-items: center; width: 36px; height: 36px; border-radius: 50%; color: white; font-weight: 650; font-size: 15px; }
.details { min-width: 0; flex: 1; display: grid; gap: 4px; }
.who { display: flex; align-items: baseline; justify-content: space-between; gap: 5px; }
.who strong, .details small { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.who strong { font-size: 14px; }
.who time { flex-shrink: 0; }
small, .muted, time, .prompt span { color: #a7b6c9; }
time { font-size: 11px; }
.thread-head { display: flex; align-items: baseline; gap: 10px; padding: 4px 0 8px; border-bottom: 1px solid #34445a; }
.thread-head small { font-size: 12px; }
.thread { min-height: 0; }
.bubble { display: flex; align-items: flex-start; gap: 8px; padding: 4px 0; }
.bubble.mine { flex-direction: row-reverse; }
.avatar.mini { width: 30px; height: 30px; font-size: 12px; }
.message-body { max-width: 78%; min-width: 0; }
.byline { display: flex; align-items: baseline; gap: 8px; margin: 0 2px 4px; color: #a7b6c9; font-size: 11px; }
.mine .byline { justify-content: flex-end; }
.message-text { background: #29384c; border-radius: 2px 12px 12px; padding: 8px 12px; line-height: 1.5; white-space: pre-wrap; }
.mine .message-text { background: #244c7d; border-radius: 12px 2px 12px 12px; }

.log { flex: 1; overflow-wrap: anywhere; }
.line { font-size: 14px; margin-bottom: 7px; }
.line b { color: #38bdf8; }
.prompt { align-items: center; justify-content: center; text-align: center; }
.composer input { flex: 1; min-width: 0; }
@media (max-width: 620px) {
  .workspace.private { grid-template-columns: 84px minmax(0, 1fr); gap: 7px; }
  .contacts { padding: 3px; }
  .contact { flex-direction: column; gap: 4px; padding: 8px 3px; }
  .details { width: 100%; text-align: center; }
  .who { justify-content: center; }
  .contact time, .contact small, .caption { display: none; }
  .thread-head { flex-wrap: wrap; gap: 3px 8px; }
  .private .log { padding: 8px; }
  .message-body { max-width: 84%; }
  .avatar.mini { display: none; }
}
</style>
