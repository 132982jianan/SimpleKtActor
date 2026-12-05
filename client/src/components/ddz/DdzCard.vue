<template>
  <div
    class="ddz-card"
    :class="[
      size,
      {
        back,
        red: !back && red,
        black: !back && !red,
        joker: !back && isJoker,
        selected,
        interactive,
      },
    ]"
  >
    <template v-if="back">
      <div class="card-back-pattern">
        <span class="back-seal">松</span>
      </div>
    </template>
    <template v-else>
      <div class="corner top-left">
        <span class="rank" :class="{ 'joker-rank': isJoker }">{{ rankText }}</span>
        <span v-if="!isJoker" class="suit">{{ suitText }}</span>
      </div>
      <div class="center-mark">
        <span v-if="isJoker" class="joker-crown">{{ cardId === 53 ? '★' : '☆' }}</span>
        <span v-else class="big-suit">{{ suitText }}</span>
      </div>
      <span v-if="landlordMark" class="landlord-ribbon">地主</span>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { BIG_JOKER, SMALL_JOKER, cardRankLabel, cardSuitSymbol, isRedCard } from '../../utils/ddzRules'

const props = withDefaults(
  defineProps<{
    cardId?: number
    back?: boolean
    selected?: boolean
    interactive?: boolean
    landlordMark?: boolean
    size?: 'normal' | 'mini' | 'tiny'
  }>(),
  {
    cardId: 0,
    back: false,
    selected: false,
    interactive: false,
    landlordMark: false,
    size: 'normal',
  },
)

const isJoker = computed(() => props.cardId === SMALL_JOKER || props.cardId === BIG_JOKER)
const red = computed(() => isRedCard(props.cardId))
const rankText = computed(() => cardRankLabel(props.cardId))
const suitText = computed(() => cardSuitSymbol(props.cardId))
</script>

<style scoped>
.ddz-card {
  position: relative;
  border-radius: 8px;
  background: linear-gradient(160deg, #fffdf8 0%, #f4ecdc 100%);
  border: 1px solid #cbb68a;
  box-shadow: 0 4px 12px rgba(4, 15, 18, 0.42);
  user-select: none;
  flex-shrink: 0;
  transition: transform 0.14s ease, box-shadow 0.14s ease, border-color 0.14s ease;
  overflow: hidden;
}
.ddz-card.normal {
  width: 68px;
  height: 98px;
}
.ddz-card.mini {
  width: 44px;
  height: 62px;
  border-radius: 6px;
}
.ddz-card.tiny {
  width: 34px;
  height: 48px;
  border-radius: 5px;
}
.ddz-card.interactive {
  cursor: pointer;
}
.ddz-card.interactive:hover {
  border-color: #f3ce7f;
}
.ddz-card.selected {
  transform: translateY(-20px);
  border-color: #f4c868;
  box-shadow: 0 12px 24px rgba(244, 200, 104, 0.34), 0 4px 12px rgba(0, 0, 0, 0.45);
}
.ddz-card.red {
  color: #b92826;
}
.ddz-card.black {
  color: #1c2428;
}
.corner {
  position: absolute;
  top: 4px;
  left: 5px;
  display: flex;
  flex-direction: column;
  align-items: center;
  line-height: 1.02;
}
.normal .rank {
  font-size: 18px;
  font-weight: 800;
  letter-spacing: -0.04em;
}
.normal .rank.joker-rank {
  writing-mode: vertical-rl;
  font-size: 13px;
  letter-spacing: 0.08em;
}
.normal .suit {
  font-size: 15px;
}
.mini .corner {
  top: 2px;
  left: 3px;
}
.mini .rank {
  font-size: 13px;
  font-weight: 800;
}
.mini .rank.joker-rank {
  writing-mode: vertical-rl;
  font-size: 10px;
}
.mini .suit {
  font-size: 11px;
}
.tiny .corner {
  top: 2px;
  left: 3px;
}
.tiny .rank {
  font-size: 11px;
  font-weight: 800;
}
.tiny .rank.joker-rank {
  writing-mode: vertical-rl;
  font-size: 9px;
}
.tiny .suit {
  font-size: 10px;
}
.center-mark {
  position: absolute;
  right: 7px;
  bottom: 6px;
  opacity: 0.85;
  line-height: 1;
}
.normal .big-suit,
.normal .joker-crown {
  font-size: 32px;
}
.mini .big-suit,
.mini .joker-crown {
  font-size: 20px;
}
.tiny .center-mark {
  right: 4px;
  bottom: 3px;
}
.tiny .big-suit,
.tiny .joker-crown {
  font-size: 14px;
}
.landlord-ribbon {
  position: absolute;
  top: 0;
  right: 0;
  background: linear-gradient(135deg, #c24b2d, #992e1c);
  color: #ffe9b8;
  font-size: 9px;
  padding: 2px 4px;
  border-bottom-left-radius: 5px;
  font-weight: 700;
}
.ddz-card.back {
  background: linear-gradient(145deg, #1b4445 0%, #0f292c 100%);
  border-color: #b79962;
  padding: 4px;
}
.card-back-pattern {
  width: 100%;
  height: 100%;
  border-radius: 4px;
  border: 1px solid rgba(232, 200, 134, 0.45);
  background: repeating-linear-gradient(
    45deg,
    rgba(232, 200, 134, 0.08),
    rgba(232, 200, 134, 0.08) 4px,
    transparent 4px,
    transparent 8px
  );
  display: grid;
  place-items: center;
}
.back-seal {
  color: #e7cb8f;
  font-family: var(--display);
  font-size: 16px;
  border: 1px solid rgba(231, 203, 143, 0.5);
  border-radius: 50%;
  width: 24px;
  height: 24px;
  display: grid;
  place-items: center;
}
.mini .back-seal,
.tiny .back-seal {
  font-size: 11px;
  width: 18px;
  height: 18px;
}
</style>
