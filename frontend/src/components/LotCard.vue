<script setup lang="ts">
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import type { MiaoshaGoodsVO } from '@/lib/types'
import { formatPrice, lotNo, priceNum } from '@/lib/format'
import StatusStamp from './StatusStamp.vue'
import StockTicks from './StockTicks.vue'
import CountdownClock from './CountdownClock.vue'

const props = defineProps<{ item: MiaoshaGoodsVO }>()
const emit = defineEmits<{ (e: 'expire'): void }>()

const total = computed(() => Math.max(0, props.item.totalStock || 0))
const stock = computed(() => Math.max(0, props.item.stockCount || 0))
const sold = computed(() => Math.max(0, total.value - stock.value))
const soldOut = computed(() => props.item.status === 1 && stock.value <= 0)

const action = computed(() => {
  if (props.item.status === 1) {
    return soldOut.value ? { text: '已售罄', cls: 'btn-muted' } : { text: '立即抢购', cls: 'btn-primary' }
  }
  return props.item.status === 2 ? { text: '查看详情', cls: 'btn-muted' } : { text: '查看详情', cls: 'btn-outline' }
})
</script>

<template>
  <article class="lot-card">
    <div class="lot-head">
      <span class="lot-no"><small>LOT</small>{{ lotNo(item.id) }}</span>
      <StatusStamp :status="item.status" :sold-out="soldOut" />
    </div>
    <RouterLink class="lot-cover" :to="`/detail/${item.goodsId}`" :aria-label="item.goodsName">
      <img :src="item.goodsImg || '/img/goods-1.svg'" :alt="item.goodsName">
    </RouterLink>
    <div class="lot-body">
      <h3 class="lot-name">{{ item.goodsName }}</h3>
      <p class="lot-sub">{{ item.goodsTitle || '' }}</p>
      <div class="lot-price">
        <span class="now">{{ priceNum(item.miaoshaPrice) }}</span>
        <span class="old">{{ formatPrice(item.goodsPrice) }}</span>
        <span class="save">省 {{ formatPrice(item.goodsPrice - item.miaoshaPrice) }}</span>
      </div>
      <div class="stock-row"><span>已抢 <b>{{ sold }}</b> 件</span><span>余 <b>{{ stock }}</b> / {{ total }}</span></div>
      <StockTicks :total="total" :stock="stock" />
      <CountdownClock :status="item.status" :start-time="item.startTime" :end-time="item.endTime" @expire="emit('expire')" />
      <RouterLink class="btn btn-block" :class="action.cls" :to="`/detail/${item.goodsId}`">{{ action.text }}</RouterLink>
    </div>
  </article>
</template>
