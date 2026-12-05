<template>
  <button
    v-if="clickable"
    type="button"
    class="mj-tile"
    :class="[
      size,
      stance,
      { back, selected, highlight, drawn, clickable, disabled },
    ]"
    :disabled="disabled"
    :title="back ? '暗牌' : face.fullName"
    @click="$emit('click')"
    @dblclick="$emit('dblclick')"
  >
    <span class="tile-top-jade" aria-hidden="true"></span>
    <span class="tile-body">
      <MjTileArt v-if="!back" :tile="tile" />
      <span v-else class="back-gloss"></span>
    </span>
  </button>
  <span
    v-else
    class="mj-tile"
    :class="[
      size,
      stance,
      { back, selected, highlight, drawn },
    ]"
    :title="back ? '暗牌' : face.fullName"
  >
    <span class="tile-top-jade" aria-hidden="true"></span>
    <span class="tile-body">
      <MjTileArt v-if="!back" :tile="tile" />
      <span v-else class="back-gloss"></span>
    </span>
  </span>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { getTileFace } from '../../utils/mjRules'
import MjTileArt from './MjTileArt.vue'

const props = withDefaults(
  defineProps<{
    tile?: number
    back?: boolean
    size?: 'xs' | 'sm' | 'md' | 'lg'
    stance?: 'stand' | 'flat'
    selected?: boolean
    highlight?: boolean
    drawn?: boolean
    clickable?: boolean
    disabled?: boolean
  }>(),
  {
    tile: -1,
    back: false,
    size: 'md',
    stance: 'stand',
    selected: false,
    highlight: false,
    drawn: false,
    clickable: false,
    disabled: false,
  },
)

defineEmits<{
  click: []
  dblclick: []
}>()

const face = computed(() => getTileFace(props.tile))
</script>

<style scoped>
.mj-tile {
  position: relative;
  display: inline-flex;
  flex-direction: column;
  padding: 0;
  border: none;
  background: transparent;
  user-select: none;
  flex-shrink: 0;
  transition: transform 0.14s cubic-bezier(0.22, 1, 0.36, 1), filter 0.14s ease;
  filter: drop-shadow(0 5px 7px rgba(0, 0, 0, 0.45));
}

/* 顶部翡翠绿麻将牌背露边（还原参考图底排立牌的立体顶缘） */
.tile-top-jade {
  display: block;
  width: 100%;
  border-radius: 6px 6px 0 0;
  background: linear-gradient(180deg, #43d636 0%, #24ab26 65%, #16821a 100%);
  border-top: 1px solid rgba(190, 255, 180, 0.65);
  box-shadow: inset 0 -1px 0 rgba(255, 255, 255, 0.45);
}

.tile-body {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  flex: 1;
  background: linear-gradient(180deg, #ffffff 0%, #f6f8fb 62%, #e3eaf1 100%);
  border: 1px solid #c3ced8;
  border-top: none;
  border-radius: 2px 2px 6px 6px;
  box-shadow:
    inset 0 2px 0 rgba(255, 255, 255, 0.95),
    inset 0 -3px 4px rgba(130, 152, 174, 0.35),
    0 3px 0 #b8c5d1;
  overflow: hidden;
  padding: 2px;
}

/* 平躺样式（用于副露与结算展示） */
.mj-tile.flat .tile-top-jade {
  display: none;
}
.mj-tile.flat .tile-body {
  border-top: 1px solid #d5dfe8;
  border-radius: 5px;
  box-shadow:
    inset 0 1px 0 #ffffff,
    0 3px 0 #d4dde6,
    0 6px 0 #1f9b24;
}

/* 背面暗牌样式 */
.mj-tile.back .tile-top-jade {
  display: none;
}
.mj-tile.back .tile-body {
  border-top: 1px solid #75ee6a;
  border-color: #218e24;
  border-radius: 6px;
  background: linear-gradient(165deg, #42d436 0%, #20a623 55%, #147c18 100%);
  box-shadow:
    inset 0 2px 2px rgba(255, 255, 255, 0.38),
    0 3px 0 #dbe5ee,
    0 5px 0 #0f6213;
}
.back-gloss {
  width: 72%;
  height: 76%;
  border-radius: 3px;
  border: 1px solid rgba(212, 255, 206, 0.42);
  background: linear-gradient(135deg, rgba(255, 255, 255, 0.2), transparent 65%);
}

/* 四档尺寸 */
.mj-tile.xs {
  width: 28px;
  height: 40px;
}
.mj-tile.xs .tile-top-jade { height: 4px; border-radius: 4px 4px 0 0; }
.mj-tile.xs .tile-body { border-radius: 1px 1px 4px 4px; padding: 1px; }

.mj-tile.sm {
  width: 36px;
  height: 52px;
}
.mj-tile.sm .tile-top-jade { height: 5px; border-radius: 5px 5px 0 0; }
.mj-tile.sm .tile-body { border-radius: 2px 2px 5px 5px; padding: 1px; }

.mj-tile.md {
  width: 46px;
  height: 66px;
}
.mj-tile.md .tile-top-jade { height: 6px; border-radius: 6px 6px 0 0; }

.mj-tile.lg {
  width: clamp(42px, 4.45vw, 62px);
  height: clamp(62px, 6.45vw, 90px);
}
.mj-tile.lg .tile-top-jade {
  height: clamp(6px, 0.65vw, 9px);
  border-radius: 7px 7px 0 0;
}
.mj-tile.lg .tile-body {
  border-radius: 2px 2px 7px 7px;
  padding: 2px 1px;
}

/* 交互态 */
.mj-tile.clickable {
  cursor: pointer;
}
.mj-tile.clickable:hover:not(:disabled) {
  transform: translateY(-9px);
  filter: drop-shadow(0 12px 14px rgba(0, 0, 0, 0.55));
}
.mj-tile.selected {
  transform: translateY(-18px) !important;
  filter: drop-shadow(0 0 12px rgba(251, 191, 36, 0.9)) drop-shadow(0 16px 18px rgba(0, 0, 0, 0.6));
}
.mj-tile.selected .tile-body {
  border-color: #fbbf24;
  box-shadow:
    0 0 0 2px #fde047,
    inset 0 2px 0 #ffffff,
    0 4px 0 #c7a24e;
}
.mj-tile.highlight .tile-body {
  border-color: #f97316;
  box-shadow:
    0 0 0 2px #fb923c,
    0 0 14px rgba(251, 146, 60, 0.85);
}
.mj-tile.drawn {
  margin-left: clamp(10px, 1.35vw, 20px);
}
.mj-tile.disabled {
  cursor: default;
}
</style>
