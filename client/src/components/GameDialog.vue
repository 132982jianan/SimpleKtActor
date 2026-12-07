<template>
  <dialog ref="dialog" class="game-dialog" :class="{ compact }" :aria-label="title" @cancel.prevent="emit('close')" @click="backdrop">
    <div class="dialog-shell">
      <header><div><img v-if="icon" :src="icon" alt="" /><h2>{{ title }}</h2></div><button class="cross" type="button" aria-label="关闭" @click="emit('close')">×</button></header>
      <div class="dialog-content"><slot /></div>
      <div v-if="store.toastMessage" role="status" class="dialog-notice" :class="{ error: store.toastIsError }">{{ store.toastMessage }}</div>
    </div>
  </dialog>
</template>
<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { useGameStore } from '../stores/gameStore'
defineProps<{ title: string; icon?: string; compact?: boolean }>()
const emit = defineEmits<{ close: [] }>()
const store = useGameStore()
const dialog = ref<HTMLDialogElement>()
onMounted(() => dialog.value?.showModal())
onUnmounted(() => { if (dialog.value?.open) dialog.value.close() })
function backdrop(event: MouseEvent) {
  if (event.target === dialog.value) emit('close')
}
</script>
<style scoped>
.game-dialog { padding: 0; background: transparent; border: 0; color: #f6f0e3; width: min(900px,94vw); max-width: 96vw; max-height: 90dvh; overflow: auto; box-shadow: 0 24px 100px #010b10ab; }
.game-dialog.compact { width: min(430px,94vw); }
.game-dialog::backdrop { background: #05121896; backdrop-filter: blur(4px); }
.dialog-shell { background: linear-gradient(125deg,#1d3238,#14252d 55%,#162b32); border: 1px solid #988258; padding: 5px; }
header { display: flex; justify-content: space-between; align-items: center; padding: 9px 15px 11px; border-bottom: 1px solid #b69b6559; }
header div { display: flex; align-items: center; gap: 10px; } header img { width: 39px; height: 39px; border-radius: 8px; }
h2 { font: 600 23px/1.2 var(--display); color: #f4d99e; margin: 0; letter-spacing: .1em; }
.cross { border: 1px solid #a88e5963; border-radius: 4px; background: #0e2228; color: #e9d4aa; width: 36px; height: 36px; font-size: 24px; cursor:pointer; }
.dialog-content { padding: clamp(12px,2.4vw,24px); }
.dialog-notice { position: sticky; bottom: 5px; margin: 0 auto 5px; width: fit-content; background: #19544a; padding: 7px 16px; border-radius: 20px; font-size: 13px; }.error { background: #79382f; }
</style>
