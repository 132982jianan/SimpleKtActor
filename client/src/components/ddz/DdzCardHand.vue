<template>
  <div
    class="ddz-hand"
    @pointerup="endDrag"
    @pointercancel="endDrag"
    @pointerleave="endDrag"
  >
    <div
      v-for="(cardId, idx) in cards"
      :key="cardId"
      class="hand-slot"
      :style="{ marginLeft: idx === 0 ? '0px' : overlapMargin }"
      @pointerdown.prevent="startDrag(cardId)"
      @pointerenter="enterDuringDrag(cardId)"
    >
      <DdzCard
        :card-id="cardId"
        :selected="selectedSet.has(cardId)"
        :interactive="!disabled"
        :landlord-mark="isLandlord && idx === cards.length - 1"
        size="normal"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import DdzCard from './DdzCard.vue'

const props = withDefaults(
  defineProps<{
    cards: number[]
    selectedCards: number[]
    isLandlord?: boolean
    disabled?: boolean
  }>(),
  {
    isLandlord: false,
    disabled: false,
  },
)

const emit = defineEmits<{
  toggle: [cardId: number]
  batchSelect: [cardIds: number[], shouldSelect: boolean]
}>()

const selectedSet = computed(() => new Set(props.selectedCards))
const overlapMargin = computed(() => {
  const count = props.cards.length
  if (count >= 18) return '-34px'
  if (count >= 14) return '-30px'
  if (count >= 10) return '-26px'
  return '-20px'
})

const dragging = ref(false)
const dragTargetSelect = ref(true)
const draggedIds = ref<Set<number>>(new Set())

function startDrag(cardId: number) {
  if (props.disabled) return
  dragging.value = true
  dragTargetSelect.value = !selectedSet.value.has(cardId)
  draggedIds.value = new Set([cardId])
  emit('batchSelect', [cardId], dragTargetSelect.value)
}

function enterDuringDrag(cardId: number) {
  if (!dragging.value || props.disabled) return
  if (draggedIds.value.has(cardId)) return
  draggedIds.value.add(cardId)
  emit('batchSelect', [cardId], dragTargetSelect.value)
}

function endDrag() {
  dragging.value = false
  draggedIds.value.clear()
}
</script>

<style scoped>
.ddz-hand {
  display: flex;
  justify-content: center;
  align-items: flex-end;
  padding: 24px 12px 6px;
  min-height: 126px;
  touch-action: none;
  max-width: 100%;
  overflow-x: auto;
}
.hand-slot {
  position: relative;
}
</style>
