<template>
  <div class="slg-modal-mask" @click.self="emit('close')">
    <div class="slg-modal">
      <header class="slg-modal-head">
        <h3>⛵ 王国永久迁服（零断线热切）</h3>
        <button class="close-btn" @click="emit('close')">✕</button>
      </header>

      <div v-if="!preview" class="loading-box">正在校验迁服条件…</div>
      <div v-else class="modal-body">
        <div class="meta-bar">
          <span>当前归属：<strong>{{ preview.currentSectorId }} 服</strong></span>
          <span>持有移民令：<strong>{{ preview.migrateItemCount }}</strong> 枚</span>
          <span>迁服冷却：<strong>{{ cooldownRemainSec > 0 ? `${cooldownRemainSec}s` : '已就绪' }}</strong></span>
        </div>

        <div class="check-grid">
          <div class="check-item" :class="{ ok: preview.noGuildOk }">
            {{ preview.noGuildOk ? '✔' : '✘' }} 已退出原联盟
          </div>
          <div class="check-item" :class="{ ok: preview.noMarchOk }">
            {{ preview.noMarchOk ? '✔' : '✘' }} 无在外部队与集结
          </div>
          <div class="check-item" :class="{ ok: preview.notInKvkOk }">
            {{ preview.notInKvkOk ? '✔' : '✘' }} 未身处跨服战场
          </div>
          <div class="check-item" :class="{ ok: preview.itemEnoughOk }">
            {{ preview.itemEnoughOk ? '✔' : '✘' }} 移民令数量充足
          </div>
        </div>

        <h4 class="sec-title">选择目标王国</h4>
        <div class="sector-list">
          <div v-for="sec in preview.targets" :key="sec.sectorId || 0" class="sector-card">
            <div>
              <strong>{{ sec.sectorName }}（S{{ sec.sectorId }}）</strong>
              <small>已入驻领主：{{ sec.registeredCount ?? 0 }} 人 · {{ sec.allowMigrateIn ? '开放迁入' : '暂未开放' }}</small>
            </div>
            <button
              class="gold-btn"
              :disabled="!canMigrate || !sec.allowMigrateIn || sec.sectorId === preview.currentSectorId"
              @click="doMigrate(sec.sectorId || 0)"
            >
              {{ sec.sectorId === preview.currentSectorId ? '当前王国' : '立即迁服' }}
            </button>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useSlgStore } from '../../stores/slgStore'

const emit = defineEmits<{ close: [] }>()
const slg = useSlgStore()
const preview = computed(() => slg.migratePreview)

// 实时每秒倒计时（收到服务端 preview 时锚定结束时间戳，倒计时归 0 自动解锁「立即迁服」按钮）
const nowMs = ref(Date.now())
const cooldownEndAtMs = ref(0)
let timer: ReturnType<typeof setInterval> | null = null

watch(
  preview,
  p => {
    const sec = Math.max(0, Number(p?.cooldownRemainSec ?? 0))
    cooldownEndAtMs.value = sec > 0 ? Date.now() + sec * 1000 : 0
    nowMs.value = Date.now()
  },
  { immediate: true },
)

const cooldownRemainSec = computed(() => {
  if (cooldownEndAtMs.value <= 0) return 0
  return Math.max(0, Math.ceil((cooldownEndAtMs.value - nowMs.value) / 1000))
})

const canMigrate = computed(() => {
  const p = preview.value
  if (!p) return false
  return !!p.noGuildOk && !!p.noMarchOk && !!p.notInKvkOk && !!p.itemEnoughOk && cooldownRemainSec.value <= 0
})

onMounted(() => {
  slg.requestMigratePreview()
  timer = setInterval(() => {
    nowMs.value = Date.now()
  }, 500)
})

onBeforeUnmount(() => {
  if (timer) clearInterval(timer)
})

function doMigrate(sectorId: number) {
  if (!sectorId) return
  slg.executeMigrate(sectorId)
  emit('close')
}
</script>

<style scoped>
.slg-modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(8, 13, 22, 0.78);
  display: grid;
  place-items: center;
  z-index: 600;
}
.slg-modal {
  width: min(560px, 94vw);
  background: linear-gradient(180deg, #241c15, #181410);
  border: 2px solid #c59b47;
  border-radius: 14px;
  color: #fef3c7;
  overflow: hidden;
  box-shadow: 0 24px 60px rgba(0, 0, 0, 0.7);
}
.slg-modal-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 14px 18px;
  background: linear-gradient(90deg, #3b2a19, #291e12);
  border-bottom: 1px solid rgba(197, 155, 71, 0.45);
}
.slg-modal-head h3 {
  margin: 0;
  font-size: 16px;
}
.close-btn {
  background: none;
  border: none;
  color: #fcd34d;
  font-size: 18px;
  cursor: pointer;
}
.modal-body, .loading-box {
  padding: 16px 18px;
}
.meta-bar {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  background: rgba(0, 0, 0, 0.35);
  padding: 10px 12px;
  border-radius: 8px;
  margin-bottom: 12px;
}
.check-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
  margin-bottom: 16px;
}
.check-item {
  padding: 8px 10px;
  border-radius: 8px;
  font-size: 13px;
  background: rgba(153, 27, 27, 0.35);
  border: 1px solid rgba(239, 68, 68, 0.45);
  color: #fecaca;
}
.check-item.ok {
  background: rgba(6, 95, 70, 0.35);
  border-color: rgba(52, 211, 153, 0.45);
  color: #a7f3d0;
}
.sec-title {
  margin: 0 0 8px;
  font-size: 14px;
  color: #fcd34d;
}
.sector-list {
  display: grid;
  gap: 8px;
}
.sector-card {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 10px 12px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(197, 155, 71, 0.35);
}
.sector-card small {
  display: block;
  color: #cbd5e1;
  margin-top: 2px;
}
.gold-btn {
  background: linear-gradient(180deg, #eab308, #b45309);
  color: #1c130a;
  font-weight: 700;
  border: 1px solid #fef08a;
  border-radius: 8px;
  padding: 7px 14px;
  cursor: pointer;
}
.gold-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
</style>
