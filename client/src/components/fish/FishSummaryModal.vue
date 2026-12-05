<template>
  <div class="fish-modal-mask" @click.self="$emit('close')">
    <div class="fish-modal-card summary-modal">
      <h3>本场捕鱼战报</h3>
      <p class="sub">{{ summary.tierName || '深海捕鱼' }} · {{ reasonText }}</p>

      <dl class="summary-grid">
        <dt>本场发射子弹</dt><dd>{{ summary.bulletsFired }} 发</dd>
        <dt>捕获海鱼总数</dt><dd>{{ summary.fishCaught }} 条</dd>
        <dt>击杀巨型/Boss 鱼</dt><dd class="gold">{{ summary.bossCaught }} 次</dd>
        <dt>累计赢得豆子</dt><dd class="gold">+{{ summary.beansEarned }} 豆</dd>
        <dt>退还主档剩余子弹</dt><dd class="ammo">{{ summary.returnedBullets }} 发</dd>
        <dt>当前主档子弹库存</dt><dd class="ammo">{{ summary.currentBullets }} 发</dd>
        <dt>当前大厅豆子余额</dt><dd class="gold">{{ summary.currentBeans }} 豆</dd>
      </dl>

      <button class="confirm-btn" @click="$emit('close')">我知道了</button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { proto } from '../../proto/game_proto'
import type { ProtoView } from '../../net/protoView'

const props = defineProps<{
  summary: ProtoView<proto.IFishSessionSummaryPush>
}>()

defineEmits<{ close: [] }>()

const reasonText = computed(() => {
  const R = proto.FishSeatChangeReason
  switch (props.summary.reason) {
    case R.FishSeatStandUp:
      return '主动离座转为观战'
    case R.FishSeatLeaveRoom:
      return '离开捕鱼房间'
    case R.FishSeatAfkKick:
      return '120 秒未开火自动起立'
    case R.FishSeatDisconnectTimeout:
      return '断线超时自动结清'
    case R.FishSeatServerShutdown:
      return '服务器维护自动结清'
    default:
      return '本场子弹与收益已安全结清'
  }
})
</script>

<style scoped>
.fish-modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(5, 22, 34, 0.78);
  display: grid;
  place-items: center;
  z-index: 960;
  backdrop-filter: blur(4px);
}
.summary-modal {
  width: min(420px, 92vw);
  background: linear-gradient(160deg, #0d3244, #071b27);
  border: 1px solid rgba(250, 204, 21, 0.55);
  border-radius: 16px;
  padding: 22px 24px;
  color: #e0f2fe;
  text-align: center;
}
.summary-modal h3 {
  margin: 0;
  font-size: 22px;
  color: #fef08a;
}
.sub {
  margin: 6px 0 16px;
  font-size: 13px;
  color: #7dd3fc;
}
.summary-grid {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 10px 14px;
  margin: 0 0 18px;
  padding: 14px;
  border-radius: 12px;
  background: rgba(8, 47, 73, 0.65);
  font-size: 14px;
  text-align: left;
}
.summary-grid dt {
  color: #94a3b8;
}
.summary-grid dd {
  margin: 0;
  text-align: right;
  font-weight: 700;
}
.summary-grid dd.gold {
  color: #fde047;
}
.summary-grid dd.ammo {
  color: #5eead4;
}
.confirm-btn {
  width: 100%;
  border: none;
  border-radius: 10px;
  padding: 10px;
  font-weight: 700;
  font-size: 15px;
  cursor: pointer;
  color: #1e1b18;
  background: linear-gradient(135deg, #fde047, #f59e0b);
}
</style>
