<template>
  <div class="guild-panel">
    <!-- 未加入公会：搜索列表 + 创建公会 -->
    <div v-if="!store.myGuild" class="no-guild">
      <div class="toolbar">
        <form class="search-row" @submit.prevent="store.requestGuildList(searchKey)">
          <input v-model="searchKey" class="input" placeholder="输入公会名搜索..." />
          <button type="submit" class="btn primary">搜索</button>
          <button type="button" class="btn" @click="searchKey = ''; store.requestGuildList('')">全部公会</button>
        </form>
        <button class="btn success" @click="showCreate = !showCreate">
          {{ showCreate ? '收起创建' : '+ 创建新公会' }}
        </button>
      </div>

      <form v-if="showCreate" class="create-box" @submit.prevent="onCreateGuild">
        <input v-model="createName" class="input" placeholder="公会名称（2~16字符）" maxlength="16" />
        <input v-model="createNotice" class="input" placeholder="公会公告（选填）" maxlength="200" />
        <label class="chk">
          <input type="checkbox" v-model="createAutoJoin" /> 允许玩家申请后自动加入
        </label>
        <button type="submit" class="btn primary">确认创建</button>
      </form>

      <div class="guild-list">
        <div v-for="g in store.guildList" :key="g.guildId || ''" class="item-card">
          <div>
            <div class="gname">
              {{ g.name }}
              <span class="gtag">{{ g.memberCount }}/{{ g.maxMembers }}人</span>
              <span v-if="g.autoJoin" class="gtag auto">自动加入</span>
            </div>
            <div class="gmeta">会长：{{ g.leaderName }} · 公告：{{ g.notice || '暂无公告' }}</div>
          </div>
          <button
            class="btn sm primary"
            :disabled="!!g.applied"
            @click="store.applyGuild(g.guildId || '')"
          >
            {{ g.applied ? '已申请' : g.autoJoin ? '直接加入' : '申请加入' }}
          </button>
        </div>
        <div v-if="store.guildList.length === 0" class="empty">暂无公会，快来创建第一个公会吧</div>
      </div>
    </div>

    <!-- 已加入公会：详情 + 成员/审批管理 + 公会聊天 -->
    <div v-else class="in-guild">
      <div class="guild-head">
        <div>
          <h3>{{ store.myGuild.name }} <span class="gtag">ID: {{ store.myGuild.guildId }}</span></h3>
          <div class="gmeta">
            成员 {{ store.myGuild.members?.length || 0 }}/{{ store.myGuild.maxMembers }} ·
            自动加入：{{ store.myGuild.autoJoin ? '开启' : '需审批' }}
          </div>
          <div class="notice-text">公告：{{ store.myGuild.notice || '暂无公告' }}</div>
        </div>
        <div class="head-actions">
          <button v-if="isOfficer" class="btn sm" @click="store.updateGuildSetting(!store.myGuild.autoJoin)">
            切换自动加入
          </button>
          <button v-if="isLeader" class="btn sm danger" @click="onDisband">解散公会</button>
          <button v-else class="btn sm warn" @click="store.leaveGuild()">退出公会</button>
        </div>
      </div>

      <form v-if="isOfficer" class="notice-form" @submit.prevent="onSaveNotice">
        <input v-model="editNotice" class="input flex1" placeholder="输入新的公会公告..." maxlength="200" />
        <button type="submit" class="btn sm primary">更新公告</button>
      </form>

      <div class="guild-grid">
        <!-- 成员与审批 -->
        <div class="members-col">
          <h4>成员列表</h4>
          <div
            v-for="m in store.myGuild.members"
            :key="m.brief?.playerId || ''"
            class="item-card"
            :class="{ mine: m.brief?.playerId === store.myPlayerId }"
          >
            <div>
              <div class="gname">
                <span v-if="m.brief?.playerId === store.myPlayerId" class="self-prefix">(我)</span>{{ m.brief?.nickname }}
                <span class="role-tag" :class="roleClass(m.role)">{{ roleLabel(m.role) }}</span>
                <span :class="m.brief?.online ? 'on' : 'off'">● {{ m.brief?.online ? '在线' : '离线' }}</span>
              </div>
              <div class="gmeta">积分 {{ m.brief?.score }}</div>
            </div>
            <div v-if="m.brief?.playerId !== store.myPlayerId" class="iactions">
              <button
                v-if="isLeader && m.role === proto.GuildRole.GuildRoleMember"
                class="btn sm"
                @click="store.setGuildRole(m.brief?.playerId || '', proto.GuildRole.GuildRoleViceLeader)"
              >
                升副会长
              </button>
              <button
                v-if="isLeader && m.role === proto.GuildRole.GuildRoleViceLeader"
                class="btn sm"
                @click="store.setGuildRole(m.brief?.playerId || '', proto.GuildRole.GuildRoleMember)"
              >
                降为成员
              </button>
              <button
                v-if="isLeader"
                class="btn sm warn"
                @click="store.transferGuild(m.brief?.playerId || '')"
              >
                转让会长
              </button>
              <button
                v-if="canKick(m.role)"
                class="btn sm danger"
                @click="store.kickGuildMember(m.brief?.playerId || '')"
              >
                踢出
              </button>
            </div>
          </div>

          <template v-if="isOfficer">
            <h4>待审批申请 ({{ store.pendingGuildApplies }})<NoticeDot v-if="store.pendingGuildApplies" label="待审批入会申请" /></h4>
            <div v-for="a in store.myGuild.applies" :key="a.applicant?.playerId || ''" class="item-card apply-card">
              <div>
                <div class="gname">{{ a.applicant?.nickname }}</div>
                <div class="gmeta">积分 {{ a.applicant?.score }}</div>
              </div>
              <div class="iactions">
                <button class="btn sm success" @click="store.handleGuildApply(a.applicant?.playerId || '', true)">批准</button>
                <button class="btn sm danger" @click="store.handleGuildApply(a.applicant?.playerId || '', false)">拒绝</button>
              </div>
            </div>
            <div v-if="!store.myGuild.applies || store.myGuild.applies.length === 0" class="empty sm-empty">暂无待审申请</div>
          </template>
        </div>

        <button class="btn primary guild-chat-link" @click="emit('guild-chat')">进入公会聊天<NoticeDot v-if="store.unreadGuild" label="有未读公会聊天" /></button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import NoticeDot from './NoticeDot.vue'
import { proto } from '../proto/game_proto'
import { useGameStore } from '../stores/gameStore'

const store = useGameStore()
const searchKey = ref('')
const showCreate = ref(false)
const createName = ref('')
const createNotice = ref('')
const createAutoJoin = ref(true)
const editNotice = ref('')
const emit = defineEmits<{ 'guild-chat': [] }>()

const myRole = computed(() => store.guildRole)
const isLeader = computed(() => myRole.value === proto.GuildRole.GuildRoleLeader)
const isOfficer = computed(() => myRole.value >= proto.GuildRole.GuildRoleViceLeader)

function canKick(targetRole: number | null | undefined): boolean {
  if (!isOfficer.value) {
    return false
  }
  return myRole.value > (targetRole || 0)
}

function roleLabel(role: number | null | undefined): string {
  if (role === proto.GuildRole.GuildRoleLeader) {
    return '会长'
  }
  if (role === proto.GuildRole.GuildRoleViceLeader) {
    return '副会长'
  }
  return '成员'
}

function roleClass(role: number | null | undefined): string {
  if (role === proto.GuildRole.GuildRoleLeader) {
    return 'leader'
  }
  if (role === proto.GuildRole.GuildRoleViceLeader) {
    return 'vice'
  }
  return ''
}

function onCreateGuild() {
  if (!createName.value.trim()) {
    return
  }
  store.createGuild(createName.value, createNotice.value, createAutoJoin.value)
  showCreate.value = false
}

function onSaveNotice() {
  store.updateGuildNotice(editNotice.value)
  editNotice.value = ''
}

function onDisband() {
  if (window.confirm('确认解散当前公会吗？解散后无法恢复。')) {
    store.disbandGuild()
  }
}

</script>

<style scoped>
.toolbar {
  display: flex;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}
.search-row, .notice-form, .chat-form {
  display: flex;
  gap: 8px;
}
.create-box {
  background: #0f172a;
  border: 1px solid #334155;
  border-radius: 10px;
  padding: 12px;
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: center;
  margin-bottom: 14px;
}
.chk {
  font-size: 13px;
  color: #cbd5e1;
  display: flex;
  align-items: center;
  gap: 6px;
}
.guild-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.guild-head {
  background: #0f172a;
  border: 1px solid #334155;
  border-radius: 10px;
  padding: 14px;
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}
.guild-head h3 {
  margin: 0 0 4px;
}
.notice-text {
  margin-top: 6px;
  font-size: 13px;
  color: #fde68a;
}
.head-actions, .iactions {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.notice-form {
  margin-bottom: 12px;
}
.guild-grid {
  display: grid;
  grid-template-columns: 1.2fr 1fr;
  gap: 14px;
}
@media (max-width: 860px) {
  .guild-grid {
    grid-template-columns: 1fr;
  }
}
.members-col {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.guild-chat-link { align-self: start; justify-self: start; }
.item-card {
  background: #0f172a;
  border: 1px solid #334155;
  border-radius: 10px;
  padding: 10px 12px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
}
.item-card.mine {
  border-color: #dec38e88;
  background: linear-gradient(90deg, rgba(242, 207, 115, 0.12), #0f172a 72%);
}
.item-card.apply-card {
  border-color: #d9a955;
  background: linear-gradient(90deg, rgba(217, 169, 85, 0.12), #0f172a 72%);
}
.self-prefix {
  color: #f4d386;
  margin-right: 3px;
}
.gname {
  font-weight: 600;
  font-size: 14px;
}
.gmeta {
  font-size: 12px;
  color: #94a3b8;
  margin-top: 2px;
}
.gtag, .role-tag {
  background: #334155;
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 999px;
  margin-left: 6px;
}
.role-tag.leader {
  background: rgba(244, 207, 115, 0.22);
  color: #fde68a;
  border: 1px solid rgba(244, 207, 115, 0.45);
}
.role-tag.vice {
  background: rgba(74, 222, 128, 0.16);
  color: #86efac;
  border: 1px solid rgba(74, 222, 128, 0.38);
}
.gtag.auto {
  background: #065f46;
  color: #a7f3d0;
}
.on {
  color: #4ade80;
  margin-left: 6px;
}
.off {
  color: #64748b;
  margin-left: 6px;
}
.flex1 {
  flex: 1;
}
h4 {
  margin: 4px 0;
  font-size: 14px;
  color: #94a3b8;
}
.empty {
  text-align: center;
  color: #64748b;
  padding: 24px;
}
.sm-empty {
  padding: 12px;
  font-size: 12px;
}
</style>
