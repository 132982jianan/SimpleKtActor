<template>
  <div class="mj-badge" :class="[align, { active, winner, compact }]">
    <div class="badge-top">
      <span class="wind-seal" :class="{ dealer }">{{ wind }}</span>
      <strong class="player-name" :title="name">{{ name }}</strong>
      <span v-if="dealer" class="dealer-tag">庄</span>
    </div>

    <div class="badge-sub">
      <span v-if="beansText !== undefined" class="beans-pill">
        <i class="bean-coin" aria-hidden="true"></i>
        <b>{{ beansText }}</b>
      </span>
      <span v-if="handCount !== undefined" class="remain-pill">余 {{ handCount }} 张</span>
      <span v-if="deltaText" class="delta-pill" :class="deltaPositive ? 'pos' : 'neg'">
        {{ deltaText }}
      </span>
    </div>

    <div v-if="offline || trustee || winLabel || isMeTag" class="badge-flags">
      <span v-if="isMeTag" class="chip me">我</span>
      <span v-if="winLabel" class="chip win">{{ winLabel }}</span>
      <span v-if="offline" class="chip offline">离线</span>
      <span v-if="trustee" class="chip trustee">托管</span>
    </div>
  </div>
</template>

<script setup lang="ts">
withDefaults(
  defineProps<{
    name: string
    wind: string
    dealer?: boolean
    active?: boolean
    winner?: boolean
    beansText?: string
    handCount?: number
    deltaText?: string
    deltaPositive?: boolean
    winLabel?: string
    offline?: boolean
    trustee?: boolean
    isMeTag?: boolean
    align?: 'left' | 'right' | 'top' | 'bottom'
    compact?: boolean
  }>(),
  {
    dealer: false,
    active: false,
    winner: false,
    deltaPositive: true,
    offline: false,
    trustee: false,
    isMeTag: false,
    align: 'left',
    compact: false,
  },
)
</script>

<style scoped>
.mj-badge {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-width: 116px;
  max-width: clamp(122px, 13.5vw, 178px);
  padding: 8px 11px;
  border-radius: 11px;
  background: linear-gradient(160deg, rgba(24, 15, 25, 0.84), rgba(10, 22, 28, 0.88));
  border: 1px solid rgba(226, 191, 118, 0.42);
  box-shadow:
    0 8px 20px rgba(0, 0, 0, 0.48),
    inset 0 1px 0 rgba(255, 241, 200, 0.16);
  backdrop-filter: blur(6px);
  color: #f8f2e2;
  transition: border-color 0.2s ease, box-shadow 0.2s ease, transform 0.2s ease;
  pointer-events: auto;
}

.mj-badge.compact {
  padding: 6px 10px;
  gap: 4px;
  min-width: 118px;
}

.mj-badge.active {
  border-color: #ffd54a;
  box-shadow:
    0 0 0 1px rgba(255, 220, 88, 0.72),
    0 0 22px rgba(251, 191, 36, 0.55),
    0 8px 20px rgba(0, 0, 0, 0.52);
}

.mj-badge.winner {
  background: linear-gradient(160deg, rgba(16, 62, 42, 0.9), rgba(8, 34, 28, 0.92));
  border-color: #4ade80;
}

.badge-top {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.wind-seal {
  width: 22px;
  height: 22px;
  flex-shrink: 0;
  border-radius: 6px;
  display: grid;
  place-items: center;
  background: linear-gradient(145deg, #2b4a62, #15283a);
  border: 1px solid rgba(160, 202, 226, 0.48);
  color: #dceeff;
  font: 800 13px 'STKaiti', 'KaiTi', serif;
}

.wind-seal.dealer {
  background: linear-gradient(145deg, #f59e0b, #b45309);
  border-color: #fde68a;
  color: #fffbeb;
}

.player-name {
  font-size: 13px;
  font-weight: 700;
  color: #fff7e2;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  flex: 1;
}

.dealer-tag {
  flex-shrink: 0;
  padding: 1px 5px;
  border-radius: 4px;
  background: linear-gradient(145deg, #f59e0b, #b45309);
  color: #fffbeb;
  font-size: 10px;
  font-weight: 800;
  line-height: 1.3;
}

.badge-sub {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
}

.beans-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: #ffd866;
  font-weight: 700;
  white-space: nowrap;
}

.bean-coin {
  width: 13px;
  height: 13px;
  border-radius: 50%;
  background: radial-gradient(circle at 35% 30%, #fff4a8, #f5b31a 60%, #b36b06 100%);
  border: 1px solid #ffe98a;
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.45);
  display: inline-block;
  flex-shrink: 0;
}

.remain-pill {
  font-size: 11px;
  color: #a9e5dc;
  white-space: nowrap;
}

.delta-pill {
  font-size: 12px;
  font-weight: 800;
  white-space: nowrap;
}
.delta-pill.pos { color: #4ade80; }
.delta-pill.neg { color: #f87171; }

.badge-flags {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
}

.chip {
  font-size: 10px;
  font-weight: 700;
  padding: 1px 6px;
  border-radius: 4px;
  line-height: 1.35;
}
.chip.me { background: rgba(15, 118, 110, 0.85); color: #ccfbf1; border: 1px solid rgba(94, 234, 212, 0.5); }
.chip.win { background: rgba(21, 128, 61, 0.9); color: #dcfce7; border: 1px solid #4ade80; }
.chip.offline { background: rgba(127, 29, 29, 0.92); color: #fecaca; }
.chip.trustee { background: rgba(146, 64, 14, 0.92); color: #fef3c7; }
</style>
