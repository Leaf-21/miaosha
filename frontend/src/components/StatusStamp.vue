<script setup lang="ts">
import { computed } from 'vue'
import { statusInfo } from '@/lib/format'

const props = withDefaults(defineProps<{ status: number; soldOut?: boolean }>(), { soldOut: false })

const info = computed(() => (props.soldOut ? { text: '已售罄', stamp: 'stamp-soldout' } : statusInfo(props.status)))
</script>

<template>
  <span class="stamp" :class="info.stamp">{{ info.text }}</span>
</template>
