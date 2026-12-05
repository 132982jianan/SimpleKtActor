<template>
  <main class="mj-room-stage">
    <!-- 底层：全屏 Three.js 3D 立体透视麻将牌桌（红木桌框 + 祥云绒布 + 3D罗盘 + 左右对家立体麻将牌与四家牌河） -->
    <MjTable3D
      :seats="tableSeats"
      :active-rel="activeRel"
      :winds="relativeWinds"
      :countdown-text="countdownText"
      :countdown-urgent="mj.turnRemainSec > 0 && mj.turnRemainSec <= 5"
      :wall-remain="mj.wallRemainCount"
      :latest-discard-rel="latestDiscardRel"
      :latest-discard-idx="latestDiscardIdx"
      :table-watermark="tableWatermark"
    />

    <!-- 顶层 HUD 交互层（透明穿透，不遮挡 3D 桌台） -->
    <div class="mj-hud-layer">
      <!-- 左上角：经典场次与底分面板（对齐参考图左上角半透明信息卡） -->
      <section class="hud-top-left">
        <div class="room-pill-head">
          <span class="tier-badge">{{ mj.tierName || '经典大众麻将' }}</span>
          <span class="wall-chip">余 <b>{{ mj.wallRemainCount }}</b> 张</span>
        </div>
        <div class="room-info-card">
          <div class="info-row">
            <span>场次底分：</span>
            <b>{{ mj.baseScore }} 豆</b>
          </div>
          <div class="info-row">
            <span>封顶倍率：</span>
            <b>×{{ mj.maxMultiplier }} 倍</b>
          </div>
        </div>
      </section>

      <!-- 右上角与右侧功能按钮列（对齐参考图右侧圆角快捷图标） -->
      <aside class="hud-right-tools">
        <button
          class="tool-btn"
          :class="{ active: mj.isMyTrustee }"
          :disabled="mj.phase === MjPhaseFinished"
          @click="mj.toggleTrustee(!mj.isMyTrustee)"
        >
          <span class="tool-icon">🤖</span>
          <span>{{ mj.isMyTrustee ? '取消托管' : '托管' }}</span>
        </button>
        <button class="tool-btn" :class="{ active: chatOpen }" @click="chatOpen = !chatOpen">
          <span class="tool-icon">💬</span>
          <span>聊天</span>
          <i v-if="gameStore.roomChats.length" class="tool-dot">{{ gameStore.roomChats.length }}</i>
        </button>
      </aside>

      <!-- 对家（上方）玩家名牌：位于桌面上方右侧，与参考图对家位置一致 -->
      <div class="seat-anchor anchor-top">
        <MjSeatBadge
          :name="mj.topSeatInfo?.brief?.nickname || '对家'"
          :wind="relativeWinds[2]"
          :dealer="!!mj.topSeatInfo?.isDealer"
          :active="mj.currentTurnSeat === mj.topSeatIndex"
          :beans-text="formatBeans(mj.topSeatInfo?.brief?.beans)"
          :hand-count="mj.topSeatInfo?.handCount ?? 0"
          :offline="!!mj.topSeatInfo && !mj.topSeatInfo.online"
          :trustee="!!mj.topSeatInfo?.trustee"
          align="top"
          compact
        />
      </div>

      <!-- 上家（左侧）玩家名牌：稳居左侧锦缎边框外侧，绝不遮挡左家立体麻将牌 -->
      <div class="seat-anchor anchor-left">
        <MjSeatBadge
          :name="mj.leftSeatInfo?.brief?.nickname || '上家'"
          :wind="relativeWinds[3]"
          :dealer="!!mj.leftSeatInfo?.isDealer"
          :active="mj.currentTurnSeat === mj.leftSeatIndex"
          :beans-text="formatBeans(mj.leftSeatInfo?.brief?.beans)"
          :hand-count="mj.leftSeatInfo?.handCount ?? 0"
          :offline="!!mj.leftSeatInfo && !mj.leftSeatInfo.online"
          :trustee="!!mj.leftSeatInfo?.trustee"
          align="left"
        />
      </div>

      <!-- 下家（右侧）玩家名牌：稳居右侧锦缎边框外侧，绝不遮挡右家立体麻将牌 -->
      <div class="seat-anchor anchor-right">
        <MjSeatBadge
          :name="mj.rightSeatInfo?.brief?.nickname || '下家'"
          :wind="relativeWinds[1]"
          :dealer="!!mj.rightSeatInfo?.isDealer"
          :active="mj.currentTurnSeat === mj.rightSeatIndex"
          :beans-text="formatBeans(mj.rightSeatInfo?.brief?.beans)"
          :hand-count="mj.rightSeatInfo?.handCount ?? 0"
          :offline="!!mj.rightSeatInfo && !mj.rightSeatInfo.online"
          :trustee="!!mj.rightSeatInfo?.trustee"
          align="right"
        />
      </div>

      <!-- 己方（左下）玩家名牌：对齐参考图左下角名牌位 -->
      <div class="seat-anchor anchor-self">
        <MjSeatBadge
          :name="mj.mySeatInfo?.brief?.nickname || gameStore.player?.nickname || '我'"
          :wind="relativeWinds[0]"
          :dealer="!!mj.mySeatInfo?.isDealer"
          :active="mj.isMyDiscardTurn"
          :beans-text="formatBeans(gameStore.player?.beans)"
          :trustee="mj.isMyTrustee"
          align="bottom"
          compact
        />
      </div>

      <!-- 吃/碰/杠/胡 中央烫金特效横幅 -->
      <transition name="fx-pop">
        <div v-if="mj.effectBanner" class="effect-burst" role="status">
          {{ mj.effectBanner }}
        </div>
      </transition>

      <!-- 底部本人交互区：听牌浮条 + 吃碰杠胡按钮 + 出牌提示 + 本人手牌与副露 -->
      <footer class="self-dock">
        <div class="self-overlays">
          <MjTingBar
            v-if="mj.selectedTingCandidates.length && mj.selectedTileValue >= 0"
            :discard-tile="mj.selectedTileValue"
            :candidates="mj.selectedTingCandidates"
          />
          <MjActionBar />
          <div v-if="mj.isMyDiscardTurn && !mj.isMyTrustee && !mj.pendingClaim" class="turn-guide">
            轮到您出牌 · 单击选牌，再次点击或双击打出
          </div>
        </div>
        <MjHandArea />
      </footer>
    </div>

    <!-- 房间聊天抽屉 -->
    <aside v-if="chatOpen" class="chat-drawer" aria-label="麻将房间聊天">
      <header class="chat-head">
        <strong>雀桌实时聊天</strong>
        <button class="btn sm" @click="chatOpen = false">关闭</button>
      </header>
      <div ref="chatListEl" class="chat-list">
        <p v-if="!gameStore.roomChats.length" class="chat-empty">暂无聊天消息，和雀友打个招呼吧~</p>
        <div v-for="msg in gameStore.roomChats" :key="msg.msgUid!" class="chat-item">
          <b>{{ msg.senderName }}:</b>
          <span>{{ msg.content }}</span>
        </div>
      </div>
      <form class="chat-form" @submit.prevent="sendRoomChat">
        <input v-model="chatInput" class="input" placeholder="输入桌内聊天…" maxlength="200" />
        <button class="btn primary sm" type="submit">发送</button>
      </form>
    </aside>

    <!-- 终局摊牌与番型结算弹窗 -->
    <MjSettleModal
      v-if="mj.gameOverData"
      :data="mj.gameOverData"
      :my-seat="mj.mySeat"
      @back="mj.leaveFinishedRoom(false)"
      @rematch="mj.leaveFinishedRoom(true)"
    />
  </main>
</template>

<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { proto } from '../../proto/game_proto'
import type { ProtoView } from '../../net/protoView'
import { useGameStore } from '../../stores/gameStore'
import { useMjStore } from '../../stores/mjStore'
import MjTable3D, { type Mj3dSeatView } from './MjTable3D.vue'
import MjSeatBadge from './MjSeatBadge.vue'
import MjTingBar from './MjTingBar.vue'
import MjActionBar from './MjActionBar.vue'
import MjHandArea from './MjHandArea.vue'
import MjSettleModal from './MjSettleModal.vue'

const gameStore = useGameStore()
const mj = useMjStore()

const MjPhaseFinished = proto.MjPhase.MjPhaseFinished
const MjMeldAnGang = proto.MjMeldType.MjMeldAnGang
const WIND_CYCLE = ['东', '南', '西', '北']

const chatOpen = ref(false)
const chatInput = ref('')
const chatListEl = ref<HTMLElement | null>(null)

function formatBeans(val: string | number | null | undefined): string {
  const n = Number(val ?? 0)
  if (!Number.isFinite(n)) return '0'
  if (Math.abs(n) >= 100000) {
    return `${(n / 10000).toFixed(1)}万`
  }
  return n.toLocaleString('zh-CN')
}

function windForSeat(absSeat: number): string {
  const offset = ((absSeat - mj.dealerSeat) % 4 + 4) % 4
  return WIND_CYCLE[offset]
}

const relativeWinds = computed<[string, string, string, string]>(() => [
  windForSeat(mj.mySeat),
  windForSeat(mj.rightSeatIndex),
  windForSeat(mj.topSeatIndex),
  windForSeat(mj.leftSeatIndex),
])

const activeRel = computed<number>(() => {
  if (mj.currentTurnSeat < 0) return -1
  if (mj.currentTurnSeat === mj.mySeat) return 0
  if (mj.currentTurnSeat === mj.rightSeatIndex) return 1
  if (mj.currentTurnSeat === mj.topSeatIndex) return 2
  if (mj.currentTurnSeat === mj.leftSeatIndex) return 3
  return -1
})

const countdownText = computed(() => {
  if (mj.turnRemainSec <= 0) return '--'
  return String(mj.turnRemainSec).padStart(2, '0')
})

const tableWatermark = computed(() => {
  const name = mj.tierName || '经典大众麻将'
  return `经典麻将 · ${name}`
})

function buildSeat3dView(
  absSeat: number,
  info: ProtoView<proto.IMjSeatInfo> | null,
): Mj3dSeatView {
  const handCount = info?.handCount ?? 0
  const melds = (info?.melds || []).map((m) => ({
    tiles: m.tiles ? [...m.tiles] : [],
    anGangHidden: m.meldType === MjMeldAnGang,
  }))
  const discards = info?.discards ? [...info.discards] : []
  const isTurnAndHasDrawn =
    mj.currentTurnSeat === absSeat &&
    mj.phase === proto.MjPhase.MjPhaseWaitDiscard &&
    handCount % 3 === 2

  return {
    seat: absSeat,
    handCount,
    hasDrawnGap: isTurnAndHasDrawn,
    melds,
    discards,
  }
}

const tableSeats = computed<[Mj3dSeatView, Mj3dSeatView, Mj3dSeatView, Mj3dSeatView]>(() => [
  buildSeat3dView(mj.mySeat, mj.mySeatInfo),
  buildSeat3dView(mj.rightSeatIndex, mj.rightSeatInfo),
  buildSeat3dView(mj.topSeatIndex, mj.topSeatInfo),
  buildSeat3dView(mj.leftSeatIndex, mj.leftSeatInfo),
])

const latestDiscardRel = computed<number>(() => {
  if (mj.lastDiscardSeat < 0) return -1
  if (mj.lastDiscardSeat === mj.mySeat) return 0
  if (mj.lastDiscardSeat === mj.rightSeatIndex) return 1
  if (mj.lastDiscardSeat === mj.topSeatIndex) return 2
  if (mj.lastDiscardSeat === mj.leftSeatIndex) return 3
  return -1
})

const latestDiscardIdx = computed<number>(() => {
  const rel = latestDiscardRel.value
  if (rel < 0) return -1
  const list = tableSeats.value[rel].discards
  return list.length > 0 ? list.length - 1 : -1
})

function sendRoomChat() {
  const text = chatInput.value.trim()
  if (!text) return
  gameStore.sendChat(proto.ChatChannel.ChatRoom, text)
  chatInput.value = ''
}

watch(
  () => gameStore.roomChats.length,
  async () => {
    await nextTick()
    if (chatListEl.value) {
      chatListEl.value.scrollTop = chatListEl.value.scrollHeight
    }
  },
)
</script>

<style scoped>
.mj-room-stage {
  position: relative;
  width: 100vw;
  height: 100vh;
  height: 100svh;
  overflow: hidden;
  background: #280d18;
  color: #f6eedb;
  user-select: none;
  font-family: 'Microsoft YaHei', 'PingFang SC', sans-serif;
}

.mj-hud-layer {
  position: relative;
  z-index: 10;
  width: 100%;
  height: 100%;
  pointer-events: none;
}

/* 左上角场次与底分卡 */
.hud-top-left {
  position: absolute;
  top: 14px;
  left: 16px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  pointer-events: auto;
}

.room-pill-head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.tier-badge {
  padding: 4px 12px;
  border-radius: 999px;
  background: linear-gradient(100deg, #b8893c, #f0d082 55%, #c49342);
  color: #261909;
  font-weight: 800;
  font-size: 13px;
  box-shadow: 0 3px 10px rgba(0, 0, 0, 0.42);
}

.wall-chip {
  padding: 4px 10px;
  border-radius: 999px;
  background: rgba(8, 28, 34, 0.82);
  border: 1px solid rgba(94, 234, 212, 0.45);
  color: #b7ece4;
  font-size: 12px;
}
.wall-chip b {
  color: #5eead4;
}

.room-info-card {
  padding: 8px 13px;
  border-radius: 10px;
  background: rgba(18, 12, 22, 0.72);
  border: 1px solid rgba(226, 191, 118, 0.32);
  backdrop-filter: blur(5px);
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12px;
  color: #dfd3be;
  box-shadow: 0 6px 16px rgba(0, 0, 0, 0.35);
}
.info-row {
  display: flex;
  justify-content: space-between;
  gap: 10px;
}
.info-row b {
  color: #fde68a;
}

/* 右侧功能工具栏 */
.hud-right-tools {
  position: absolute;
  top: 14px;
  right: 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  pointer-events: auto;
}

.tool-btn {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-width: 86px;
  padding: 8px 12px;
  border-radius: 999px;
  border: 1px solid rgba(235, 200, 128, 0.48);
  background: linear-gradient(160deg, rgba(22, 16, 28, 0.84), rgba(11, 30, 36, 0.88));
  color: #f8efd8;
  font-size: 12px;
  font-weight: 700;
  cursor: pointer;
  box-shadow: 0 5px 14px rgba(0, 0, 0, 0.42);
  transition: transform 0.14s ease, border-color 0.14s ease, background 0.14s ease;
}
.tool-btn:hover:not(:disabled) {
  transform: translateY(-1px);
  border-color: #fde047;
}
.tool-btn.active {
  background: linear-gradient(145deg, #c2650c, #8a3f07);
  border-color: #fde047;
  color: #fffbeb;
}
.tool-btn:disabled {
  opacity: 0.45;
  cursor: default;
}
.tool-icon {
  font-size: 14px;
  line-height: 1;
}
.tool-dot {
  position: absolute;
  top: -5px;
  right: -4px;
  min-width: 18px;
  height: 18px;
  padding: 0 4px;
  border-radius: 999px;
  background: #dc2626;
  color: #fff;
  font-style: normal;
  font-size: 10px;
  font-weight: 800;
  display: grid;
  place-items: center;
  border: 1px solid #fecaca;
}

/* 四方位玩家名牌定位（精准锚定在 3D 桌台外侧，绝不遮挡牌面） */
.seat-anchor {
  position: absolute;
  z-index: 15;
}
.anchor-top {
  top: 12px;
  right: max(120px, 16vw);
}
.anchor-left {
  left: 14px;
  top: 40%;
  transform: translateY(-50%);
}
.anchor-right {
  right: 14px;
  top: 40%;
  transform: translateY(-50%);
}
.anchor-self {
  left: 14px;
  bottom: 18px;
}

/* 中央吃碰杠胡特效横幅 */
.effect-burst {
  position: absolute;
  top: 34%;
  left: 50%;
  transform: translate(-50%, -50%);
  padding: 10px 34px;
  border-radius: 999px;
  background: linear-gradient(100deg, rgba(168, 42, 16, 0.94), rgba(217, 119, 6, 0.94), rgba(168, 42, 16, 0.94));
  border: 2px solid #fef08a;
  color: #fffbeb;
  font: 900 24px 'STKaiti', 'KaiTi', serif;
  letter-spacing: 0.14em;
  text-shadow: 0 2px 6px rgba(0, 0, 0, 0.65);
  box-shadow:
    0 0 28px rgba(250, 204, 21, 0.65),
    0 12px 30px rgba(0, 0, 0, 0.6);
  z-index: 30;
}
.fx-pop-enter-active,
.fx-pop-leave-active {
  transition: opacity 0.24s ease, transform 0.24s cubic-bezier(0.22, 1, 0.36, 1);
}
.fx-pop-enter-from,
.fx-pop-leave-to {
  opacity: 0;
  transform: translate(-50%, -50%) scale(0.76);
}

/* 底部己方控制与手牌停靠区 */
.self-dock {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 10px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  z-index: 20;
  pointer-events: none;
}

.self-overlays {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  pointer-events: auto;
}

.turn-guide {
  padding: 4px 16px;
  border-radius: 999px;
  background: rgba(9, 32, 38, 0.78);
  border: 1px solid rgba(251, 191, 36, 0.5);
  color: #fef08a;
  font-size: 12px;
  letter-spacing: 0.04em;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.35);
}

/* 聊天抽屉 */
.chat-drawer {
  position: fixed;
  right: 16px;
  top: 106px;
  bottom: 24px;
  width: 316px;
  max-width: 90vw;
  background: rgba(12, 24, 30, 0.95);
  border: 1px solid rgba(226, 191, 118, 0.65);
  border-radius: 14px;
  display: flex;
  flex-direction: column;
  z-index: 300;
  box-shadow: 0 18px 46px rgba(0, 0, 0, 0.68);
  backdrop-filter: blur(8px);
}
.chat-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 10px 14px;
  border-bottom: 1px solid rgba(201, 166, 97, 0.28);
  color: #fde68a;
}
.chat-list {
  flex: 1;
  overflow: auto;
  padding: 10px 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: 13px;
}
.chat-empty {
  color: #94a3b8;
  text-align: center;
  margin-top: 24px;
}
.chat-item b {
  color: #fcd34d;
  margin-right: 6px;
}
.chat-form {
  display: flex;
  gap: 8px;
  padding: 10px;
  border-top: 1px solid rgba(201, 166, 97, 0.28);
}
.chat-form input {
  flex: 1;
  min-width: 0;
}

@media (max-width: 960px) {
  .anchor-self {
    bottom: 104px;
    left: 10px;
  }
  .anchor-top {
    right: 108px;
  }
}
</style>
