<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { api } from '@/lib/api'
import type { OrderVO } from '@/lib/types'
import { formatPrice } from '@/lib/format'
import { useAuthStore } from '@/stores/auth'
import { useToastStore } from '@/stores/toast'
import EmptyState from '@/components/EmptyState.vue'

const auth = useAuthStore()
const toast = useToastStore()
const router = useRouter()

const orders = ref<OrderVO[]>([])
const loading = ref(true)
const error = ref('')

function stampClass(status: number): string {
  if (status === 0) return 'stamp-unpaid'
  if (status === 1) return 'stamp-paid'
  return 'stamp-cancelled'
}

async function load() {
  if (!auth.loggedIn) {
    router.replace({ name: 'login', query: { redirect: '/order' } })
    return
  }
  loading.value = true
  error.value = ''
  const res = await api.get<OrderVO[]>('/api/order/list')
  loading.value = false
  if (res.code !== 0) {
    error.value = res.message || '请稍后重试'
    return
  }
  orders.value = res.data || []
}

async function pay(orderId: number) {
  const res = await api.post('/api/order/pay', { orderId })
  if (res.code === 0) toast.success('支付成功（模拟）')
  else toast.error(res.message || '支付失败')
  load()
}

onMounted(load)
</script>

<template>
  <div class="container">
    <div class="detail-top">
      <h1 class="detail-name" style="font-size: 26px">我的订单</h1>
      <span style="color: var(--text-3); font-size: 13px">未支付订单 30 分钟内有效，超时自动取消并释放库存</span>
    </div>

    <div class="order-list">
      <div v-if="loading" class="empty"><div class="empty-title">正在加载订单...</div></div>
      <EmptyState v-else-if="error" icon="receipt" title="无法加载订单" :desc="error" />
      <EmptyState v-else-if="!orders.length" icon="receipt" title="还没有订单" desc="秒杀成功后，成交凭单会出现在这里">
        <RouterLink class="btn btn-primary" to="/">去秒杀场次看看</RouterLink>
      </EmptyState>
      <template v-else>
        <article v-for="o in orders" :key="o.orderId" class="order-card">
          <div class="order-head">
            <span class="order-no">订单号 {{ o.orderId }}</span>
            <span class="stamp" :class="stampClass(o.status)">{{ o.statusDesc }}</span>
          </div>
          <div class="order-body">
            <div class="thumb"><img :src="o.goodsImg || '/img/goods-1.svg'" alt=""></div>
            <div class="main">
              <div class="name">{{ o.goodsName }}</div>
              <div class="meta">
                <span>下单 {{ o.createDate || '-' }}</span>
                <span v-if="o.payDate">支付 {{ o.payDate }}</span>
              </div>
            </div>
            <div class="price">{{ formatPrice(o.goodsPrice) }}</div>
          </div>
          <div class="order-foot">
            <span>数量 × {{ o.goodsCount }}</span>
            <div class="actions">
              <button v-if="o.status === 0" class="btn btn-primary btn-sm" type="button" @click="pay(o.orderId)">去支付</button>
            </div>
          </div>
        </article>
      </template>
    </div>
  </div>
</template>
