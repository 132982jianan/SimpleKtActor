<template>
  <main class="game-scene room-scene"><div class="room-page">
    <header class="room-header">
      <div class="room-title">
        <h2>五子棋对局 · 房间 {{ store.roomId }}</h2>
        <span class="turn-pill" :class="{ mine: store.isMyTurn }">
          <template v-if="store.roomFinished">对局已结束</template>
          <template v-else-if="store.isMyTurn">轮到您落子（{{ colorLabel(store.currentTurn) }}）</template>
          <template v-else>等待对手落子（{{ colorLabel(store.currentTurn) }}）</template>
        </span>
      </div>
      <div class="room-actions">
        <button class="btn" aria-label="聊天室" :aria-description="store.hasChatUnread ? '有未读聊天' : undefined" @click="showChat = true">
          聊天室<NoticeDot v-if="store.hasChatUnread" label="有未读聊天" />
        </button>
        <button
          class="btn warn"
          @click="store.offerDraw()"
          :disabled="store.roomFinished || !!store.pendingDrawOfferBy"
        >
          {{ store.pendingDrawOfferBy === store.myPlayerId ? '已发起求和...' : '求和' }}
        </button>
        <button class="btn danger" @click="onResign" :disabled="store.roomFinished">认输</button>
        <button v-if="store.roomFinished" class="btn primary" @click="store.leaveFinishedRoom()">返回大厅</button>
      </div>
    </header>

    <div class="room-body">
      <!-- 左侧：双方信息 + 15x15 棋盘 -->
      <div class="board-section">
        <div class="players-bar">
          <div
            v-for="p in store.roomPlayers"
            :key="p.brief?.playerId || ''"
            class="player-card"
            :class="{ active: !store.roomFinished && p.color === store.currentTurn }"
          >
            <span class="piece-dot" :class="p.color === 1 ? 'black' : 'white'"></span>
            <div class="pinfo">
              <div class="pname">
                {{ p.brief?.nickname }}
                <span v-if="p.brief?.playerId === store.myPlayerId" class="self-tag">我</span>
              </div>
              <div class="pmeta">
                {{ p.color === 1 ? '执黑（先手）' : '执白（后手）' }} · 积分 {{ p.brief?.score }}
              </div>
            </div>
            <span class="online-tag" :class="p.online ? 'on' : 'off'">
              {{ p.online ? '在线' : '离线（保留对局）' }}
            </span>
          </div>
        </div>

        <div class="board-wrap">
          <GomokuBoard :board-size="boardSize" :cells="store.board" :last-move="store.lastMove"
            :interactive="store.isMyTurn" :preview-color="store.myRoomPlayer?.color" @move="store.makeMove" />
        </div>
        <div class="board-footer">总落子步数：{{ store.totalSteps }} · 无单步超时限制 · 断线不判负</div>
      </div>

      <!-- 右侧：房间内聊天 -->
      <aside class="chat-panel">
        <ChatPanel room />
      </aside>
    </div>

    <GameDialog v-if="showChat && !store.incomingDrawOffer && !store.gameOverData" title="聊天室" @close="showChat = false">
      <ChatPanel />
    </GameDialog>

    <!-- 对手求和确认弹窗 -->
    <div v-if="store.incomingDrawOffer" class="modal-mask">
      <div class="modal-card">
        <h3>对手请求和棋</h3>
        <p>{{ store.incomingDrawOffer.fromNickname }} 向您发起了求和申请，是否同意？和棋积分不变，入场豆不退。</p>
        <div class="modal-btns">
          <button class="btn success" @click="store.respondDraw(true)">同意和棋</button>
          <button class="btn danger" @click="store.respondDraw(false)">拒绝继续下</button>
        </div>
      </div>
    </div>

    <!-- 对局结算弹窗 -->
    <div v-if="store.gameOverData" class="modal-mask">
      <div class="modal-card settle-card">
        <h2>
          <template v-if="!store.gameOverData.winnerPlayerId">本局和棋</template>
          <template v-else-if="store.gameOverData.winnerPlayerId === store.myPlayerId">恭喜获胜！</template>
          <template v-else>遗憾落败</template>
        </h2>
        <p class="reason">{{ reasonText(store.gameOverData.reason) }}</p>
        <div class="settle-list">
          <div
            v-for="d in store.gameOverData.details"
            :key="d.playerId || ''"
            class="settle-row"
            :class="{ mine: d.playerId === store.myPlayerId }"
          >
            <strong>
              <span v-if="d.playerId === store.myPlayerId" class="settle-self">(我)</span>{{ d.nickname }}({{ d.color === 1 ? '黑' : '白' }})
            </strong>
            <span v-if="toNum(d.beansDelta)">豆子 {{ formatSigned(toNum(d.beansDelta)) }} → {{ toNum(d.newBeans) }}</span>
            <span v-else>剩余豆子 {{ toNum(d.newBeans) }}</span>
            <span>积分 {{ d.scoreDelta ? formatSigned(d.scoreDelta) : '不变' }} → {{ d.newScore }}</span>
            <span class="settle-result" :class="settleResultClass(d.playerId)">
              {{ settleResultText(d.playerId) }}
            </span>
          </div>
        </div>
        <button class="btn primary full" @click="store.leaveFinishedRoom()">返回大厅</button>
      </div>
    </div>
  </div></main>
</template>

<script setup lang="ts">
import GomokuBoard from './GomokuBoard.vue'
import GameDialog from '../GameDialog.vue'
import NoticeDot from '../NoticeDot.vue'
import ChatPanel from '../ChatPanel.vue'
import { ref } from 'vue'
import { proto } from '../../proto/game_proto'
import { globalConfig } from '../../config/globalConfig'
import { useGameStore } from '../../stores/gameStore'

const store = useGameStore()
const showChat = ref(false)
const boardSize = globalConfig.boardSize
function onResign() {
  if (window.confirm('确认认输并结束本局吗？')) {
    store.resignGame()
  }
}

function colorLabel(c: number): string {
  if (c === proto.GomokuPieceColor.GomokuPieceBlack) {
    return '黑棋'
  }
  if (c === proto.GomokuPieceColor.GomokuPieceWhite) {
    return '白棋'
  }
  return '-'
}

function reasonText(r: number | null | undefined): string {
  switch (r) {
    case proto.GomokuGameOverReason.GomokuGameOverFiveInRow:
      return '结束原因：五子连珠获胜'
    case proto.GomokuGameOverReason.GomokuGameOverResign:
      return '结束原因：一方认输'
    case proto.GomokuGameOverReason.GomokuGameOverDrawAgree:
      return '结束原因：双方协议和棋'
    case proto.GomokuGameOverReason.GomokuGameOverBoardFull:
      return '结束原因：棋盘满子判和'
    default:
      return '对局已结束'
  }
}

function formatSigned(v: number): string {
  return v >= 0 ? `+${v}` : `${v}`
}

function settleResultText(playerId?: string | null): string {
  const winnerId = store.gameOverData?.winnerPlayerId
  if (!winnerId) {
    return '和棋'
  }
  return winnerId === playerId ? '胜利' : '失败'
}

function settleResultClass(playerId?: string | null): string {
  const winnerId = store.gameOverData?.winnerPlayerId
  if (!winnerId) {
    return 'draw'
  }
  return winnerId === playerId ? 'win' : 'lose'
}

function toNum(v: number | { toNumber(): number } | null | undefined): number {
  if (v === null || v === undefined) {
    return 0
  }
  return typeof v === 'number' ? v : v.toNumber()
}
</script>

<style scoped>
.room-scene { background:linear-gradient(#102222b0,#071c20dc),url('../../assets/game/lobby.webp') center/cover fixed; }
.room-header { background:#14282be6; border:1px solid #96835988; padding:12px 16px; }
.room-title h2 { color:#f2d59b;font-family:var(--display); }

.room-page {
  max-width: 1180px;
  margin: 0 auto;
  padding: 18px;
}
.room-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 16px;
}
.room-title {
  display: flex;
  align-items: center;
  gap: 12px;
}
.room-title h2 {
  margin: 0;
  font-size: 19px;
}
.turn-pill {
  background: #334155;
  padding: 5px 12px;
  border-radius: 999px;
  font-size: 13px;
}
.turn-pill.mine {
  background: #059669;
  color: #fff;
  font-weight: 600;
}
.room-actions {
  display: flex;
  gap: 8px;
}
.room-body {
  display: grid;
  grid-template-columns: 1fr 320px;
  gap: 18px;
}
@media (max-width: 920px) {
  .room-body {
    grid-template-columns: 1fr;
  }
}
.board-section {
  background: #182d30ed;
  border: 1px solid #334155;
  border-radius: 14px;
  padding: 16px;
  display: flex;
  flex-direction: column;
  align-items: center;
}
.players-bar {
  width: 100%;
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
  margin-bottom: 14px;
}
.player-card {
  display: flex;
  align-items: center;
  gap: 10px;
  background: #0f172a;
  border: 1px solid #334155;
  border-radius: 10px;
  padding: 10px 12px;
}
.player-card.active {
  border-color: #dec38e;
  box-shadow: 0 0 0 1px #a88d504f;
}
.piece-dot {
  width: 24px;
  height: 24px;
  border-radius: 50%;
  flex-shrink: 0;
}
.piece-dot.black {
  background: #111827;
  border: 1px solid #64748b;
}
.piece-dot.white {
  background: #f8fafc;
}
.pinfo {
  flex: 1;
}
.pname {
  font-weight: 600;
  font-size: 14px;
}
.self-tag {
  background: #2563eb;
  font-size: 11px;
  padding: 1px 6px;
  border-radius: 999px;
  margin-left: 6px;
}
.pmeta {
  font-size: 12px;
  color: #94a3b8;
}
.online-tag {
  font-size: 11px;
  padding: 3px 8px;
  border-radius: 999px;
}
.online-tag.on {
  background: rgba(74, 222, 128, 0.15);
  color: #4ade80;
}
.online-tag.off {
  background: rgba(248, 113, 113, 0.18);
  color: #fca5a5;
}
.board-wrap {
  width: 100%;
  max-width: 560px;
}
.board-footer {
  margin-top: 10px;
  font-size: 12px;
  color: #94a3b8;
}
.chat-panel {
  background: #182d30ed;
  border: 1px solid #334155;
  border-radius: 14px;
  padding: 14px;
  display: flex;
  flex-direction: column;
  height: 640px;
}
.modal-btns {
  display: flex;
  justify-content: center;
  gap: 10px;
}
.settle-card {
  width: 440px;
}
.settle-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 18px;
}
.settle-row {
  position: relative;
  background: #0f172a;
  border: 1px solid transparent;
  border-radius: 8px;
  padding: 10px 68px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 13px;
}
.settle-row.mine {
  border-color: #dec38e88;
  background: #142636;
}
.settle-self {
  color: #f4d386;
  margin-right: 2px;
}
.settle-result {
  position: absolute;
  right: 14px;
  top: 50%;
  transform: translateY(-50%);
  font-size: 13px;
  font-weight: 700;
  padding: 4px 10px;
  border-radius: 999px;
  letter-spacing: .06em;
}
.settle-result.win {
  color: #4ade80;
  background: rgba(74, 222, 128, 0.16);
  border: 1px solid rgba(74, 222, 128, 0.45);
}
.settle-result.lose {
  color: #f87171;
  background: rgba(248, 113, 113, 0.16);
  border: 1px solid rgba(248, 113, 113, 0.45);
}
.settle-result.draw {
  color: #e2c88f;
  background: rgba(226, 200, 143, 0.14);
  border: 1px solid rgba(226, 200, 143, 0.4);
}
.full {
  width: 100%;
  padding: 10px;
}
</style>
