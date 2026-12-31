<script setup lang="ts">
import { computed, watch } from 'vue'
import { useNow } from '@/lib/useNow'
import { formatCountdown } from '@/lib/format'

const props = withDefaults(
  defineProps<{
    /** 0 未开始 / 1 进行中 / 2 已结束 */
    status: number
    startTime: number
    endTime: number
    /** strip：卡片内计时条；board：详情页计时牌 */
    variant?: 'strip' | 'board'
  }>(),
  { variant: 'strip' }
)

const emit = defineEmits<{ (e: 'expire'): void }>()

const now = useNow(1000)
const target = computed(() => (props.status === 0 ? props.startTime : props.endTime))
const remain = computed(() => Math.max(0, Math.floor((target.value - now.value) / 1000)))
const urgent = computed(() => props.status === 1 && remain.value > 0 && remain.value <= 600)
const label = computed(() => (props.status === 2 ? '已结束' : props.status === 0 ? '距开始' : '距结束'))

// 倒计时归零（未开始 -> 开始 / 进行中 -> 结束）时通知父组件刷新数据
watch(remain, (val, old) => {
  if (old > 0 && val === 0 && props.status !== 2) emit('expire')
})
</script>

<template>
  <div v-if="variant === 'board'" class="clock-board" :class="{ urgent, ended: status === 2 }">
    <span class="k">{{ status === 2 ? '状态' : label }}</span>
    <span class="v">{{ status === 2 ? '已结束' : formatCountdown(remain) }}</span>
  </div>
  <div v-else class="lot-clock" :class="{ urgent, ended: status === 2 }">
    <span class="k">{{ label }}</span>
    <span class="v">{{ status === 2 ? '' : formatCountdown(remain) }}</span>
  </div>
</template>
