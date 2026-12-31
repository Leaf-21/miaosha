import { onBeforeUnmount, onMounted, ref, type Ref } from 'vue'

/** 每秒更新的响应式当前时间戳，用于倒计时 */
export function useNow(intervalMs = 1000): Ref<number> {
  const now = ref(Date.now())
  let timer: number | undefined
  onMounted(() => {
    timer = window.setInterval(() => {
      now.value = Date.now()
    }, intervalMs)
  })
  onBeforeUnmount(() => {
    if (timer !== undefined) window.clearInterval(timer)
  })
  return now
}
