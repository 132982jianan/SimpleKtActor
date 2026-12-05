<template>
  <div class="action-layer">
    <!-- 托管状态提示条 -->
    <div v-if="mj.isMyTrustee && mj.phase !== MjPhaseFinished" class="trustee-banner">
      <span>托管代打中（可胡自动胡，其余自动过 / 摸什么打什么）</span>
      <button class="btn warn sm" @click="mj.toggleTrustee(false)">取消托管</button>
    </div>

    <!-- 吃牌多组合选择浮层 -->
    <div v-if="showChiPicker && claimChiOptions.length > 1" class="sub-picker">
      <small>选择吃牌组合（目标：{{ tileShortName(mj.pendingClaim?.targetTile ?? -1) }}）</small>
      <div class="picker-row">
        <button
          v-for="(opt, idx) in claimChiOptions"
          :key="idx"
          class="picker-item"
          @click="chooseChi(opt.handTile1!, opt.handTile2!)"
        >
          <MjTile :tile="opt.handTile1!" size="xs" stance="flat" />
          <MjTile :tile="mj.pendingClaim?.targetTile ?? -1" size="xs" stance="flat" highlight />
          <MjTile :tile="opt.handTile2!" size="xs" stance="flat" />
        </button>
      </div>
    </div>

    <!-- 出牌期多杠牌选择浮层 -->
    <div v-if="showGangPicker && allSelfGangTiles.length > 1" class="sub-picker">
      <small>选择要开杠的牌</small>
      <div class="picker-row">
        <button
          v-for="item in allSelfGangTiles"
          :key="`${item.kind}-${item.tile}`"
          class="picker-item"
          @click="chooseSelfGang(item.tile)"
        >
          <MjTile :tile="item.tile" size="xs" stance="flat" />
          <span class="picker-tag">{{ item.kind }}</span>
        </button>
      </div>
    </div>

    <!-- 动态主操作按钮组（胡 / 杠 / 碰 / 吃 / 过 / 出牌） -->
    <div v-if="!mj.isMyTrustee && hasAnyAction" class="action-bar">
      <!-- 响应窗口按钮 -->
      <template v-if="mj.pendingClaim">
        <span class="window-hint">
          {{ mj.pendingClaim.windowKind === MjClaimWindowQiangGang ? '抢杠胡窗口' : '操作响应' }}
          · <b>{{ mj.turnRemainSec }}s</b>
        </span>
        <button v-if="mj.pendingClaim.canHu" class="act-btn hu" @click="mj.sendHu()">
          {{ mj.pendingClaim.windowKind === MjClaimWindowQiangGang ? '抢杠胡' : '胡' }}
        </button>
        <button v-if="mj.pendingClaim.canZhiGang" class="act-btn gang" @click="mj.sendGang(mj.pendingClaim.targetTile ?? -1)">
          直杠
        </button>
        <button v-if="mj.pendingClaim.canPeng" class="act-btn peng" @click="mj.sendPeng()">
          碰
        </button>
        <button v-if="claimChiOptions.length" class="act-btn chi" @click="onClickChi">
          吃
        </button>
        <button class="act-btn pass" @click="onClickPass">过</button>
      </template>

      <!-- 出牌期自摸 / 暗杠 / 补杠 / 确认出牌 -->
      <template v-else-if="mj.isMyDiscardTurn">
        <button v-if="mj.canSelfHu" class="act-btn hu" @click="mj.sendHu()">自摸胡</button>
        <button v-if="allSelfGangTiles.length" class="act-btn gang" @click="onClickSelfGang">
          {{ allSelfGangTiles.length === 1 ? allSelfGangTiles[0].kind : '杠' }}
        </button>
        <button
          v-if="mj.selectedTileValue >= 0"
          class="act-btn discard"
          @click="mj.sendDiscard(mj.selectedTileValue)"
        >
          打出 {{ tileShortName(mj.selectedTileValue) }}
        </button>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { proto } from '../../proto/game_proto'
import { useMjStore } from '../../stores/mjStore'
import { tileShortName } from '../../utils/mjRules'
import MjTile from './MjTile.vue'

const mj = useMjStore()
const MjPhaseFinished = proto.MjPhase.MjPhaseFinished
const MjClaimWindowQiangGang = proto.MjClaimWindowKind.MjClaimWindowQiangGang

const showChiPicker = ref(false)
const showGangPicker = ref(false)

const claimChiOptions = computed(() => mj.pendingClaim?.chiOptions || [])

const allSelfGangTiles = computed(() => {
  const list: { tile: number; kind: string }[] = []
  for (const t of mj.selfAnGangTiles) {
    list.push({ tile: t, kind: '暗杠' })
  }
  for (const t of mj.selfBuGangTiles) {
    list.push({ tile: t, kind: '补杠' })
  }
  return list
})

const hasAnyAction = computed(() => {
  if (mj.phase === MjPhaseFinished) return false
  if (mj.pendingClaim) return true
  if (mj.isMyDiscardTurn) {
    return mj.canSelfHu || allSelfGangTiles.value.length > 0 || mj.selectedTileValue >= 0
  }
  return false
})

watch(
  () => [mj.pendingClaim, mj.isMyDiscardTurn, mj.selfAnGangTiles.length, mj.selfBuGangTiles.length],
  () => {
    showChiPicker.value = false
    showGangPicker.value = false
  },
)

function onClickChi() {
  if (claimChiOptions.value.length === 1) {
    const opt = claimChiOptions.value[0]
    mj.sendChi(opt.handTile1!, opt.handTile2!)
  } else {
    showChiPicker.value = !showChiPicker.value
  }
}

function chooseChi(tile1: number, tile2: number) {
  showChiPicker.value = false
  mj.sendChi(tile1, tile2)
}

function onClickSelfGang() {
  if (allSelfGangTiles.value.length === 1) {
    mj.sendGang(allSelfGangTiles.value[0].tile)
  } else {
    showGangPicker.value = !showGangPicker.value
  }
}

function chooseSelfGang(tile: number) {
  showGangPicker.value = false
  mj.sendGang(tile)
}

function onClickPass() {
  showChiPicker.value = false
  mj.sendPass()
}
</script>

<style scoped>
.action-layer {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
}
.trustee-banner {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 8px 16px;
  border-radius: 999px;
  background: rgba(120, 53, 15, 0.9);
  border: 1px solid #fbbf24;
  color: #fef3c7;
  font-size: 13px;
}
.sub-picker {
  padding: 8px 14px;
  border-radius: 10px;
  background: rgba(11, 30, 34, 0.95);
  border: 1px solid #e6c67c;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
}
.sub-picker small {
  color: #f3d9a4;
  font-size: 12px;
}
.picker-row {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
}
.picker-item {
  display: flex;
  align-items: center;
  gap: 3px;
  padding: 5px 8px;
  border-radius: 7px;
  border: 1px solid #93c5fd88;
  background: rgba(30, 58, 95, 0.65);
  cursor: pointer;
}
.picker-item:hover {
  border-color: #fbbf24;
  background: rgba(51, 88, 128, 0.85);
}
.picker-tag {
  font-size: 12px;
  color: #fde68a;
  margin-left: 4px;
}
.action-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  justify-content: center;
}
.window-hint {
  font-size: 13px;
  color: #fde68a;
  background: rgba(15, 34, 38, 0.88);
  border: 1px solid rgba(251, 191, 36, 0.45);
  padding: 5px 12px;
  border-radius: 999px;
}
.act-btn {
  min-width: 64px;
  height: 44px;
  padding: 0 18px;
  border-radius: 999px;
  border: 2px solid transparent;
  font: 700 18px var(--display, serif);
  cursor: pointer;
  box-shadow: 0 6px 16px rgba(0, 0, 0, 0.45);
  transition: transform 0.14s ease, filter 0.14s ease;
}
.act-btn:hover {
  transform: translateY(-2px);
  filter: brightness(1.1);
}
.act-btn.hu {
  background: linear-gradient(145deg, #ef4444, #b91c1c);
  border-color: #fde047;
  color: #fffbeb;
  animation: huPulse 1.2s infinite;
}
.act-btn.gang {
  background: linear-gradient(145deg, #d97706, #92400e);
  border-color: #fcd34d;
  color: #fffbeb;
}
.act-btn.peng {
  background: linear-gradient(145deg, #0d9488, #115e59);
  border-color: #99f6e4;
  color: #f0fdfa;
}
.act-btn.chi {
  background: linear-gradient(145deg, #2563eb, #1e40af);
  border-color: #93c5fd;
  color: #eff6ff;
}
.act-btn.discard {
  background: linear-gradient(145deg, #eab308, #b45309);
  border-color: #fef08a;
  color: #271a07;
  font-size: 15px;
}
.act-btn.pass {
  background: rgba(51, 65, 85, 0.92);
  border-color: #94a3b8;
  color: #e2e8f0;
  font-size: 15px;
}
@keyframes huPulse {
  0%, 100% { box-shadow: 0 0 0 0 rgba(250, 204, 21, 0.6), 0 6px 16px rgba(0, 0, 0, 0.45); }
  50% { box-shadow: 0 0 0 8px rgba(250, 204, 21, 0), 0 6px 16px rgba(0, 0, 0, 0.45); }
}
</style>
