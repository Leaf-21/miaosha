<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { api } from '@/lib/api'
import type { MiaoshaGoodsVO } from '@/lib/types'
import LotCard from '@/components/LotCard.vue'
import EmptyState from '@/components/EmptyState.vue'

const items = ref<MiaoshaGoodsVO[]>([])
const loading = ref(true)
const error = ref('')

const stats = computed(() => ({
  ongoing: items.value.filter((i) => i.status === 1).length,
  upcoming: items.value.filter((i) => i.status === 0).length,
  ended: items.value.filter((i) => i.status === 2).length
}))

async function load() {
  loading.value = true
  error.value = ''
  const res = await api.get<MiaoshaGoodsVO[]>('/api/miaosha/list')
  loading.value = false
  if (res.code !== 0) {
    error.value = res.message || '请稍后重试'
    return
  }
  items.value = res.data || []
}

onMounted(load)
</script>

<template>
  <div class="container">
    <section class="hero">
      <div>
        <h1>
          限时秒杀
          <span class="hero-seal" aria-hidden="true"><span>落</span><span>槌</span><span>即</span><span>止</span></span>
        </h1>
        <p>每件拍品每人限购 1 件。秒杀成功后请在 30 分钟内完成支付，超时订单自动取消并释放库存。</p>
      </div>
      <div class="hero-stats">
        <div class="stat"><span class="stat-num">{{ stats.ongoing }}</span><span class="stat-label">场进行中</span></div>
        <div class="stat"><span class="stat-num">{{ stats.upcoming }}</span><span class="stat-label">场即将开始</span></div>
        <div class="stat"><span class="stat-num">{{ stats.ended }}</span><span class="stat-label">场已结束</span></div>
      </div>
    </section>

    <div class="goods-grid">
      <div v-if="loading" class="empty"><div class="empty-title">正在加载秒杀场次...</div></div>
      <EmptyState v-else-if="error" icon="bag" title="暂时无法加载秒杀场次" :desc="error" />
      <EmptyState v-else-if="!items.length" icon="bag" title="暂无秒杀场次" desc="新的拍品正在筹备中，请稍后再来" />
      <template v-else>
        <LotCard v-for="it in items" :key="it.id" :item="it" @expire="load" />
      </template>
    </div>
  </div>
</template>
