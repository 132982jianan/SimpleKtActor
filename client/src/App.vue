<template>
  <div class="app-root">
    <div v-if="store.toastMessage" class="global-toast" :class="{ err: store.toastIsError }">
      {{ store.toastMessage }}
    </div>

    <LoginView v-if="store.stage === 'login' || store.stage === 'sector'" />
    <LobbyView v-else-if="store.stage === 'lobby'" />
    <DdzRoomView v-else-if="store.stage === 'room' && store.activeGameType === GameDdz" />
    <MjRoomView v-else-if="store.stage === 'room' && store.activeGameType === GameMahjong" />
    <FishRoomView v-else-if="store.stage === 'room' && store.activeGameType === GameFishing" />
    <MobaRoomView v-else-if="store.stage === 'room' && store.activeGameType === GameMoba" />
    <BallRoomView v-else-if="store.stage === 'room' && store.activeGameType === GameBall" />
    <SlgWorldView v-else-if="store.stage === 'room' && store.activeGameType === GameSlg" />
    <GomokuRoomView v-else-if="store.stage === 'room'" />

    <!-- 全局 5v5 好友约战邀请弹窗 -->
    <MobaInviteToast v-if="store.stage === 'lobby'" />

    <!-- 被顶号互踢弹窗 -->
    <div v-if="store.kickedModalMessage" class="modal-mask">
      <div class="modal-card">
        <h3>下线通知</h3>
        <p>{{ store.kickedModalMessage }}</p>
        <button class="btn primary" @click="store.kickedModalMessage = ''">我知道了</button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { proto } from './proto/game_proto'
import { useGameStore } from './stores/gameStore'
import { useDdzStore } from './stores/ddzStore'
import { useMjStore } from './stores/mjStore'
import { useFishStore } from './stores/fishStore'
import { useMobaStore } from './stores/mobaStore'
import { useBallStore } from './stores/ballStore'
import { useSlgStore } from './stores/slgStore'
import { useMailStore } from './stores/mailStore'
import { useItemStore } from './stores/itemStore'
import LoginView from './components/LoginView.vue'
import LobbyView from './components/LobbyView.vue'
import GomokuRoomView from './components/gomoku/GomokuRoomView.vue'
import DdzRoomView from './components/ddz/DdzRoomView.vue'
import MjRoomView from './components/mj/MjRoomView.vue'
import FishRoomView from './components/fish/FishRoomView.vue'
import MobaRoomView from './components/moba/MobaRoomView.vue'
import BallRoomView from './components/ball/BallRoomView.vue'
import SlgWorldView from './components/slg/SlgWorldView.vue'
import MobaInviteToast from './components/moba/MobaInviteToast.vue'

const store = useGameStore()
// 确保各玩法与通用邮件/背包消息监听随应用启动即注册（含断线重连场景）
useDdzStore()
useMjStore()
useFishStore()
useMobaStore()
useBallStore()
useSlgStore()
useMailStore()
useItemStore()
const GameDdz = proto.GameType.GameDdz
const GameMahjong = proto.GameType.GameMahjong
const GameFishing = proto.GameType.GameFishing
const GameMoba = proto.GameType.GameMoba
const GameBall = proto.GameType.GameBall
const GameSlg = proto.GameType.GameSlg
</script>

<style>
* {
  box-sizing: border-box;
}
body {
  margin: 0;
  background: #0f172a;
  color: #e2e8f0;
  font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', 'PingFang SC', 'Microsoft YaHei', sans-serif;
}
.app-root {
  min-height: 100vh;
}
.global-toast {
  position: fixed;
  top: 16px;
  left: 50%;
  transform: translateX(-50%);
  background: #047857;
  color: #fff;
  padding: 10px 20px;
  border-radius: 999px;
  font-size: 14px;
  z-index: 1000;
  box-shadow: 0 10px 30px rgba(0, 0, 0, 0.4);
}
.global-toast.err {
  background: #dc2626;
}
.modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 42, 0.78);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 900;
}
.modal-card {
  background: #1e293b;
  border: 1px solid #475569;
  border-radius: 14px;
  padding: 24px;
  width: 380px;
  max-width: 92vw;
  text-align: center;
}
.modal-card h3 {
  margin: 0 0 12px;
}
.modal-card p {
  color: #cbd5e1;
  margin-bottom: 18px;
}
.btn {
  background: #334155;
  color: #f8fafc;
  border: none;
  border-radius: 8px;
  padding: 8px 14px;
  cursor: pointer;
  font-size: 13px;
  font-weight: 500;
}
.btn:hover:not(:disabled) {
  filter: brightness(1.12);
}
.btn:disabled {
  opacity: 0.48;
  cursor: not-allowed;
}
.btn.primary {
  background: #2563eb;
}
.btn.success {
  background: #059669;
}
.btn.warn {
  background: #d97706;
}
.btn.danger {
  background: #dc2626;
}
.btn.sm {
  padding: 5px 10px;
  font-size: 12px;
}
.input {
  background: #0f172a;
  border: 1px solid #334155;
  color: #f8fafc;
  padding: 8px 12px;
  border-radius: 8px;
  font-size: 14px;
}
</style>
