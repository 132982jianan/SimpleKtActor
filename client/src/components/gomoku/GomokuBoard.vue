<template>
  <svg
    :viewBox="`0 0 ${svgSize} ${svgSize}`"
    :class="{ interactive }" class="gomoku-svg" role="img" :aria-label="interactive ? '对局棋盘' : '棋谱棋盘'"
    @mouseleave="hoverCell = null"
  >
    <defs>
      <linearGradient id="wood" x2="1" y2=".8" gradientUnits="objectBoundingBox"><stop stop-color="#eacb92"/><stop offset=".48" stop-color="#d8ac70"/><stop offset="1" stop-color="#e5c18b"/></linearGradient>
      <radialGradient id="black-stone" cx=".34" cy=".25" r=".75"><stop stop-color="#656a68"/><stop offset=".5" stop-color="#222827"/><stop offset="1" stop-color="#070a0b"/></radialGradient>
      <radialGradient id="white-stone" cx=".33" cy=".22" r=".8"><stop stop-color="#fffef8"/><stop offset=".6" stop-color="#eee9da"/><stop offset="1" stop-color="#a7a698"/></radialGradient>
    </defs>
    <rect x="0" y="0" :width="svgSize" :height="svgSize" rx="10" fill="url(#wood)" stroke="#8b5a2b" stroke-width="3" />
    <!-- 网格线 -->
    <g stroke="#5c3a21" stroke-width="1.1">
      <line
        v-for="i in boardSize"
        :key="'h-' + i"
        :x1="padding"
        :y1="padding + (i - 1) * cellSize"
        :x2="padding + (boardSize - 1) * cellSize"
        :y2="padding + (i - 1) * cellSize"
      />
      <line
        v-for="i in boardSize"
        :key="'v-' + i"
        :x1="padding + (i - 1) * cellSize"
        :y1="padding"
        :x2="padding + (i - 1) * cellSize"
        :y2="padding + (boardSize - 1) * cellSize"
      />
    </g>
    <!-- 天元与星位 -->
    <g fill="#5c3a21">
      <circle
        v-for="sp in starPoints"
        :key="`${sp[0]}-${sp[1]}`"
        :cx="padding + sp[0] * cellSize"
        :cy="padding + sp[1] * cellSize"
        r="4"
      />
    </g>
    <!-- 交互热区与棋子 -->
    <g v-for="y in boardSize" :key="'row-' + y">
      <g v-for="x in boardSize" :key="`cell-${x - 1}-${y - 1}`">
        <rect
          :x="padding + (x - 1) * cellSize - cellSize / 2"
          :y="padding + (y - 1) * cellSize - cellSize / 2"
          :width="cellSize"
          :height="cellSize"
          fill="transparent"
          v-if="interactive" class="cell-hit"
          @mouseenter="onHover(x - 1, y - 1)"
          @click="onClickCell(x - 1, y - 1)"
        />
        <!-- 悬停预览 -->
        <circle
          v-if="hoverCell && hoverCell.x === x - 1 && hoverCell.y === y - 1 && interactive && cellValue(x - 1, y - 1) === 0"
          :cx="padding + (x - 1) * cellSize"
          :cy="padding + (y - 1) * cellSize"
          :r="cellSize * 0.4"
          :fill="previewColor === 1 ? 'rgba(15,23,42,0.45)' : 'rgba(255,255,255,0.65)'"
          pointer-events="none"
        />
        <!-- 已有棋子 -->
        <circle
          v-if="cellValue(x - 1, y - 1) !== 0"
          :cx="padding + (x - 1) * cellSize"
          :cy="padding + (y - 1) * cellSize"
          :r="cellSize * 0.42"
          :fill="cellValue(x - 1, y - 1) === 1 ? 'url(#black-stone)' : 'url(#white-stone)'"
          :stroke="cellValue(x - 1, y - 1) === 1 ? '#334155' : '#94a3b8'"
          stroke-width="1.2"
          pointer-events="none"
        />
        <!-- 最后一手高亮标记 -->
        <circle
          v-if="lastMove && lastMove.x === x - 1 && lastMove.y === y - 1"
          :cx="padding + (x - 1) * cellSize"
          :cy="padding + (y - 1) * cellSize"
          r="4.5"
          fill="#ef4444"
          pointer-events="none"
        />
      </g>
    </g>
  </svg>
</template>
<script setup lang="ts">
import { computed, ref } from 'vue'
const props = defineProps<{
  boardSize: number
  cells: number[]
  lastMove?: { x?: number | null; y?: number | null } | null
  interactive?: boolean
  previewColor?: number | null
}>()
const emit = defineEmits<{ move: [x: number, y: number] }>()
const cellSize = 36
const padding = 28
const svgSize = computed(() => padding * 2 + (props.boardSize - 1) * cellSize)
const starPoints = computed(() => {
  const lastStar = props.boardSize - 4, middle = Math.floor(props.boardSize / 2)
  return [[3, 3], [3, lastStar], [middle, middle], [lastStar, 3], [lastStar, lastStar]]
})
const hoverCell = ref<{ x: number; y: number } | null>(null)
function cellValue(x: number, y: number) { return props.cells[y * props.boardSize + x] || 0 }
function onHover(x: number, y: number) { hoverCell.value = { x, y } }
function onClickCell(x: number, y: number) {
  if (props.interactive && cellValue(x, y) === 0) emit('move', x, y)
}
</script>
<style scoped>
.gomoku-svg { width: 100%; height: auto; display: block; }
.cell-hit { cursor: pointer; }
</style>
