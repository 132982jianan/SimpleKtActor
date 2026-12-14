<template>
  <section class="bag-panel">
    <div class="bag-top">
      <div class="bag-tabs">
        <button :class="{ active: tab === 'all' }" @click="tab = 'all'">全部 ({{ itemStore.slots.length }})</button>
        <button :class="{ active: tab === 'currency' }" @click="tab = 'currency'">基础货币</button>
        <button :class="{ active: tab === 'usable' }" @click="tab = 'usable'">可使用道具</button>
        <button :class="{ active: tab === 'collectible' }" @click="tab = 'collectible'">典藏展示</button>
      </div>
      <div v-if="itemStore.pendingBallBoostMass > 0" class="boost-pill">
        🚀 已激活下局球球开局质量 +{{ itemStore.pendingBallBoostMass }}
      </div>
    </div>

    <div v-if="itemStore.lastUseBanner" class="use-result-banner">
      <strong>🎉 开启「{{ itemStore.lastUseBanner.itemName }}」获得：</strong>
      <span v-if="itemStore.lastUseBanner.gainedBeans > 0">🪙 欢乐豆 +{{ itemStore.lastUseBanner.gainedBeans }}</span>
      <span v-if="itemStore.lastUseBanner.gainedFishBullets > 0">🎯 捕鱼子弹 +{{ itemStore.lastUseBanner.gainedFishBullets }}</span>
      <span v-for="sub in itemStore.lastUseBanner.gainedItems" :key="sub.itemId">🎁 {{ sub.name }} ×{{ sub.count }}</span>
      <span v-if="itemStore.lastUseBanner.activeBallBoostMass > 0 && itemStore.lastUseBanner.gainedBeans === 0">
        🚀 下局球球首命质量 +{{ itemStore.lastUseBanner.activeBallBoostMass }}
      </span>
    </div>

    <div class="bag-body">
      <div class="slot-grid">
        <div v-if="!filteredSlots.length" class="empty-tip">该分类下暂无道具</div>
        <button
          v-for="slot in filteredSlots"
          :key="slot.itemId"
          class="bag-slot"
          :class="{ selected: selectedItemId === slot.itemId }"
          :style="{ borderColor: qualityColor(slot.meta.quality) }"
          @click="selectSlot(slot)"
        >
          <span class="slot-quality" :style="{ background: qualityColor(slot.meta.quality) }">
            {{ qualityLabel(slot.meta.quality) }}
          </span>
          <span class="slot-emoji">{{ itemEmoji(slot.meta.iconKey) }}</span>
          <strong class="slot-name">{{ slot.meta.name }}</strong>
          <span class="slot-count">×{{ slot.count.toLocaleString('zh-CN') }}</span>
        </button>
      </div>

      <aside class="bag-detail">
        <div v-if="!selectedSlot" class="empty-tip">点击左侧道具格子查看说明与使用</div>
        <template v-else>
          <div class="detail-badge" :style="{ borderColor: qualityColor(selectedSlot.meta.quality) }">
            <span class="detail-emoji">{{ itemEmoji(selectedSlot.meta.iconKey) }}</span>
            <div>
              <h3 :style="{ color: qualityColor(selectedSlot.meta.quality) }">{{ selectedSlot.meta.name }}</h3>
              <small>
                {{ qualityLabel(selectedSlot.meta.quality) }} ·
                {{ selectedSlot.meta.itemType === 0 ? '全大厅通用货币' : selectedSlot.meta.usable ? '可消耗道具' : '荣誉收藏品' }}
              </small>
            </div>
          </div>

          <p class="detail-desc">{{ selectedSlot.meta.desc }}</p>
          <div class="owned-line">当前持有：<b>{{ selectedSlot.count.toLocaleString('zh-CN') }}</b></div>

          <div v-if="selectedSlot.meta.usable" class="use-controls">
            <div v-if="selectedSlot.meta.itemType !== 3" class="qty-row">
              <label>使用数量</label>
              <input
                v-model.number="useCount"
                type="range"
                min="1"
                :max="Math.min(selectedSlot.count, 100)"
              />
              <span class="qty-val">{{ useCount }}</span>
            </div>
            <button
              class="btn success use-btn"
              :disabled="itemStore.using || (selectedSlot.meta.itemType === 3 && itemStore.pendingBallBoostMass > 0)"
              @click="handleUse"
            >
              {{
                selectedSlot.meta.itemType === 3 && itemStore.pendingBallBoostMass > 0
                  ? '已激活下局加成（待进房生效）'
                  : selectedSlot.meta.itemType === 3
                    ? '立即激活下局球球加成'
                    : `使用 ${useCount} 个`
              }}
            </button>
          </div>
          <div v-else class="non-usable-tip">
            {{ selectedSlot.meta.itemType === 0 ? '基础货币在全大厅各玩法与商城中自动流通使用。' : '典藏纪念品，永久珍藏在您的背包中。' }}
          </div>
        </template>
      </aside>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useItemStore, type BagSlotView } from '../stores/itemStore'
import { itemEmoji, qualityColor, qualityLabel } from '../config/itemCatalog'

const itemStore = useItemStore()

const tab = ref<'all' | 'currency' | 'usable' | 'collectible'>('all')
const selectedItemId = ref<number>(0)
const useCount = ref<number>(1)

const filteredSlots = computed(() => {
  const all = itemStore.slots
  if (tab.value === 'currency') return all.filter((s) => s.meta.itemType === 0)
  if (tab.value === 'usable') return all.filter((s) => s.meta.usable)
  if (tab.value === 'collectible') return all.filter((s) => s.meta.itemType === 5)
  return all
})

const selectedSlot = computed(() => itemStore.slots.find((s) => s.itemId === selectedItemId.value) ?? null)

function selectSlot(slot: BagSlotView) {
  selectedItemId.value = slot.itemId
  useCount.value = 1
}

function handleUse() {
  if (!selectedSlot.value) return
  const count = selectedSlot.value.meta.itemType === 3 ? 1 : Math.max(1, Math.min(useCount.value, selectedSlot.value.count))
  itemStore.useItem(selectedSlot.value.itemId, count)
}

watch(filteredSlots, (list) => {
  if (list.length > 0 && !list.some((s) => s.itemId === selectedItemId.value)) {
    selectedItemId.value = list[0].itemId
    useCount.value = 1
  } else if (list.length === 0) {
    selectedItemId.value = 0
  }
})

watch(selectedSlot, (slot) => {
  if (slot && useCount.value > slot.count) {
    useCount.value = Math.max(1, slot.count)
  }
})

onMounted(() => {
  itemStore.requestList()
})
</script>

<style scoped>
.bag-panel { display: flex; flex-direction: column; gap: 12px; min-height: 430px; color: #e2e8f0; }
.bag-top { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; }
.bag-tabs { display: flex; gap: 6px; flex-wrap: wrap; }
.bag-tabs button { background: #1e293b; color: #cbd5e1; border: 1px solid #475569; border-radius: 6px; padding: 6px 12px; cursor: pointer; font-size: 13px; }
.bag-tabs button.active { background: #2563eb; border-color: #60a5fa; color: #fff; }
.boost-pill { background: rgba(56, 189, 248, 0.16); border: 1px solid #38bdf8; color: #7dd3fc; padding: 5px 12px; border-radius: 999px; font-size: 12px; font-weight: 600; }
.use-result-banner { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; background: rgba(5, 150, 105, 0.22); border: 1px solid #34d399; border-radius: 8px; padding: 10px 14px; font-size: 13px; color: #d1fae5; }
.bag-body { display: grid; grid-template-columns: 1fr 270px; gap: 14px; flex: 1; }
.slot-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(112px, 1fr)); gap: 10px; align-content: start; max-height: 400px; overflow-y: auto; padding-right: 4px; }
.bag-slot { position: relative; display: flex; flex-direction: column; align-items: center; gap: 4px; background: rgba(15, 23, 42, 0.85); border: 2px solid #475569; border-radius: 10px; padding: 14px 8px 10px; cursor: pointer; color: #f8fafc; transition: transform 0.12s ease, box-shadow 0.12s ease; }
.bag-slot:hover { transform: translateY(-2px); }
.bag-slot.selected { box-shadow: 0 0 0 2px #fff, 0 0 18px rgba(56, 189, 248, 0.5); background: rgba(30, 41, 59, 0.95); }
.slot-quality { position: absolute; top: 5px; right: 5px; font-size: 10px; color: #0f172a; font-weight: 700; padding: 1px 5px; border-radius: 4px; }
.slot-emoji { font-size: 30px; margin: 4px 0; }
.slot-name { font-size: 12px; text-align: center; }
.slot-count { font-size: 12px; color: #38bdf8; font-weight: 700; }
.bag-detail { display: flex; flex-direction: column; gap: 12px; background: rgba(15, 23, 42, 0.72); border: 1px solid #334155; border-radius: 10px; padding: 16px; }
.detail-badge { display: flex; align-items: center; gap: 12px; border-left: 4px solid #38bdf8; padding-left: 10px; }
.detail-emoji { font-size: 34px; }
.detail-badge h3 { margin: 0; font-size: 16px; }
.detail-badge small { color: #94a3b8; font-size: 12px; }
.detail-desc { margin: 0; font-size: 13px; line-height: 1.6; color: #cbd5e1; }
.owned-line { font-size: 13px; color: #94a3b8; }
.owned-line b { color: #facc15; font-size: 16px; }
.use-controls { margin-top: auto; display: flex; flex-direction: column; gap: 10px; }
.qty-row { display: flex; align-items: center; gap: 8px; font-size: 12px; }
.qty-row input { flex: 1; }
.qty-val { font-weight: 700; color: #38bdf8; min-width: 28px; text-align: right; }
.use-btn { width: 100%; padding: 10px; font-size: 14px; font-weight: 600; }
.non-usable-tip { margin-top: auto; font-size: 12px; color: #94a3b8; background: rgba(30, 41, 59, 0.65); padding: 10px; border-radius: 8px; line-height: 1.5; }
.empty-tip { grid-column: 1 / -1; text-align: center; color: #94a3b8; padding: 48px 12px; font-size: 13px; }
@media (max-width: 720px) { .bag-body { grid-template-columns: 1fr; } }
</style>
