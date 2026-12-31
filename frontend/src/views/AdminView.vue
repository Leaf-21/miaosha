<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { api } from '@/lib/api'
import type { Goods, MiaoshaGoodsVO, ReconcileReportVO } from '@/lib/types'
import { formatPrice, lotNo } from '@/lib/format'
import { useAuthStore } from '@/stores/auth'
import { useToastStore } from '@/stores/toast'
import EmptyState from '@/components/EmptyState.vue'
import StatusStamp from '@/components/StatusStamp.vue'

const auth = useAuthStore()
const toast = useToastStore()

function toInputDate(date: Date): string {
  const p = (n: number) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${p(date.getMonth() + 1)}-${p(date.getDate())}T${p(date.getHours())}:${p(date.getMinutes())}`
}

function toDateTime(v: string): string | null {
  if (!v) return null
  return v.replace('T', ' ') + ':00'
}

const now = new Date()
const goodsOptions = [
  { value: '/img/goods-1.svg', label: '默认图片 1（手机）' },
  { value: '/img/goods-2.svg', label: '默认图片 2（相机）' },
  { value: '/img/goods-3.svg', label: '默认图片 3（平板）' },
  { value: '/img/goods-4.svg', label: '默认图片 4（耳机）' },
  { value: '/img/goods-5.svg', label: '默认图片 5（键盘）' },
  { value: '/img/goods-6.svg', label: '默认图片 6（手表）' }
]

// 新增商品
const goodsForm = reactive({
  goodsName: '',
  goodsTitle: '',
  goodsPrice: '' as string | number,
  goodsStock: '' as string | number,
  goodsImg: '/img/goods-1.svg',
  goodsDetail: ''
})
const goodsSubmitting = ref(false)

// 新增秒杀活动
const msForm = reactive({
  goodsId: '' as string | number,
  miaoshaPrice: '' as string | number,
  stockCount: '' as string | number,
  startDate: toInputDate(now),
  endDate: toInputDate(new Date(now.getTime() + 24 * 3600 * 1000))
})
const msSubmitting = ref(false)

// 列表与对账
const goodsList = ref<Goods[]>([])
const activities = ref<MiaoshaGoodsVO[]>([])
const activitiesLoading = ref(false)
const activitiesError = ref('')
const resetStocks = reactive<Record<number, number>>({})
const reconcileRows = ref<ReconcileReportVO[] | null>(null)
const reconciling = ref(false)

async function loadGoods() {
  const res = await api.get<Goods[]>('/api/goods/list')
  if (res.code !== 0) {
    toast.error(res.message || '加载商品失败')
    return
  }
  goodsList.value = res.data || []
  if (!msForm.goodsId && goodsList.value.length) {
    msForm.goodsId = goodsList.value[0].id
  }
}

async function loadActivities() {
  activitiesLoading.value = true
  activitiesError.value = ''
  const res = await api.get<MiaoshaGoodsVO[]>('/api/admin/miaosha/list')
  activitiesLoading.value = false
  if (res.code !== 0) {
    activitiesError.value = res.message || '加载失败'
    return
  }
  activities.value = res.data || []
  for (const a of activities.value) {
    if (resetStocks[a.id] === undefined) resetStocks[a.id] = 100
  }
}

async function createGoods() {
  if (goodsSubmitting.value) return
  goodsSubmitting.value = true
  const res = await api.post<Goods>('/api/admin/goods', {
    goodsName: String(goodsForm.goodsName).trim(),
    goodsTitle: String(goodsForm.goodsTitle).trim(),
    goodsImg: goodsForm.goodsImg,
    goodsDetail: String(goodsForm.goodsDetail).trim(),
    goodsPrice: Number(goodsForm.goodsPrice),
    goodsStock: Number(goodsForm.goodsStock)
  })
  goodsSubmitting.value = false
  if (res.code === 0) {
    toast.success('商品已创建：' + res.data.goodsName)
    Object.assign(goodsForm, { goodsName: '', goodsTitle: '', goodsPrice: '', goodsStock: '', goodsImg: '/img/goods-1.svg', goodsDetail: '' })
    loadGoods()
  } else {
    toast.error(res.message || '创建失败')
  }
}

async function createMiaosha() {
  if (msSubmitting.value) return
  msSubmitting.value = true
  const res = await api.post<MiaoshaGoodsVO>('/api/admin/miaosha', {
    goodsId: Number(msForm.goodsId),
    miaoshaPrice: Number(msForm.miaoshaPrice),
    stockCount: Number(msForm.stockCount),
    startDate: toDateTime(msForm.startDate),
    endDate: toDateTime(msForm.endDate)
  })
  msSubmitting.value = false
  if (res.code === 0) {
    toast.success('秒杀活动已创建并预热库存')
    msForm.miaoshaPrice = ''
    msForm.stockCount = ''
    loadActivities()
  } else {
    toast.error(res.message || '创建失败')
  }
}

async function resetActivity(id: number) {
  const stock = Number(resetStocks[id])
  if (!stock || stock < 1) {
    toast.error('请输入大于 0 的重置库存')
    return
  }
  if (!window.confirm(`确认重置活动 #${id}？将清空该商品所有订单并把库存重置为 ${stock}。`)) return
  const res = await api.post(`/api/admin/miaosha/${id}/reset`, { stock })
  if (res.code === 0) {
    toast.success(`活动已重置，库存 ${stock}`)
    loadActivities()
    loadGoods()
  } else {
    toast.error(res.message || '重置失败')
  }
}

async function reconcileAll() {
  if (reconciling.value) return
  reconciling.value = true
  const res = await api.post<ReconcileReportVO[]>('/api/admin/reconcile', {})
  reconciling.value = false
  if (res.code !== 0) {
    toast.error(res.message || '对账失败')
    return
  }
  reconcileRows.value = res.data || []
  const allOk = reconcileRows.value.every((r) => r.finalConsistent === true)
  if (allOk) toast.success('对账完成：全部一致')
  else toast.error('对账完成：存在异常，请查看报告')
}

function reconcileText(r: ReconcileReportVO): string {
  const redisText = r.redisKeyExists ? r.redisAvailable : '缺失'
  const repairText = r.repaired ? `（已修复为 ${r.repairedTo}，REPAIR 流水 ${r.repairBizId || ''}）` : ''
  return `${r.goodsName || '#' + r.goodsId}：Redis=${redisText}，DB with_hold=${r.dbWithHold}，DB remain=${r.dbRemain}，diff=${r.diff === null ? '-' : r.diff}${repairText}`
}

onMounted(() => {
  if (!auth.isAdmin) return
  loadGoods()
  loadActivities()
})
</script>

<template>
  <div class="container">
    <div class="detail-top">
      <h1 class="detail-name" style="font-size: 26px">管理后台</h1>
    </div>

    <!-- 非管理员 -->
    <div v-if="!auth.isAdmin" class="panel">
      <EmptyState icon="lock" title="仅管理员可访问" desc="请使用管理员账号 admin / admin123 登录后重试">
        <RouterLink class="btn btn-primary" :to="{ name: 'login', query: { redirect: '/admin' } }">去登录</RouterLink>
      </EmptyState>
    </div>

    <template v-else>
      <div class="admin-grid">
        <div class="panel">
          <h3>新增商品</h3>
          <form @submit.prevent="createGoods">
            <div class="form-group"><label for="gName">商品名称</label><input id="gName" v-model="goodsForm.goodsName" required maxlength="128" placeholder="例如：XX 旗舰手机"></div>
            <div class="form-group"><label for="gTitle">商品标题</label><input id="gTitle" v-model="goodsForm.goodsTitle" maxlength="255" placeholder="一句话卖点"></div>
            <div class="form-row">
              <div class="form-group"><label for="gPrice">原价（元）</label><input id="gPrice" v-model="goodsForm.goodsPrice" type="number" step="0.01" min="0.01" required placeholder="1999"></div>
              <div class="form-group"><label for="gStock">总库存</label><input id="gStock" v-model="goodsForm.goodsStock" type="number" min="1" required placeholder="100"></div>
            </div>
            <div class="form-group">
              <label for="gImg">商品图片</label>
              <select id="gImg" v-model="goodsForm.goodsImg">
                <option v-for="opt in goodsOptions" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
              </select>
            </div>
            <div class="form-group"><label for="gDetail">商品详情</label><textarea id="gDetail" v-model="goodsForm.goodsDetail" placeholder="商品描述"></textarea></div>
            <button class="btn btn-primary btn-block" type="submit" :disabled="goodsSubmitting">{{ goodsSubmitting ? '保存中...' : '保存商品' }}</button>
          </form>
        </div>

        <div class="panel">
          <h3>新增秒杀活动</h3>
          <form @submit.prevent="createMiaosha">
            <div class="form-group">
              <label for="msGoodsId">选择商品</label>
              <select id="msGoodsId" v-model="msForm.goodsId" required>
                <option v-for="g in goodsList" :key="g.id" :value="g.id">{{ g.id }} - {{ g.goodsName }}（原价 ¥{{ Number(g.goodsPrice).toFixed(2) }}）</option>
              </select>
            </div>
            <div class="form-row">
              <div class="form-group"><label for="msPrice">秒杀价（元）</label><input id="msPrice" v-model="msForm.miaoshaPrice" type="number" step="0.01" min="0.01" required placeholder="999"></div>
              <div class="form-group"><label for="msStock">秒杀库存</label><input id="msStock" v-model="msForm.stockCount" type="number" min="1" required placeholder="50"></div>
            </div>
            <div class="form-row">
              <div class="form-group"><label for="msStart">开始时间</label><input id="msStart" v-model="msForm.startDate" type="datetime-local" required></div>
              <div class="form-group"><label for="msEnd">结束时间</label><input id="msEnd" v-model="msForm.endDate" type="datetime-local" required></div>
            </div>
            <p class="note">一个商品同一时间只能有一个秒杀活动；创建后自动预热 Redis 库存。</p>
            <button class="btn btn-primary btn-block" type="submit" :disabled="msSubmitting">{{ msSubmitting ? '创建中...' : '创建并预热' }}</button>
          </form>
        </div>
      </div>

      <div class="panel" style="margin-top: 20px">
        <div class="section-head">
          <h3>秒杀活动列表</h3>
          <button class="btn btn-outline btn-sm" type="button" :disabled="reconciling" @click="reconcileAll">
            {{ reconciling ? '对账中...' : '立即对账（Redis ↔ DB）' }}
          </button>
        </div>
        <div class="table-wrap">
          <table class="tbl">
            <thead>
              <tr><th>编号</th><th>商品</th><th>秒杀价</th><th>剩余 / 总库存</th><th>状态</th><th>活动时间</th><th>重置库存</th></tr>
            </thead>
            <tbody>
              <tr v-if="activitiesLoading"><td colspan="7">加载中...</td></tr>
              <tr v-else-if="activitiesError"><td colspan="7">{{ activitiesError }}</td></tr>
              <tr v-else-if="!activities.length"><td colspan="7">暂无秒杀活动</td></tr>
              <template v-else>
                <tr v-for="a in activities" :key="a.id">
                  <td><span class="lot-no"><small>LOT</small>{{ lotNo(a.id) }}</span></td>
                  <td class="wrap">{{ a.goodsName }} <span style="color: var(--text-3)">#{{ a.goodsId }}</span></td>
                  <td>{{ formatPrice(a.miaoshaPrice) }}</td>
                  <td>{{ Math.max(0, a.stockCount) }} / {{ a.totalStock }}</td>
                  <td><StatusStamp :status="a.status" :sold-out="a.status === 1 && a.stockCount <= 0" /></td>
                  <td class="wrap" style="font-size: 12px; color: var(--text-2)">{{ a.startDate }}<br>~ {{ a.endDate }}</td>
                  <td>
                    <input v-model.number="resetStocks[a.id]" class="inline-input" type="number" min="1" placeholder="库存">
                    <button class="btn btn-danger btn-sm" type="button" @click="resetActivity(a.id)">重置</button>
                  </td>
                </tr>
              </template>
            </tbody>
          </table>
        </div>
        <div class="reconcile-box" :class="{ show: reconcileRows !== null }">
          <template v-if="reconcileRows !== null">
            <div v-if="!reconcileRows.length">暂无秒杀活动</div>
            <div v-for="r in reconcileRows" :key="r.goodsId" class="rec-row">
              <span class="stamp" :class="r.finalConsistent ? 'stamp-paid' : 'stamp-unpaid'">{{ r.finalConsistent ? '一致' : '异常' }}</span>
              <span class="rec-text">{{ reconcileText(r) }}</span>
            </div>
          </template>
        </div>
        <p class="panel-foot-note">
          重置库存会清空该商品的历史订单、库存流水、已购标记与秒杀结果缓存，并把双字段库存（with_hold_quantity / remain_quantity）与 Redis 库存重置为指定值；压测前可先重置为 100。
        </p>
      </div>
    </template>
  </div>
</template>
