<template>
  <div class="fish-tier-dialog">
    <div class="top-wallet">
      <div class="wallet-nums">
        <span>大厅豆子 <b class="gold">{{ String(gameStore.player?.beans ?? fish.shopBeans ?? '0') }}</b></span>
        <span>子弹库存 <b class="ammo">{{ String(gameStore.player?.fishBullets ?? fish.shopAvailableBullets ?? '0') }}</b></span>
      </div>
      <div class="wallet-actions">
        <button class="btn warn sm" @click="showShop = true">补充弹药</button>
        <button class="btn sm" @click="fish.requestTierList()">刷新</button>
      </div>
    </div>

    <div v-if="fish.tiersLoading && fish.tiers.length === 0" class="loading-box">正在加载深海捕鱼场次...</div>

    <div v-else class="tier-list">
      <article v-for="tier in fish.tiers" :key="tier.tierId ?? 0" class="tier-card">
        <div class="tier-main">
          <div class="tier-info">
            <div class="tier-title">
              <h4>{{ tier.name }}</h4>
              <span class="cannon-pill">炮倍 {{ tier.minCannonLevel }}x ~ {{ tier.maxCannonLevel }}x</span>
              <span class="scale-pill">奖励 {{ tier.rewardScalePct }}%</span>
            </div>
            <p class="hint">{{ tier.hint }} · 当前活跃 {{ tier.activeRoomCount || 0 }} 房 / {{ tier.totalPlayers || 0 }} 人</p>
          </div>
          <div class="tier-btns">
            <button class="btn primary" @click="enterQuick(tier.tierId || 1)">快速进场</button>
            <button class="btn" @click="toggleRoomList(tier.tierId || 1)">
              {{ expandedTierId === tier.tierId ? '收起房间' : '选房间' }}
            </button>
          </div>
        </div>

        <div v-if="expandedTierId === tier.tierId" class="room-list-box">
          <div v-if="fish.roomsLoadingTier === tier.tierId" class="room-empty">正在查询该场次房间...</div>
          <div v-else-if="(fish.roomsByTier[tier.tierId || 0] || []).length === 0" class="room-empty">
            当前暂无活跃房间，点击上方「快速进场」将立即为您开辟新海域！
          </div>
          <div v-else class="room-chips">
            <button
              v-for="room in fish.roomsByTier[tier.tierId || 0]"
              :key="room.roomId"
              class="room-chip"
              :disabled="(room.spectatorCount || 0) >= (room.maxSpectators || 10)"
              @click="enterSpecific(tier.tierId || 1, String(room.roomId || '0'))"
            >
              <strong>#{{ room.roomId }}</strong>
              <span>座位 {{ room.seatedCount || 0 }}/{{ room.maxSeats || 4 }}</span>
              <span>观战 {{ room.spectatorCount || 0 }}/{{ room.maxSpectators || 10 }}</span>
            </button>
          </div>
        </div>
      </article>
    </div>

    <FishShopModal v-if="showShop" @close="showShop = false" />
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useFishStore } from '../../stores/fishStore'
import { useGameStore } from '../../stores/gameStore'
import FishShopModal from './FishShopModal.vue'

const emit = defineEmits<{ close: [] }>()

const fish = useFishStore()
const gameStore = useGameStore()
const expandedTierId = ref<number>(0)
const showShop = ref(false)

function toggleRoomList(tierId: number) {
  if (expandedTierId.value === tierId) {
    expandedTierId.value = 0
    return
  }
  expandedTierId.value = tierId
  fish.requestRoomList(tierId)
}

function enterQuick(tierId: number) {
  fish.joinRoom(tierId, '0')
  emit('close')
}

function enterSpecific(tierId: number, roomId: string) {
  fish.joinRoom(tierId, roomId)
  emit('close')
}

onMounted(() => {
  fish.requestTierList()
})
</script>

<style scoped>
.fish-tier-dialog {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.top-wallet {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  padding: 10px 14px;
  border-radius: 10px;
  background: rgba(12, 46, 62, 0.72);
  border: 1px solid rgba(56, 189, 248, 0.35);
}
.wallet-nums {
  display: flex;
  gap: 18px;
  font-size: 13px;
  color: #cbd5e1;
}
.wallet-nums b.gold {
  color: #fde047;
  font-size: 16px;
  margin-left: 5px;
}
.wallet-nums b.ammo {
  color: #5eead4;
  font-size: 16px;
  margin-left: 5px;
}
.wallet-actions {
  display: flex;
  gap: 8px;
}
.loading-box {
  text-align: center;
  padding: 28px;
  color: #94a3b8;
}
.tier-list {
  display: grid;
  gap: 12px;
}
.tier-card {
  background: linear-gradient(155deg, rgba(13, 47, 63, 0.9), rgba(8, 28, 39, 0.95));
  border: 1px solid rgba(56, 189, 248, 0.4);
  border-radius: 12px;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.tier-main {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.tier-title {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.tier-title h4 {
  margin: 0;
  font-size: 18px;
  color: #fef08a;
}
.cannon-pill,
.scale-pill {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
}
.cannon-pill {
  background: rgba(56, 189, 248, 0.2);
  border: 1px solid rgba(56, 189, 248, 0.45);
  color: #7dd3fc;
}
.scale-pill {
  background: rgba(250, 204, 21, 0.2);
  border: 1px solid rgba(250, 204, 21, 0.45);
  color: #fde047;
}
.hint {
  margin: 6px 0 0;
  font-size: 12px;
  color: #94a3b8;
}
.tier-btns {
  display: flex;
  gap: 8px;
}
.room-list-box {
  border-top: 1px solid rgba(56, 189, 248, 0.2);
  padding-top: 10px;
}
.room-empty {
  font-size: 12px;
  color: #94a3b8;
}
.room-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.room-chip {
  background: rgba(15, 58, 78, 0.85);
  border: 1px solid rgba(94, 234, 212, 0.4);
  border-radius: 9px;
  padding: 8px 12px;
  color: #e0f2fe;
  display: flex;
  gap: 10px;
  align-items: center;
  cursor: pointer;
  font-size: 12px;
}
.room-chip:hover:not(:disabled) {
  border-color: #fde047;
}
.room-chip:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
</style>
