<template>
  <svg
    class="tile-svg"
    viewBox="0 0 64 88"
    xmlns="http://www.w3.org/2000/svg"
    aria-hidden="true"
  >
    <!-- ==================== 万子 (0..8) ==================== -->
    <g v-if="tile >= 0 && tile <= 8">
      <text
        x="32"
        y="37"
        text-anchor="middle"
        class="wan-num"
      >{{ WAN_NUMS[tile] }}</text>
      <text
        x="32"
        y="76"
        text-anchor="middle"
        class="wan-char"
      >萬</text>
    </g>

    <!-- ==================== 筒子 (9..17) ==================== -->
    <g v-else-if="tile === 9">
      <!-- 一筒：大花饼 -->
      <circle cx="32" cy="44" r="24" fill="#136f5a" stroke="#0d4f40" stroke-width="2" />
      <circle cx="32" cy="44" r="19" fill="#f8fafc" />
      <circle cx="32" cy="44" r="16" fill="none" stroke="#137a3c" stroke-width="2.2" stroke-dasharray="5 3" />
      <circle cx="32" cy="44" r="11.5" fill="#c81e1e" />
      <circle cx="32" cy="44" r="6.5" fill="#fff7ed" />
      <circle cx="32" cy="44" r="3.2" fill="#c81e1e" />
    </g>
    <g v-else-if="tile >= 10 && tile <= 17">
      <g v-for="(p, idx) in tongPips" :key="idx">
        <circle :cx="p.x" :cy="p.y" :r="p.r" :fill="p.color" />
        <circle :cx="p.x" :cy="p.y" :r="p.r * 0.68" fill="#ffffff" />
        <circle :cx="p.x" :cy="p.y" :r="p.r * 0.45" :fill="p.color" />
        <circle :cx="p.x" :cy="p.y" :r="p.r * 0.18" fill="#ffffff" />
      </g>
    </g>

    <!-- ==================== 条子 (18..26) ==================== -->
    <g v-else-if="tile === 18">
      <!-- 一条：幺鸡（经典翠雀） -->
      <ellipse cx="32" cy="54" rx="13" ry="18" fill="#14803c" />
      <ellipse cx="32" cy="56" rx="8.5" ry="12" fill="#e6f7ec" />
      <path d="M21 50 C14 58, 17 72, 26 76 L29 66 Z" fill="#116932" />
      <path d="M43 50 C50 58, 47 72, 38 76 L35 66 Z" fill="#116932" />
      <path d="M26 71 L32 82 L38 71 Z" fill="#c81e1e" />
      <circle cx="32" cy="27" r="10.5" fill="#14803c" />
      <path d="M29 18 L32 10 L35 18 Z" fill="#c81e1e" />
      <path d="M32 28 L45 25 L36 33 Z" fill="#d97706" />
      <circle cx="29" cy="25" r="2.6" fill="#ffffff" />
      <circle cx="29" cy="25" r="1.2" fill="#111827" />
      <path d="M26 49 Q32 54 38 49" fill="none" stroke="#c81e1e" stroke-width="2.4" stroke-linecap="round" />
      <path d="M25 58 Q32 63 39 58" fill="none" stroke="#14803c" stroke-width="2" stroke-linecap="round" />
    </g>
    <g v-else-if="tile >= 19 && tile <= 26">
      <g
        v-for="(s, idx) in tiaoSticks"
        :key="idx"
        :transform="s.rot ? `rotate(${s.rot} ${s.x} ${s.y})` : undefined"
      >
        <rect
          :x="s.x - s.w / 2"
          :y="s.y - s.h / 2"
          :width="s.w"
          :height="s.h"
          :rx="s.w * 0.45"
          :fill="s.color"
        />
        <!-- 竹节高光与中节 -->
        <rect
          :x="s.x - s.w * 0.16"
          :y="s.y - s.h * 0.36"
          :width="s.w * 0.32"
          :height="s.h * 0.72"
          :rx="s.w * 0.16"
          fill="rgba(255,255,255,0.48)"
        />
        <line
          :x1="s.x - s.w * 0.48"
          :y1="s.y"
          :x2="s.x + s.w * 0.48"
          :y2="s.y"
          stroke="#ffffff"
          stroke-width="1.8"
          stroke-linecap="round"
        />
      </g>
    </g>

    <!-- ==================== 风牌 (27..30) ==================== -->
    <g v-else-if="tile >= 27 && tile <= 30">
      <text x="32" y="61" text-anchor="middle" class="honor-char wind">
        {{ WIND_CHARS[tile - 27] }}
      </text>
    </g>

    <!-- ==================== 箭牌 (31..33) ==================== -->
    <g v-else-if="tile === 31">
      <text x="32" y="62" text-anchor="middle" class="honor-char zhong">中</text>
    </g>
    <g v-else-if="tile === 32">
      <text x="32" y="61" text-anchor="middle" class="honor-char fa">發</text>
    </g>
    <g v-else-if="tile === 33">
      <!-- 白板：经典青花双线框 -->
      <rect x="11" y="13" width="42" height="62" rx="4" fill="none" stroke="#1d4ed8" stroke-width="3.6" />
      <rect x="16" y="18" width="32" height="52" rx="2" fill="none" stroke="#3b82f6" stroke-width="1.6" />
      <path d="M16 25 L23 18 M48 25 L41 18 M16 63 L23 70 M48 63 L41 70" stroke="#1d4ed8" stroke-width="1.8" />
    </g>
  </svg>
</template>

<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{
  tile: number
}>()

const WAN_NUMS = ['一', '二', '三', '四', '伍', '六', '七', '八', '九']
const WIND_CHARS = ['東', '南', '西', '北']

const C_GREEN = '#118038'
const C_RED = '#c81e1e'
const C_NAVY = '#18365b'

interface Pip {
  x: number
  y: number
  r: number
  color: string
}

interface Stick {
  x: number
  y: number
  w: number
  h: number
  color: string
  rot?: number
}

const tongPips = computed<Pip[]>(() => {
  switch (props.tile) {
    case 10: // 二筒
      return [
        { x: 32, y: 26, r: 12.5, color: C_GREEN },
        { x: 32, y: 62, r: 12.5, color: C_NAVY },
      ]
    case 11: // 三筒
      return [
        { x: 20, y: 21, r: 10.2, color: C_GREEN },
        { x: 32, y: 44, r: 10.2, color: C_RED },
        { x: 44, y: 67, r: 10.2, color: C_NAVY },
      ]
    case 12: // 四筒
      return [
        { x: 20, y: 25, r: 10.8, color: C_NAVY },
        { x: 44, y: 25, r: 10.8, color: C_GREEN },
        { x: 20, y: 63, r: 10.8, color: C_GREEN },
        { x: 44, y: 63, r: 10.8, color: C_NAVY },
      ]
    case 13: // 五筒
      return [
        { x: 19, y: 22, r: 9.4, color: C_NAVY },
        { x: 45, y: 22, r: 9.4, color: C_GREEN },
        { x: 32, y: 44, r: 9.4, color: C_RED },
        { x: 19, y: 66, r: 9.4, color: C_GREEN },
        { x: 45, y: 66, r: 9.4, color: C_NAVY },
      ]
    case 14: // 六筒（上2绿 + 下4红，与参考图一致）
      return [
        { x: 20, y: 20, r: 9.4, color: C_GREEN },
        { x: 44, y: 20, r: 9.4, color: C_GREEN },
        { x: 20, y: 50, r: 9.4, color: C_RED },
        { x: 44, y: 50, r: 9.4, color: C_RED },
        { x: 20, y: 71, r: 9.4, color: C_RED },
        { x: 44, y: 71, r: 9.4, color: C_RED },
      ]
    case 15: // 七筒（上3斜绿 + 下4红）
      return [
        { x: 16, y: 17, r: 8.2, color: C_GREEN },
        { x: 32, y: 24, r: 8.2, color: C_GREEN },
        { x: 48, y: 31, r: 8.2, color: C_GREEN },
        { x: 20, y: 53, r: 8.8, color: C_RED },
        { x: 44, y: 53, r: 8.8, color: C_RED },
        { x: 20, y: 72, r: 8.8, color: C_RED },
        { x: 44, y: 72, r: 8.8, color: C_RED },
      ]
    case 16: // 八筒
      return [
        { x: 20, y: 16, r: 8.2, color: C_NAVY },
        { x: 44, y: 16, r: 8.2, color: C_NAVY },
        { x: 20, y: 34.5, r: 8.2, color: C_NAVY },
        { x: 44, y: 34.5, r: 8.2, color: C_NAVY },
        { x: 20, y: 53.5, r: 8.2, color: C_NAVY },
        { x: 44, y: 53.5, r: 8.2, color: C_NAVY },
        { x: 20, y: 72, r: 8.2, color: C_NAVY },
        { x: 44, y: 72, r: 8.2, color: C_NAVY },
      ]
    case 17: // 九筒
      return [
        { x: 15, y: 20, r: 7.6, color: C_NAVY },
        { x: 32, y: 20, r: 7.6, color: C_NAVY },
        { x: 49, y: 20, r: 7.6, color: C_NAVY },
        { x: 15, y: 44, r: 7.6, color: C_RED },
        { x: 32, y: 44, r: 7.6, color: C_RED },
        { x: 49, y: 44, r: 7.6, color: C_RED },
        { x: 15, y: 68, r: 7.6, color: C_GREEN },
        { x: 32, y: 68, r: 7.6, color: C_GREEN },
        { x: 49, y: 68, r: 7.6, color: C_GREEN },
      ]
    default:
      return []
  }
})

const tiaoSticks = computed<Stick[]>(() => {
  switch (props.tile) {
    case 19: // 二条
      return [
        { x: 32, y: 26, w: 9, h: 28, color: C_GREEN },
        { x: 32, y: 62, w: 9, h: 28, color: C_GREEN },
      ]
    case 20: // 三条
      return [
        { x: 32, y: 26, w: 8.5, h: 27, color: C_GREEN },
        { x: 20, y: 62, w: 8.5, h: 27, color: C_GREEN },
        { x: 44, y: 62, w: 8.5, h: 27, color: C_GREEN },
      ]
    case 21: // 四条
      return [
        { x: 21, y: 26, w: 8.5, h: 27, color: C_GREEN },
        { x: 43, y: 26, w: 8.5, h: 27, color: C_GREEN },
        { x: 21, y: 62, w: 8.5, h: 27, color: C_GREEN },
        { x: 43, y: 62, w: 8.5, h: 27, color: C_GREEN },
      ]
    case 22: // 五条
      return [
        { x: 17, y: 25, w: 7.8, h: 26, color: C_GREEN },
        { x: 47, y: 25, w: 7.8, h: 26, color: C_GREEN },
        { x: 32, y: 44, w: 7.8, h: 26, color: C_RED },
        { x: 17, y: 63, w: 7.8, h: 26, color: C_GREEN },
        { x: 47, y: 63, w: 7.8, h: 26, color: C_GREEN },
      ]
    case 23: // 六条
      return [
        { x: 17, y: 26, w: 7.6, h: 27, color: C_GREEN },
        { x: 32, y: 26, w: 7.6, h: 27, color: C_GREEN },
        { x: 47, y: 26, w: 7.6, h: 27, color: C_GREEN },
        { x: 17, y: 62, w: 7.6, h: 27, color: C_GREEN },
        { x: 32, y: 62, w: 7.6, h: 27, color: C_GREEN },
        { x: 47, y: 62, w: 7.6, h: 27, color: C_GREEN },
      ]
    case 24: // 七条
      return [
        { x: 32, y: 19, w: 7.4, h: 20, color: C_RED },
        { x: 17, y: 45, w: 7.4, h: 20, color: C_GREEN },
        { x: 32, y: 45, w: 7.4, h: 20, color: C_GREEN },
        { x: 47, y: 45, w: 7.4, h: 20, color: C_GREEN },
        { x: 17, y: 69, w: 7.4, h: 20, color: C_GREEN },
        { x: 32, y: 69, w: 7.4, h: 20, color: C_GREEN },
        { x: 47, y: 69, w: 7.4, h: 20, color: C_GREEN },
      ]
    case 25: // 八条
      return [
        { x: 16, y: 23, w: 6.8, h: 23, color: C_GREEN },
        { x: 32, y: 23, w: 6.8, h: 23, color: C_GREEN },
        { x: 48, y: 23, w: 6.8, h: 23, color: C_GREEN },
        { x: 24, y: 44, w: 6.6, h: 22, color: C_GREEN, rot: 26 },
        { x: 40, y: 44, w: 6.6, h: 22, color: C_GREEN, rot: -26 },
        { x: 16, y: 65, w: 6.8, h: 23, color: C_GREEN },
        { x: 32, y: 65, w: 6.8, h: 23, color: C_GREEN },
        { x: 48, y: 65, w: 6.8, h: 23, color: C_GREEN },
      ]
    case 26: // 九条（左右绿，中列红，与参考图一致）
      return [
        { x: 16, y: 20, w: 7.2, h: 20, color: C_GREEN },
        { x: 32, y: 20, w: 7.2, h: 20, color: C_RED },
        { x: 48, y: 20, w: 7.2, h: 20, color: C_GREEN },
        { x: 16, y: 44, w: 7.2, h: 20, color: C_GREEN },
        { x: 32, y: 44, w: 7.2, h: 20, color: C_RED },
        { x: 48, y: 44, w: 7.2, h: 20, color: C_GREEN },
        { x: 16, y: 68, w: 7.2, h: 20, color: C_GREEN },
        { x: 32, y: 68, w: 7.2, h: 20, color: C_RED },
        { x: 48, y: 68, w: 7.2, h: 20, color: C_GREEN },
      ]
    default:
      return []
  }
})
</script>

<style scoped>
.tile-svg {
  width: 100%;
  height: 100%;
  display: block;
}
.wan-num {
  font-family: 'STKaiti', 'KaiTi', 'BiauKai', 'Noto Serif CJK SC', serif;
  font-size: 32px;
  font-weight: 900;
  fill: #151c27;
}
.wan-char {
  font-family: 'STKaiti', 'KaiTi', 'BiauKai', 'Noto Serif CJK SC', serif;
  font-size: 35px;
  font-weight: 900;
  fill: #c81e1e;
}
.honor-char {
  font-family: 'STKaiti', 'KaiTi', 'BiauKai', 'Noto Serif CJK SC', serif;
  font-size: 46px;
  font-weight: 900;
}
.honor-char.wind {
  fill: #172030;
}
.honor-char.zhong {
  fill: #c81e1e;
}
.honor-char.fa {
  fill: #117c38;
}
</style>
