<script setup lang="ts">
import { storeToRefs } from 'pinia'
import { useToastStore } from '@/stores/toast'

const toast = useToastStore()
const { items } = storeToRefs(toast)
</script>

<template>
  <div class="toast-wrap">
    <div v-for="t in items" :key="t.id" class="toast" :class="t.type">{{ t.message }}</div>
  </div>
</template>
