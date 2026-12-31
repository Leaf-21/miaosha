<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{ total: number; stock: number }>()

const percent = computed(() => {
  const total = Math.max(0, props.total || 0)
  const stock = Math.max(0, props.stock || 0)
  if (!total) return 0
  return Math.min(100, Math.round((Math.max(0, total - stock) / total) * 100))
})
</script>

<template>
  <div class="ticks" aria-hidden="true">
    <i :style="{ width: percent + '%' }"></i>
  </div>
</template>
