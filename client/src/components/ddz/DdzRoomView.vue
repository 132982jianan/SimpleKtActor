<template>
  <main class="game-scene ddz-room">
    <!-- 顶部牌桌信息栏 -->
    <header class="ddz-topbar">
      <div class="room-meta">
        <span class="tier-pill">{{ ddz.tierName || '斗地主' }}</span>
        <span class="meta-item">底分 <b>{{ ddz.baseScore }}</b> 豆</span>
        <span class="meta-item mult" :class="{ hot: ddz.multiplier >= 4 }">
          倍数 <b>×{{ ddz.multiplier }}</b>
        </span>
        <span v-if="ddz.bombCount > 0" class="meta-item bomb">炸弹 {{ ddz.bombCount }}</span>
      </div>

      <!-- 3 张底牌槽 -->
      <div class="bottom-cards-bar" aria-label="底牌">
        <span class="bottom-label">底牌</span>
        <div class="bottom-slots">
          <template v-if="ddz.bottomCards.length === 3">
            <DdzCard v-for="c in ddz.bottomCards" :key="c" :card-id="c" size="tiny" />
          </template>
          <template v-else>
            <DdzCard v-for="n in 3" :key="n" back size="tiny" />
          </template>
        </div>
      </div>

      <div class="top-actions">
        <button
          class="scene-btn"
          :class="{ active: ddz.isMyTrustee }"
          :disabled="ddz.phase === DdzPhaseFinished"
          @click="ddz.toggleTrustee(!ddz.isMyTrustee)"
        >
          {{ ddz.isMyTrustee ? '取消托管' : '托管' }}
        </button>
        <button class="scene-btn" @click="chatOpen = !chatOpen">
          聊天 <span v-if="gameStore.roomChats.length" class="chat-cnt">({{ gameStore.roomChats.length }})</span>
        </button>
      </div>
    </header>

    <!-- 牌桌主体：左对手 + 中央桌台 + 右对手 -->
    <section class="table-arena">
      <!-- 左侧对手（上家） -->
      <aside class="opponent left" :class="{ active: ddz.currentTurnSeat === ddz.leftSeatIndex }">
        <div class="seat-card">
          <div class="seat-avatar" :class="{ lord: ddz.leftSeatInfo?.isLandlord }">
            {{ avatarChar(ddz.leftSeatInfo?.brief?.nickname) }}
            <span v-if="ddz.leftSeatInfo?.isLandlord" class="role-chip lord">地主</span>
            <span v-else-if="ddz.landlordSeat >= 0" class="role-chip farmer">农民</span>
          </div>
          <div class="seat-info">
            <strong>{{ ddz.leftSeatInfo?.brief?.nickname || '等待玩家' }}</strong>
            <small>豆 {{ String(ddz.leftSeatInfo?.brief?.beans ?? 0) }}</small>
            <div class="seat-flags">
              <span v-if="ddz.leftSeatInfo && !ddz.leftSeatInfo.online" class="flag offline">离线</span>
              <span v-if="ddz.leftSeatInfo?.trustee" class="flag trustee">托管中</span>
            </div>
          </div>
          <div class="card-counter" :class="{ alarm: (ddz.leftSeatInfo?.cardCount ?? 17) <= 2 }">
            <DdzCard back size="tiny" />
            <span class="cnt-num">{{ ddz.leftSeatInfo?.cardCount ?? 0 }}</span>
            <small v-if="(ddz.leftSeatInfo?.cardCount ?? 0) === 1" class="warn-txt">报单</small>
            <small v-else-if="(ddz.leftSeatInfo?.cardCount ?? 0) === 2" class="warn-txt">报双</small>
          </div>
        </div>
        <div v-if="ddz.currentTurnSeat === ddz.leftSeatIndex && ddz.turnRemainSec > 0" class="turn-clock">
          {{ ddz.turnRemainSec }}s
        </div>
        <div class="seat-bubble left-bubble">
          <template v-if="leftAction">
            <span v-if="leftAction.kind === DdzActionBid" class="bubble-text">
              {{ leftAction.bidScore ? `叫 ${leftAction.bidScore} 分` : '不叫' }}
            </span>
            <span v-else-if="leftAction.kind === DdzActionPass" class="bubble-text pass">不出</span>
            <div v-else-if="leftAction.kind === DdzActionPlay && leftAction.play?.cards?.length" class="played-fan">
              <DdzCard
                v-for="(c, i) in leftAction.play.cards"
                :key="c"
                :card-id="c"
                size="mini"
                :style="{ marginLeft: i === 0 ? '0px' : '-20px' }"
              />
            </div>
          </template>
        </div>
      </aside>

      <!-- 中央出牌特效与牌桌信息 -->
      <div class="center-stage">
        <div v-if="ddz.effectBanner" class="effect-banner">{{ ddz.effectBanner }}</div>
        <div class="phase-indicator">
          <span v-if="ddz.phase === DdzPhaseBidding">
            叫分阶段 · 当前最高 {{ ddz.highestBid }} 分
            <template v-if="ddz.redealCount > 0">（第 {{ ddz.redealCount }} 次重发）</template>
          </span>
          <span v-else-if="ddz.phase === DdzPhasePlaying">
            <template v-if="ddz.lastPlay?.cards?.length">
              当前桌面：{{ patternLabel(ddz.lastPlay.patternType) }}
            </template>
            <template v-else>新一轮自由出牌</template>
          </span>
          <span v-else>对局已结束</span>
        </div>

        <!-- 自己最近一次桌面动作气泡 -->
        <div class="self-bubble">
          <template v-if="myAction">
            <span v-if="myAction.kind === DdzActionBid" class="bubble-text">
              {{ myAction.bidScore ? `叫 ${myAction.bidScore} 分` : '不叫' }}
            </span>
            <span v-else-if="myAction.kind === DdzActionPass" class="bubble-text pass">不出</span>
            <div v-else-if="myAction.kind === DdzActionPlay && myAction.play?.cards?.length" class="played-fan">
              <DdzCard
                v-for="(c, i) in myAction.play.cards"
                :key="c"
                :card-id="c"
                size="mini"
                :style="{ marginLeft: i === 0 ? '0px' : '-18px' }"
              />
            </div>
          </template>
        </div>
      </div>

      <!-- 右侧对手（下家） -->
      <aside class="opponent right" :class="{ active: ddz.currentTurnSeat === ddz.rightSeatIndex }">
        <div class="seat-card">
          <div class="card-counter" :class="{ alarm: (ddz.rightSeatInfo?.cardCount ?? 17) <= 2 }">
            <DdzCard back size="tiny" />
            <span class="cnt-num">{{ ddz.rightSeatInfo?.cardCount ?? 0 }}</span>
            <small v-if="(ddz.rightSeatInfo?.cardCount ?? 0) === 1" class="warn-txt">报单</small>
            <small v-else-if="(ddz.rightSeatInfo?.cardCount ?? 0) === 2" class="warn-txt">报双</small>
          </div>
          <div class="seat-info right-align">
            <strong>{{ ddz.rightSeatInfo?.brief?.nickname || '等待玩家' }}</strong>
            <small>豆 {{ String(ddz.rightSeatInfo?.brief?.beans ?? 0) }}</small>
            <div class="seat-flags">
              <span v-if="ddz.rightSeatInfo && !ddz.rightSeatInfo.online" class="flag offline">离线</span>
              <span v-if="ddz.rightSeatInfo?.trustee" class="flag trustee">托管中</span>
            </div>
          </div>
          <div class="seat-avatar" :class="{ lord: ddz.rightSeatInfo?.isLandlord }">
            {{ avatarChar(ddz.rightSeatInfo?.brief?.nickname) }}
            <span v-if="ddz.rightSeatInfo?.isLandlord" class="role-chip lord">地主</span>
            <span v-else-if="ddz.landlordSeat >= 0" class="role-chip farmer">农民</span>
          </div>
        </div>
        <div v-if="ddz.currentTurnSeat === ddz.rightSeatIndex && ddz.turnRemainSec > 0" class="turn-clock">
          {{ ddz.turnRemainSec }}s
        </div>
        <div class="seat-bubble right-bubble">
          <template v-if="rightAction">
            <span v-if="rightAction.kind === DdzActionBid" class="bubble-text">
              {{ rightAction.bidScore ? `叫 ${rightAction.bidScore} 分` : '不叫' }}
            </span>
            <span v-else-if="rightAction.kind === DdzActionPass" class="bubble-text pass">不出</span>
            <div v-else-if="rightAction.kind === DdzActionPlay && rightAction.play?.cards?.length" class="played-fan">
              <DdzCard
                v-for="(c, i) in rightAction.play.cards"
                :key="c"
                :card-id="c"
                size="mini"
                :style="{ marginLeft: i === 0 ? '0px' : '-20px' }"
              />
            </div>
          </template>
        </div>
      </aside>
    </section>

    <!-- 底部本人操作区与手牌 -->
    <footer class="self-dock">
      <div v-if="ddz.isMyTrustee && ddz.phase !== DdzPhaseFinished" class="trustee-banner">
        <span>智能托管代打中（系统自动代出）</span>
        <button class="gold-sm" @click="ddz.toggleTrustee(false)">取消托管</button>
      </div>

      <!-- 操作按钮栏 -->
      <div class="action-bar">
        <div class="my-badge">
          <span class="role-tag" :class="ddz.mySeatInfo?.isLandlord ? 'lord' : 'farmer'">
            {{ ddz.landlordSeat < 0 ? '待定' : ddz.mySeatInfo?.isLandlord ? '地主' : '农民' }}
          </span>
          <strong>{{ ddz.mySeatInfo?.brief?.nickname || gameStore.player?.nickname }}</strong>
          <small>豆 {{ String(gameStore.player?.beans ?? 0) }} · 余 {{ ddz.myCards.length }} 张</small>
        </div>

        <div class="controls">
          <span v-if="ddz.isMyTurn && ddz.turnRemainSec > 0" class="my-clock">{{ ddz.turnRemainSec }}s</span>

          <!-- 叫分按钮 -->
          <template v-if="ddz.phase === DdzPhaseBidding && ddz.isMyTurn">
            <button class="act-btn muted" @click="ddz.sendBid(0)">不叫</button>
            <button class="act-btn bid" :disabled="ddz.highestBid >= 1" @click="ddz.sendBid(1)">1 分</button>
            <button class="act-btn bid" :disabled="ddz.highestBid >= 2" @click="ddz.sendBid(2)">2 分</button>
            <button class="act-btn gold" :disabled="ddz.highestBid >= 3" @click="ddz.sendBid(3)">3 分</button>
          </template>

          <!-- 出牌按钮 -->
          <template v-else-if="ddz.phase === DdzPhasePlaying && ddz.isMyTurn">
            <button class="act-btn muted" :disabled="ddz.mustLead" @click="ddz.sendPass()">不出</button>
            <button class="act-btn" :disabled="!ddz.selectedCards.length" @click="ddz.resetSelection()">重选</button>
            <button class="act-btn hint" @click="ddz.applyHint()">提示</button>
            <button class="act-btn gold" :disabled="!ddz.canPlaySelected" @click="ddz.playSelectedCards()">出牌</button>
          </template>

          <span v-else-if="ddz.phase !== DdzPhaseFinished" class="wait-hint">
            等待 {{ currentTurnName }} 操作…
          </span>
        </div>

        <div class="pattern-hint">
          <span v-if="ddz.selectedPatternHint" :class="{ valid: ddz.canPlaySelected }">
            {{ ddz.selectedPatternHint }}
          </span>
        </div>
      </div>

      <!-- 本人手牌 -->
      <DdzCardHand
        :cards="ddz.myCards"
        :selected-cards="ddz.selectedCards"
        :is-landlord="!!ddz.mySeatInfo?.isLandlord"
        :disabled="ddz.phase !== DdzPhasePlaying"
        @toggle="ddz.toggleCard"
        @batch-select="ddz.setCardsSelected"
      />
    </footer>

    <!-- 侧边房间聊天抽屉 -->
    <aside v-if="chatOpen" class="chat-drawer">
      <header class="drawer-head">
        <strong>牌桌聊天</strong>
        <button class="btn sm" @click="chatOpen = false">收起</button>
      </header>
      <div class="chat-list">
        <div v-for="msg in gameStore.roomChats" :key="msg.msgUid!" class="chat-line">
          <b>{{ msg.senderName }}：</b><span>{{ msg.content }}</span>
        </div>
        <p v-if="!gameStore.roomChats.length" class="chat-empty">暂无牌桌消息</p>
      </div>
      <form class="chat-form" @submit.prevent="submitChat">
        <input v-model="chatText" class="input" placeholder="说点什么…" maxlength="200" />
        <button class="btn primary sm" type="submit">发送</button>
      </form>
    </aside>

    <!-- 终局结算弹窗 -->
    <DdzSettleModal
      v-if="ddz.gameOverData"
      :data="ddz.gameOverData"
      :my-player-id="gameStore.myPlayerId"
      @back-lobby="ddz.leaveFinishedRoom(false)"
      @rematch="ddz.leaveFinishedRoom(true)"
    />
  </main>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { proto } from '../../proto/game_proto'
import { useGameStore } from '../../stores/gameStore'
import { useDdzStore } from '../../stores/ddzStore'
import { patternLabel } from '../../utils/ddzRules'
import DdzCard from './DdzCard.vue'
import DdzCardHand from './DdzCardHand.vue'
import DdzSettleModal from './DdzSettleModal.vue'

const gameStore = useGameStore()
const ddz = useDdzStore()

const DdzPhaseBidding = proto.DdzPhase.DdzPhaseBidding
const DdzPhasePlaying = proto.DdzPhase.DdzPhasePlaying
const DdzPhaseFinished = proto.DdzPhase.DdzPhaseFinished
const DdzActionBid = proto.DdzLastActionKind.DdzActionBid
const DdzActionPlay = proto.DdzLastActionKind.DdzActionPlay
const DdzActionPass = proto.DdzLastActionKind.DdzActionPass

const chatOpen = ref(false)
const chatText = ref('')

const leftAction = computed(() => ddz.seatLastActions[ddz.leftSeatIndex] || null)
const rightAction = computed(() => ddz.seatLastActions[ddz.rightSeatIndex] || null)
const myAction = computed(() => ddz.seatLastActions[ddz.mySeat] || null)

const currentTurnName = computed(() => {
  const s = ddz.seats.find((item) => item.seat === ddz.currentTurnSeat)
  return s?.brief?.nickname || '其他玩家'
})

function avatarChar(name?: string | null): string {
  return Array.from(name || '牌')[0].toUpperCase()
}

function submitChat() {
  const trimmed = chatText.value.trim()
  if (!trimmed) return
  gameStore.sendChat(proto.ChatChannel.ChatRoom, trimmed, ddz.roomId)
  chatText.value = ''
}
</script>

<style scoped>
.ddz-room {
  background: radial-gradient(ellipse at 50% 42%, #1d4945 0%, #102a2d 58%, #09171a 100%);
  display: grid;
  grid-template-rows: auto 1fr auto;
  overflow: hidden;
}
.ddz-topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 20px;
  background: rgba(8, 22, 25, 0.84);
  border-bottom: 1px solid rgba(202, 173, 114, 0.35);
}
.room-meta {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.tier-pill {
  padding: 4px 12px;
  border-radius: 999px;
  background: linear-gradient(90deg, #a88647, #dfc284);
  color: #281f12;
  font: 700 14px var(--display);
}
.meta-item {
  font-size: 13px;
  color: #cbd7cf;
}
.meta-item b {
  color: #ffe299;
  font-size: 15px;
}
.meta-item.mult.hot b {
  color: #ff9c59;
  font-size: 18px;
}
.meta-item.bomb {
  color: #fca5a5;
  background: rgba(185, 28, 28, 0.25);
  padding: 2px 8px;
  border-radius: 999px;
}
.bottom-cards-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 12px;
  border-radius: 10px;
  background: rgba(14, 34, 38, 0.86);
  border: 1px solid rgba(202, 173, 114, 0.32);
}
.bottom-label {
  font: 600 13px var(--display);
  color: #e4ca90;
  writing-mode: vertical-rl;
  letter-spacing: 0.14em;
}
.bottom-slots {
  display: flex;
  gap: 5px;
}
.top-actions {
  display: flex;
  gap: 8px;
}
.scene-btn.active {
  background: #8f472c;
  border-color: #f4be82;
}
.chat-cnt {
  color: #f3d48c;
}
.table-arena {
  display: grid;
  grid-template-columns: 240px 1fr 240px;
  align-items: center;
  gap: 12px;
  padding: 18px 20px 8px;
  position: relative;
}
.opponent {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.opponent.right {
  align-items: flex-end;
}
.seat-card {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 12px;
  background: rgba(9, 24, 28, 0.8);
  border: 1px solid rgba(187, 159, 104, 0.35);
  transition: border-color 0.2s, box-shadow 0.2s;
}
.opponent.active .seat-card {
  border-color: #f4ce7c;
  box-shadow: 0 0 18px rgba(244, 206, 124, 0.32);
}
.seat-avatar {
  position: relative;
  width: 44px;
  height: 44px;
  border-radius: 10px;
  display: grid;
  place-items: center;
  font: 700 22px var(--display);
  color: #fff2cc;
  background: radial-gradient(at 25% 10%, #4d8a7e, #15393b);
  border: 1px solid #d4b477;
  flex-shrink: 0;
}
.seat-avatar.lord {
  background: radial-gradient(at 25% 10%, #c65336, #5e1d14);
  border-color: #f6c978;
}
.role-chip {
  position: absolute;
  bottom: -6px;
  left: 50%;
  transform: translateX(-50%);
  font-size: 10px;
  padding: 1px 5px;
  border-radius: 4px;
  white-space: nowrap;
  font-weight: 700;
}
.role-chip.lord {
  background: #b93822;
  color: #ffefc7;
}
.role-chip.farmer {
  background: #276355;
  color: #daf7ea;
}
.seat-info {
  display: grid;
  gap: 2px;
  min-width: 0;
}
.seat-info.right-align {
  text-align: right;
}
.seat-info strong {
  font-size: 14px;
  color: #f7ebd1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 105px;
}
.seat-info small {
  font-size: 11px;
  color: #b7c8bf;
}
.seat-flags {
  display: flex;
  gap: 4px;
}
.flag {
  font-size: 10px;
  padding: 1px 5px;
  border-radius: 4px;
}
.flag.offline {
  background: rgba(100, 116, 139, 0.45);
  color: #cbd5e1;
}
.flag.trustee {
  background: rgba(217, 119, 6, 0.35);
  color: #fcd34d;
}
.card-counter {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
}
.cnt-num {
  position: absolute;
  top: 50%;
  left: 50%;
  transform: translate(-50%, -50%);
  font: 800 16px Georgia, serif;
  color: #fff6db;
  text-shadow: 0 2px 6px #000;
}
.card-counter.alarm .cnt-num {
  color: #ff7b7b;
}
.warn-txt {
  margin-top: 2px;
  font-size: 10px;
  color: #fca5a5;
  font-weight: 700;
}
.turn-clock {
  align-self: center;
  width: 38px;
  height: 38px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: rgba(20, 48, 49, 0.9);
  border: 2px solid #f0c978;
  color: #ffe8ad;
  font-weight: 700;
  font-size: 13px;
}
.seat-bubble {
  min-height: 68px;
  display: flex;
  align-items: center;
}
.bubble-text {
  display: inline-block;
  padding: 6px 14px;
  border-radius: 999px;
  background: rgba(12, 30, 34, 0.88);
  border: 1px solid rgba(233, 200, 128, 0.5);
  color: #ffebb6;
  font: 700 15px var(--display);
}
.bubble-text.pass {
  color: #9cb0ab;
  border-color: rgba(156, 176, 171, 0.35);
}
.played-fan {
  display: flex;
  align-items: center;
  flex-wrap: nowrap;
}
.center-stage {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: space-between;
  min-height: 220px;
  gap: 18px;
  position: relative;
}
.effect-banner {
  position: absolute;
  top: 26%;
  padding: 10px 28px;
  border-radius: 999px;
  background: linear-gradient(90deg, rgba(168, 52, 28, 0.92), rgba(212, 134, 42, 0.94));
  border: 2px solid #ffe49e;
  color: #fff8e2;
  font: 700 24px var(--display);
  letter-spacing: 0.14em;
  box-shadow: 0 12px 30px rgba(0, 0, 0, 0.5);
  z-index: 20;
}
.phase-indicator {
  padding: 6px 16px;
  border-radius: 999px;
  background: rgba(8, 22, 26, 0.7);
  border: 1px solid rgba(196, 169, 115, 0.32);
  color: #d7e2d9;
  font-size: 13px;
}
.self-bubble {
  min-height: 68px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.self-dock {
  position: relative;
  padding: 8px 20px 14px;
  background: linear-gradient(180deg, rgba(8, 22, 25, 0.4), rgba(7, 19, 22, 0.94));
  border-top: 1px solid rgba(202, 173, 114, 0.28);
}
.trustee-banner {
  display: flex;
  justify-content: center;
  align-items: center;
  gap: 14px;
  padding: 7px 14px;
  margin-bottom: 8px;
  border-radius: 8px;
  background: rgba(154, 72, 32, 0.32);
  border: 1px solid rgba(244, 185, 110, 0.5);
  font-size: 13px;
  color: #ffe3b0;
}
.gold-sm {
  border-radius: 5px;
  border: 1px solid #dfb972;
  background: linear-gradient(100deg, #bc9a58, #f2d99a);
  color: #2b2113;
  padding: 4px 12px;
  font-weight: 700;
  font-size: 12px;
}
.action-bar {
  display: grid;
  grid-template-columns: 1fr auto 1fr;
  align-items: center;
  gap: 12px;
  margin-bottom: 4px;
}
.my-badge {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: #e6dfd0;
}
.my-badge small {
  color: #b7c8bf;
}
.role-tag {
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 4px;
  font-weight: 700;
}
.role-tag.lord {
  background: #b93822;
  color: #ffefc7;
}
.role-tag.farmer {
  background: #276355;
  color: #daf7ea;
}
.controls {
  display: flex;
  align-items: center;
  gap: 10px;
}
.my-clock {
  width: 34px;
  height: 34px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  border: 2px solid #f2ca77;
  color: #ffeaad;
  font-weight: 700;
  font-size: 13px;
}
.act-btn {
  border-radius: 7px;
  border: 1px solid #7f9a94;
  background: #1f3c3f;
  color: #f4eedf;
  padding: 8px 18px;
  font: 700 15px var(--display);
  letter-spacing: 0.08em;
}
.act-btn.muted {
  background: #2b3a3e;
  border-color: #6b7d80;
}
.act-btn.hint {
  background: #26594f;
  border-color: #6eb8a3;
}
.act-btn.bid {
  background: #295264;
  border-color: #7ab5cc;
}
.act-btn.gold {
  background: linear-gradient(100deg, #b99755, #f5dfa2 50%, #cca760);
  border-color: #eed190;
  color: #2b2112;
}
.wait-hint {
  font-size: 13px;
  color: #bfd0c7;
}
.pattern-hint {
  text-align: right;
  font-size: 13px;
  color: #f59c9c;
}
.pattern-hint .valid {
  color: #79e6a8;
  font-weight: 600;
}
.chat-drawer {
  position: fixed;
  right: 16px;
  top: 66px;
  bottom: 18px;
  width: 300px;
  max-width: 88vw;
  background: rgba(11, 25, 29, 0.96);
  border: 1px solid #be9f67;
  border-radius: 12px;
  display: grid;
  grid-template-rows: auto 1fr auto;
  z-index: 600;
  box-shadow: 0 14px 36px rgba(0, 0, 0, 0.55);
}
.drawer-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 10px 14px;
  border-bottom: 1px solid rgba(190, 159, 103, 0.3);
  color: #f3da9e;
}
.chat-list {
  padding: 10px 14px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 13px;
}
.chat-line b {
  color: #edd294;
}
.chat-empty {
  color: #93a7a0;
  text-align: center;
}
.chat-form {
  display: flex;
  gap: 8px;
  padding: 10px;
  border-top: 1px solid rgba(190, 159, 103, 0.3);
}
.chat-form .input {
  flex: 1;
  min-width: 0;
}
@media (max-width: 820px) {
  .table-arena {
    grid-template-columns: 1fr 1fr;
    grid-template-rows: auto auto;
  }
  .center-stage {
    grid-column: 1 / -1;
    order: 3;
    min-height: 110px;
  }
  .action-bar {
    grid-template-columns: 1fr;
    justify-items: center;
  }
  .pattern-hint {
    text-align: center;
  }
}
</style>
