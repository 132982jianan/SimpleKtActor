<template>
  <div class="friend-panel">
    <div class="sub-tabs">
      <button class="btn sm" :class="{ primary: sub === 'list' }" @click="sub = 'list'; store.requestFriendList()">
        好友列表 ({{ store.friends.length }})<NoticeDot v-if="store.canClaimFriendGift || store.hasUnreadFriendChat" label="有待领礼物或未读私聊" />
      </button>
      <button class="btn sm" :class="{ primary: sub === 'apply' }" @click="sub = 'apply'; store.requestFriendApplies()">
        好友申请 ({{ store.pendingApplyCount }})<NoticeDot v-if="store.pendingApplyCount" label="待处理好友申请" />
      </button>
      <button class="btn sm" :class="{ primary: sub === 'add' }" @click="sub = 'add'; store.requestFriendRecommends()">
        搜索与推荐好友
      </button>
      <div class="quota-bar">
        今日送礼 {{ store.sentTodayCount }}/{{ store.sentDailyLimit }} ·
        领礼 {{ store.claimedTodayCount }}/{{ store.claimedDailyLimit }}
        <button
          class="btn sm"
          :class="canOneKeyGift ? 'gold-pulse' : 'muted'"
          :disabled="!canOneKeyGift"
          @click="store.oneKeyFriendGift()"
        >
          {{ canOneKeyGift ? '一键领取 & 一键送礼' : '今日领送已完成' }}
        </button>
      </div>
    </div>

    <!-- 好友列表 + 私聊 -->
    <div v-if="sub === 'list'" class="friend-layout">
      <div class="list-col">
        <div
          v-for="f in store.friends"
          :key="f.brief?.playerId || ''"
          class="item-card"
          :class="{ 'gift-ready': isGiftClaimable(f) }"
        >
          <div>
            <div class="iname">
              {{ f.brief?.nickname }}
              <span :class="f.brief?.online ? 'on' : 'off'">● {{ f.brief?.online ? '在线' : '离线' }}</span>
            </div>
            <div class="imeta">ID: {{ f.brief?.playerId }} · 积分 {{ f.brief?.score }}</div>
          </div>
          <div class="iactions">
            <button
              v-if="f.hasClaimableGift"
              :disabled="store.claimedTodayCount >= store.claimedDailyLimit"
              class="btn sm"
              :class="isGiftClaimable(f) ? 'gold-pulse' : 'success'"
              @click="store.claimFriendGift(f.brief?.playerId || '')"
            >
              可领 {{ globalConfig.friendGiftBeans }} 豆
            </button>
            <button
              class="btn sm"
              :class="!f.sentGiftToday && store.sentTodayCount < store.sentDailyLimit ? 'send-ready' : 'primary'"
              :disabled="!!f.sentGiftToday || store.sentTodayCount >= store.sentDailyLimit"
              @click="store.sendFriendGift(f.brief?.playerId || '')"
            >
              {{ f.sentGiftToday ? '今日已送' : `送礼 +${globalConfig.friendGiftBeans} 豆` }}
            </button>
            <button class="btn sm" @click="emit('private-chat', f.brief?.playerId || '', f.brief?.nickname || '')">私聊<NoticeDot v-if="store.unreadPeers.has(f.brief?.playerId || '')" label="有未读私聊" /></button>
            <button class="btn sm danger" @click="store.deleteFriend(f.brief?.playerId || '')">删除</button>
          </div>
        </div>
        <div v-if="store.friends.length === 0" class="empty">暂无好友，去“搜索与推荐好友”添加吧</div>
      </div>

    </div>

    <!-- 收到的好友申请 -->
    <div v-else-if="sub === 'apply'" class="stack">
      <div v-for="a in store.friendApplies" :key="a.fromPlayer?.playerId || ''" class="item-card apply-card">
        <div>
          <div class="iname">{{ a.fromPlayer?.nickname }}</div>
          <div class="imeta">ID: {{ a.fromPlayer?.playerId }} · 积分 {{ a.fromPlayer?.score }}</div>
        </div>
        <div class="iactions">
          <button class="btn sm success" @click="store.handleFriendApply(a.fromPlayer?.playerId || '', true)">同意</button>
          <button class="btn sm danger" @click="store.handleFriendApply(a.fromPlayer?.playerId || '', false)">拒绝</button>
        </div>
      </div>
      <div v-if="store.friendApplies.length === 0" class="empty">暂无待处理好友申请</div>
    </div>

    <!-- 搜索与推荐 -->
    <div v-else class="stack">
      <form class="search-row" @submit.prevent="store.searchFriend(searchKeyword)">
        <input v-model="searchKeyword" class="input flex1" placeholder="输入玩家 ID 或昵称精准搜索..." />
        <button type="submit" class="btn primary">搜索</button>
        <button type="button" class="btn" @click="store.requestFriendRecommends()">换一批推荐</button>
      </form>

      <div v-if="store.friendSearchResults.length > 0">
        <h4>搜索结果</h4>
        <div v-for="u in store.friendSearchResults" :key="u.playerId || ''" class="item-card">
          <div>
            <div class="iname">{{ u.nickname }} <span :class="u.online ? 'on' : 'off'">● {{ u.online ? '在线' : '离线' }}</span></div>
            <div class="imeta">ID: {{ u.playerId }} · 积分 {{ u.score }}</div>
          </div>
          <button class="btn sm primary" @click="store.applyFriend(u.playerId || '')">加好友</button>
        </div>
      </div>

      <h4>推荐好友</h4>
      <div v-for="u in store.friendRecommends" :key="u.playerId || ''" class="item-card">
        <div>
          <div class="iname">{{ u.nickname }} <span :class="u.online ? 'on' : 'off'">● {{ u.online ? '在线' : '离线' }}</span></div>
          <div class="imeta">ID: {{ u.playerId }} · 积分 {{ u.score }}</div>
        </div>
        <button class="btn sm primary" @click="store.applyFriend(u.playerId || '')">加好友</button>
      </div>
      <div v-if="store.friendRecommends.length === 0" class="empty">暂无推荐玩家</div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import NoticeDot from './NoticeDot.vue'
import { globalConfig } from '../config/globalConfig'
import { useGameStore } from '../stores/gameStore'

const emit = defineEmits<{ 'private-chat': [id: string, nickname: string] }>()
const store = useGameStore()
const sub = ref<'list' | 'apply' | 'add'>('list')
const searchKeyword = ref('')

function isGiftClaimable(friend: { hasClaimableGift?: boolean | null }): boolean {
  return !!friend.hasClaimableGift && store.claimedTodayCount < store.claimedDailyLimit
}

const canSendAnyGift = computed(() =>
  store.sentTodayCount < store.sentDailyLimit &&
  store.friends.some(friend => !friend.sentGiftToday),
)

const canOneKeyGift = computed(() => store.canClaimFriendGift || canSendAnyGift.value)
</script>

<style scoped>
.sub-tabs {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 14px;
}
.quota-bar {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 12px;
  color: #cbd5e1;
}
.list-col, .stack {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.item-card {
  background: #0f172a;
  border: 1px solid #334155;
  border-radius: 10px;
  padding: 10px 12px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  transition: border-color 0.2s ease, background 0.2s ease;
}
.item-card.gift-ready {
  border-color: #ebc676;
  background: linear-gradient(90deg, rgba(243, 206, 116, 0.14), #0f172a 72%);
  box-shadow: inset 0 0 0 1px rgba(243, 206, 116, 0.22);
}
.item-card.apply-card {
  border-color: #d9a955;
  background: linear-gradient(90deg, rgba(217, 169, 85, 0.12), #0f172a 70%);
}
.btn.gold-pulse {
  background: linear-gradient(180deg, #fae094 0%, #e0a93e 55%, #c58822 100%);
  color: #2b1803;
  border: 1px solid #fff0be;
  font-weight: 700;
  box-shadow: 0 0 12px rgba(245, 205, 107, 0.52);
  animation: gift-pulse 1.8s ease-in-out infinite;
}
.btn.send-ready {
  background: linear-gradient(180deg, #2d7a62, #1f5c4a);
  color: #ecfdf5;
  border: 1px solid #6ee7b788;
  font-weight: 600;
}
.btn.muted {
  opacity: 0.55;
}
@keyframes gift-pulse {
  0%, 100% {
    box-shadow: 0 0 8px rgba(245, 205, 107, 0.4);
  }
  50% {
    box-shadow: 0 0 16px rgba(255, 223, 128, 0.85);
  }
}
.iname {
  font-weight: 600;
  font-size: 14px;
}
.imeta {
  font-size: 12px;
  color: #94a3b8;
  margin-top: 2px;
}
.iactions {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.on {
  color: #4ade80;
  font-size: 12px;
  margin-left: 6px;
}
.off {
  color: #64748b;
  font-size: 12px;
  margin-left: 6px;
}
.search-row {
  display: flex;
  gap: 8px;
}
.flex1 {
  flex: 1;
}
h4 {
  margin: 8px 0 4px;
  font-size: 14px;
  color: #94a3b8;
}
.empty {
  text-align: center;
  color: #64748b;
  padding: 28px;
}
</style>
