export interface UserVO {
  id: number
  username: string
  nickname?: string
  phone?: string
  role: number
}

export interface LoginVO {
  token: string
  user: UserVO
}

export interface MiaoshaGoodsVO {
  id: number
  goodsId: number
  goodsName: string
  goodsTitle?: string
  goodsImg?: string
  goodsDetail?: string
  goodsPrice: number
  miaoshaPrice: number
  stockCount: number
  totalStock: number
  startDate: string
  endDate: string
  startTime: number
  endTime: number
  /** 0 未开始 / 1 进行中 / 2 已结束 */
  status: number
  remainSeconds: number
}

export interface Goods {
  id: number
  goodsName: string
  goodsTitle?: string
  goodsImg?: string
  goodsDetail?: string
  goodsPrice: number
  goodsStock: number
}

export interface CaptchaVO {
  captchaId: string
  image: string
}

export interface MiaoshaResultVO {
  /** 0 排队中 / 1 成功 / 2 失败 */
  status: number
  orderId?: number
  reason?: string
}

export interface OrderVO {
  orderId: number
  goodsId: number
  goodsName: string
  goodsImg?: string
  goodsPrice: number
  goodsCount: number
  /** 0 未支付 / 1 已支付 / 2 已取消 */
  status: number
  statusDesc: string
  createDate?: string
  payDate?: string
}

export interface ReconcileReportVO {
  activityId: number
  goodsId: number
  goodsName?: string
  totalStock: number
  dbWithHold: number
  dbRemain: number
  redisAvailable: number | null
  redisKeyExists: boolean
  diff: number | null
  consistent: boolean
  stockInvariant: boolean
  holdInvariant: boolean
  payInvariant: boolean
  repaired: boolean
  repairedTo: number | null
  repairBizId: string | null
  finalConsistent: boolean
  message: string
}
