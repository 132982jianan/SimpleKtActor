<template>
  <span class="notice-dot" role="img" :aria-label="label" :title="label"></span>
</template>

<script setup lang="ts">
defineProps<{ label: string }>()
</script>

<style scoped>
.notice-dot {
  display: inline-block;
  width: 8px;
  height: 8px;
  margin-inline-start: 4px;
  vertical-align: super;
  border: 1px solid #f3d098;
  border-radius: 50%;
  background: #d64d34;
}
</style>
