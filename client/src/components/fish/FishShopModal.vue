<template>
  <div class="fish-modal-mask" @click.self="$emit('close')">
    <div class="fish-modal-card shop-modal">
      <header class="modal-head">
        <div>
          <h3>弹药商店</h3>
          <small>使用大厅通用豆子购买炮塔子弹，在座期间直充炮台弹夹</small>
        </div>
        <button class="close-btn" @click="$emit('close')">✕</button>
      </header>

      <div class="wallet-bar">
        <span>当前豆子 <b>{{ currentBeans }}</b></span>
        <span>可用子弹 <b class="ammo">{{ fish.myDisplayBullets }}</b></span>
      </div>

      <div v-if="fish.shopLoading" class="loading-box">正在加载弹药货架...</div>
      <div v-else class="pack-grid">
        <article v-for="pack in fish.shopPacks" :key="pack.packId ?? 0" class="pack-card">
          <div class="pack-top">
            <strong>{{ pack.name }}</strong>
            <span v-if="pack.bonusTag" class="bonus-tag">{{ pack.bonusTag }}</span>
          </div>
          <div class="pack-bullets">+{{ pack.bullets }} <small>发子弹</small></div>
          <button
            class="buy-btn"
            :disabled="Number(currentBeans) < Number(pack.costBeans)"
            @click="fish.buyBullet(pack.packId || 0)"
          >
            {{ pack.costBeans }} 豆购买
          </button>
        </article>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { useFishStore } from '../../stores/fishStore'
import { useGameStore } from '../../stores/gameStore'

defineEmits<{ close: [] }>()

const fish = useFishStore()
const gameStore = useGameStore()

const currentBeans = computed(() => String(gameStore.player?.beans ?? fish.shopBeans ?? '0'))

onMounted(() => {
  fish.requestShopList()
})
</script>

<style scoped>
.fish-modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(5, 22, 34, 0.76);
  display: grid;
  place-items: center;
  z-index: 950;
  backdrop-filter: blur(4px);
}
.fish-modal-card {
  width: min(620px, 94vw);
  background: linear-gradient(160deg, #0c2e3e, #071e2b);
  border: 1px solid rgba(103, 232, 249, 0.45);
  border-radius: 16px;
  padding: 20px 22px;
  color: #e0f2fe;
  box-shadow: 0 20px 48px rgba(0, 0, 0, 0.55);
}
.modal-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
  margin-bottom: 14px;
}
.modal-head h3 {
  margin: 0;
  font-size: 20px;
  color: #fef08a;
}
.modal-head small {
  color: #99d5e8;
  font-size: 12px;
}
.close-btn {
  background: rgba(15, 23, 42, 0.5);
  color: #e2e8f0;
  border: 1px solid rgba(148, 163, 184, 0.4);
  border-radius: 8px;
  width: 32px;
  height: 32px;
  cursor: pointer;
}
.wallet-bar {
  display: flex;
  justify-content: space-between;
  padding: 10px 14px;
  border-radius: 10px;
  background: rgba(8, 47, 73, 0.72);
  border: 1px solid rgba(56, 189, 248, 0.25);
  margin-bottom: 14px;
  font-size: 13px;
}
.wallet-bar b {
  color: #fde047;
  font-size: 16px;
  margin-left: 6px;
}
.wallet-bar b.ammo {
  color: #5eead4;
}
.loading-box {
  text-align: center;
  padding: 28px;
  color: #94a3b8;
}
.pack-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.pack-card {
  background: rgba(14, 52, 72, 0.7);
  border: 1px solid rgba(56, 189, 248, 0.35);
  border-radius: 12px;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.pack-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.bonus-tag {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(250, 204, 21, 0.2);
  border: 1px solid rgba(250, 204, 21, 0.5);
  color: #fde047;
}
.pack-bullets {
  font-size: 26px;
  font-weight: 700;
  color: #5eead4;
}
.pack-bullets small {
  font-size: 13px;
  font-weight: 500;
  color: #bae6fd;
}
.buy-btn {
  border: none;
  border-radius: 9px;
  padding: 9px 12px;
  font-weight: 700;
  font-size: 14px;
  cursor: pointer;
  color: #1e1b18;
  background: linear-gradient(135deg, #fde047, #f59e0b);
}
.buy-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
@media (max-width: 520px) {
  .pack-grid {
    grid-template-columns: 1fr;
  }
}
</style>
