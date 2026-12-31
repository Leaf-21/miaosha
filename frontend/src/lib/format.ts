/** 秒 -> "HH:MM:SS" 或 "X天 HH:MM:SS" */
export function formatCountdown(totalSeconds: number): string {
  let s = Math.max(0, Math.floor(totalSeconds))
  const days = Math.floor(s / 86400)
  s %= 86400
  const h = Math.floor(s / 3600)
  const m = Math.floor((s % 3600) / 60)
  const sec = s % 60
  const pad = (n: number) => String(n).padStart(2, '0')
  const hms = pad(h) + ':' + pad(m) + ':' + pad(sec)
  return days > 0 ? days + '天 ' + hms : hms
}

/** "¥899.00" 形式：原价、划线价、省额 */
export function formatPrice(v: number | null | undefined): string {
  if (v === null || v === undefined) return '-'
  return '¥' + Number(v).toFixed(2)
}

/** 拍品价（数字部分，千分位、最多两位小数，配合 Bebas Neue 展示） */
export function priceNum(v: number | null | undefined): string {
  if (v === null || v === undefined) return '-'
  return Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 2 })
}

export interface StatusInfo {
  text: string
  stamp: string
}

/** 活动状态：stamp 为状态章样式（进行中 / 即将开始 / 已结束） */
export function statusInfo(status: number): StatusInfo {
  if (status === 1) return { text: '进行中', stamp: 'stamp-live' }
  if (status === 0) return { text: '即将开始', stamp: 'stamp-upcoming' }
  return { text: '已结束', stamp: 'stamp-ended' }
}

/** 拍品编号：至少两位（LOT 01） */
export function lotNo(id: number): string {
  return String(id).padStart(2, '0')
}

export function escapeHtml(str: unknown): string {
  if (str === null || str === undefined) return ''
  return String(str)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}
