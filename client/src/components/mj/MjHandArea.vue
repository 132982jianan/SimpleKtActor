<template>
  <div class="hand-dock">
    <!-- 左侧：本人已落定副露区（立体平躺麻将牌） -->
    <div v-if="melds.length" class="self-melds" aria-label="我的副露">
      <div v-for="(meld, mIdx) in melds" :key="mIdx" class="meld-group">
        <span class="meld-tag">{{ meldTypeLabel(meld.meldType) }}</span>
        <div class="meld-tiles">
          <MjTile
            v-for="(t, tIdx) in meld.tiles || []"
            :key="tIdx"
            :tile="t"
            size="sm"
            stance="flat"
          />
        </div>
      </div>
    </div>

    <!-- 中间 + 右侧：本人大号立体手牌 + 刚摸牌独立间距 -->
    <div class="hand-tiles" aria-label="我的手牌">
      <MjTile
        v-for="(tile, idx) in mj.displayHandSplit.mainTiles"
        :key="`m-${idx}-${tile}`"
        :tile="tile"
        size="lg"
        stance="stand"
        clickable
        :selected="mj.selectedCardIndex === idx"
        :disabled="!canInteract"
        @click="onTileClick(idx, tile)"
        @dblclick="onTileDblClick(tile)"
      />
      <MjTile
        v-if="mj.displayHandSplit.drawnTile >= 0"
        :tile="mj.displayHandSplit.drawnTile"
        size="lg"
        stance="stand"
        drawn
        clickable
        :selected="mj.selectedCardIndex === mj.displayHandSplit.mainTiles.length"
        :disabled="!canInteract"
        @click="onTileClick(mj.displayHandSplit.mainTiles.length, mj.displayHandSplit.drawnTile)"
        @dblclick="onTileDblClick(mj.displayHandSplit.drawnTile)"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useMjStore } from '../../stores/mjStore'
import { meldTypeLabel } from '../../utils/mjRules'
import MjTile from './MjTile.vue'

const mj = useMjStore()

const melds = computed(() => mj.mySeatInfo?.melds || [])
const canInteract = computed(() => mj.isMyDiscardTurn && !mj.isMyTrustee)

function onTileClick(idx: number, tile: number) {
  if (!canInteract.value) return
  if (mj.selectedCardIndex === idx) {
    mj.sendDiscard(tile)
  } else {
    mj.selectedCardIndex = idx
  }
}

function onTileDblClick(tile: number) {
  if (!canInteract.value) return
  mj.sendDiscard(tile)
}
</script>

<style scoped>
.hand-dock {
  display: flex;
  align-items: flex-end;
  justify-content: center;
  gap: clamp(10px, 1.4vw, 20px);
  padding: 6px 14px 2px;
  max-width: 98vw;
  pointer-events: auto;
}
.self-melds {
  display: flex;
  align-items: flex-end;
  gap: 8px;
  padding-bottom: 4px;
}
.meld-group {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 3px;
  padding: 4px 6px 6px;
  border-radius: 8px;
  background: rgba(6, 26, 30, 0.56);
  border: 1px solid rgba(230, 198, 124, 0.35);
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.36);
}
.meld-tag {
  font-size: 10px;
  font-weight: 700;
  color: #fde68a;
  letter-spacing: 0.06em;
}
.meld-tiles {
  display: flex;
  gap: 2px;
}
.hand-tiles {
  display: flex;
  align-items: flex-end;
  gap: 2px;
}
</style>
