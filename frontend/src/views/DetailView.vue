<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { api } from '@/lib/api'
import type { CaptchaVO, MiaoshaGoodsVO, MiaoshaResultVO } from '@/lib/types'
import { formatPrice, lotNo, priceNum } from '@/lib/format'
import { useAuthStore } from '@/stores/auth'
import { useToastStore } from '@/stores/toast'
import BaseModal from '@/components/BaseModal.vue'
import CountdownClock from '@/components/CountdownClock.vue'
import EmptyState from '@/components/EmptyState.vue'
import StatusStamp from '@/components/StatusStamp.vue'
import StockTicks from '@/components/StockTicks.vue'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const toast = useToastStore()

const goodsId = computed(() => Number(route.params.goodsId))

const detail = ref<MiaoshaGoodsVO | null>(null)
const loading = ref(true)
const error = ref('')
const reloading = ref(false)

// 验证码弹窗
const captchaOpen = ref(false)
const captchaId = ref('')
const captchaImage = ref('')
const captchaCode = ref('')
const captchaSubmitting = ref(false)
const captchaInput = ref<HTMLInputElement | null>(null)

// 结果弹窗
interface ResultState {
  open: boolean
  kind: 'success' | 'fail' | 'queue'
  seal: string
  title: string
  desc: string
  orderId: number | null
  timeout: boolean
}
const result = reactive<ResultState>({
  open: false,
  kind: 'queue',
  seal: '排队',
  title: '',
  desc: '',
  orderId: null,
  timeout: false
})

let pollTimer: number | undefined
let pollCount = 0
let refreshTimer: number | undefined

const total = computed(() => Math.max(0, detail.value?.totalStock || 0))
const stock = computed(() => Math.max(0, detail.value?.stockCount || 0))
const sold = computed(() => Math.max(0, total.value - stock.value))
const soldOut = computed(() => detail.value?.status === 1 && stock.value <= 0)
const button = computed(() => {
  const d = detail.value
  if (!d) return { label: '秒杀已结束', disabled: true }
  if (d.status === 1) return soldOut.value ? { label: '已售罄', disabled: true } : { label: '立即秒杀', disabled: false }
  if (d.status === 0) return { label: '即将开始', disabled: true }
  return { label: '秒杀已结束', disabled: true }
})

async function loadDetail(silent = false) {
  if (!silent) {
    loading.value = true
    error.value = ''
  }
  const res = await api.get<MiaoshaGoodsVO>('/api/miaosha/detail/' + goodsId.value)
  if (!silent) loading.value = false
  if (res.code !== 0) {
    if (!silent) error.value = res.message || '请稍后重试'
    return
  }
  detail.value = res.data
}

function onCountdownExpire() {
  // 倒计时归零：活动状态可能切换（未开始→进行中 / 进行中→已结束），静默刷新一次
  if (reloading.value) return
  reloading.value = true
  window.setTimeout(() => {
    reloading.value = false
    loadDetail(true)
  }, 800)
}

// ---------- 验证码弹窗 ----------
function openCaptcha() {
  if (!auth.loggedIn) {
    toast.error('请先登录后再秒杀')
    window.setTimeout(() => {
      router.push({ name: 'login', query: { redirect: route.fullPath } })
    }, 400)
    return
  }
  if (!detail.value || detail.value.status !== 1 || detail.value.stockCount <= 0) {
    toast.error('当前不可秒杀')
    return
  }
  captchaOpen.value = true
  refreshCaptcha()
}

async function refreshCaptcha() {
  const res = await api.get<CaptchaVO>('/api/miaosha/captcha?goodsId=' + goodsId.value)
  if (res.code !== 0) {
    toast.error(res.message || '获取验证码失败')
    return
  }
  captchaId.value = res.data.captchaId
  captchaImage.value = res.data.image
  captchaCode.value = ''
  await nextTick()
  captchaInput.value?.focus()
}

async function submitCaptcha() {
  const code = captchaCode.value.trim()
  if (!code) {
    toast.error('请输入验证码答案')
    return
  }
  if (captchaSubmitting.value) return
  captchaSubmitting.value = true
  const res = await api.post<string>('/api/miaosha/path', {
    goodsId: goodsId.value,
    captchaId: captchaId.value,
    captchaCode: code
  })
  captchaSubmitting.value = false
  if (res.code !== 0) {
    toast.error(res.message || '验证失败')
    if (res.code === 1107) {
      refreshCaptcha()
    } else {
      captchaOpen.value = false
      loadDetail(true)
    }
    return
  }
  captchaOpen.value = false
  await doMiaosha(res.data)
}

// ---------- 秒杀 & 轮询结果 ----------
function showResult(
  kind: ResultState['kind'],
  seal: string,
  title: string,
  desc: string,
  orderId: number | null = null,
  timeout = false
) {
  Object.assign(result, { open: true, kind, seal, title, desc, orderId, timeout })
}

async function doMiaosha(path: string) {
  showResult('queue', '排队', '正在排队', '请求已发送，正在等待落槌结果')
  const res = await api.post('/api/miaosha/' + path + '/do_miaosha', { goodsId: goodsId.value })
  if (res.code !== 0) {
    if (res.code === 401) return
    showResult('fail', '未中', '秒杀失败', res.message || '请稍后再试')
    loadDetail(true)
    return
  }
  pollCount = 0
  pollResult()
}

function pollResult() {
  window.clearTimeout(pollTimer)
  pollTimer = window.setTimeout(async () => {
    pollCount++
    const res = await api.get<MiaoshaResultVO>('/api/miaosha/result?goodsId=' + goodsId.value)
    if (res.code === 401) {
      pollTimer = undefined
      return
    }
    if (res.code === 0 && res.data) {
      if (res.data.status === 1) {
        pollTimer = undefined
        showResult('success', '成交', '秒杀成功', '', res.data.orderId ?? null)
        return
      }
      if (res.data.status === 2) {
        pollTimer = undefined
        showResult('fail', '未中', '秒杀失败', res.data.reason || '很遗憾，下次再来')
        loadDetail(true)
        return
      }
    }
    if (pollCount >= 25) {
      pollTimer = undefined
      showResult('queue', '排队', '仍在排队', '当前抢购人数较多，请稍后在「我的订单」中查看结果', null, true)
      return
    }
    pollResult()
  }, 500)
}

function closeResult() {
  result.open = false
  loadDetail(true)
}

function goOrder() {
  result.open = false
  router.push('/order')
}

watch(goodsId, () => {
  detail.value = null
  loadDetail()
})

onMounted(() => {
  loadDetail()
  // 进行中：每 5 秒静默刷新一次实时库存
  refreshTimer = window.setInterval(() => {
    if (detail.value?.status === 1 && !pollTimer && !captchaOpen.value && !result.open && !loading.value) {
      loadDetail(true)
    }
  }, 5000)
})

onBeforeUnmount(() => {
  window.clearTimeout(pollTimer)
  window.clearInterval(refreshTimer)
})
</script>

<template>
  <div class="container">
    <div class="detail-top">
      <RouterLink class="back-link" to="/">← 返回秒杀场次</RouterLink>
      <span v-if="detail" class="lot-no"><small>LOT</small>{{ lotNo(detail.id) }}</span>
    </div>

    <div v-if="loading" class="empty"><div class="empty-title">正在加载拍品...</div></div>

    <div v-else-if="error" class="panel">
      <EmptyState icon="bag" title="无法加载该拍品" :desc="error">
        <RouterLink class="btn btn-outline" to="/">返回秒杀场次</RouterLink>
      </EmptyState>
    </div>

    <template v-else-if="detail">
      <div class="detail-wrap">
        <div class="detail-cover">
          <img :src="detail.goodsImg || '/img/goods-1.svg'" :alt="detail.goodsName">
          <StatusStamp class="cover-stamp" :status="detail.status" :sold-out="soldOut" />
        </div>
        <div class="detail-info">
          <h1 class="detail-name">{{ detail.goodsName }}</h1>
          <p class="detail-title">{{ detail.goodsTitle || '' }}</p>
          <div class="price-block">
            <span class="now"><small>¥</small>{{ priceNum(detail.miaoshaPrice) }}</span>
            <span class="old">{{ formatPrice(detail.goodsPrice) }}</span>
            <span class="save">立省 {{ formatPrice(detail.goodsPrice - detail.miaoshaPrice) }}</span>
          </div>
          <div class="kv">
            <span class="k">活动时间</span>
            <span class="v">{{ detail.startDate }} ~ {{ detail.endDate }}</span>
          </div>
          <div class="kv">
            <span class="k">场上余量</span>
            <span class="v">已抢 {{ sold }} / {{ total }} 件，余 {{ stock }} 件</span>
          </div>
          <StockTicks :total="total" :stock="stock" />
          <CountdownClock
            variant="board"
            :status="detail.status"
            :start-time="detail.startTime"
            :end-time="detail.endTime"
            @expire="onCountdownExpire"
          />
          <div class="detail-actions">
            <button class="btn btn-primary btn-lg" type="button" :disabled="button.disabled" @click="openCaptcha">
              {{ button.label }}
            </button>
            <RouterLink class="btn btn-outline btn-lg" to="/order">我的订单</RouterLink>
          </div>
          <div class="steps">
            <span><b>01</b>点击立即秒杀</span>
            <span><b>02</b>完成图形验证</span>
            <span><b>03</b>等待落槌结果</span>
          </div>
        </div>
      </div>

      <section class="detail-desc">
        <h2>拍品说明</h2>
        <p>{{ detail.goodsDetail || '暂无详情' }}</p>
      </section>
    </template>

    <!-- 验证码弹窗 -->
    <BaseModal :open="captchaOpen" @close="captchaOpen = false">
      <h3>安全验证</h3>
      <p class="hint">请计算图片中的算式并输入答案，验证通过后获取本次秒杀地址。</p>
      <div class="captcha-box">
        <img :src="captchaImage" alt="图形验证码" title="点击刷新" @click="refreshCaptcha">
        <input
          ref="captchaInput"
          v-model="captchaCode"
          placeholder="输入计算结果"
          maxlength="3"
          inputmode="numeric"
          autocomplete="off"
          @keydown.enter="submitCaptcha"
        >
      </div>
      <div class="modal-actions">
        <button class="btn btn-outline" type="button" @click="captchaOpen = false">取消</button>
        <button class="btn btn-primary" type="button" :disabled="captchaSubmitting" @click="submitCaptcha">
          {{ captchaSubmitting ? '验证中...' : '确认秒杀' }}
        </button>
      </div>
    </BaseModal>

    <!-- 结果弹窗 -->
    <BaseModal :open="result.open" @close="closeResult">
      <div class="result">
        <div class="seal" :class="result.kind"><span>{{ result.seal }}</span></div>
        <div class="result-title">{{ result.title }}</div>
        <div class="result-desc">
          <template v-if="result.orderId !== null">
            订单号 <span class="order-no">{{ result.orderId }}</span>，请在 30 分钟内完成支付
          </template>
          <template v-else>{{ result.desc }}</template>
        </div>
      </div>
      <div class="modal-actions">
        <template v-if="result.kind === 'success'">
          <button class="btn btn-primary" type="button" @click="goOrder">去支付</button>
          <button class="btn btn-outline" type="button" @click="closeResult">继续逛逛</button>
        </template>
        <template v-else-if="result.timeout">
          <button class="btn btn-primary" type="button" @click="goOrder">查看我的订单</button>
          <button class="btn btn-outline" type="button" @click="closeResult">关闭</button>
        </template>
        <template v-else-if="result.kind === 'fail'">
          <button class="btn btn-primary btn-block" type="button" @click="closeResult">我知道了</button>
        </template>
      </div>
    </BaseModal>
  </div>
</template>
