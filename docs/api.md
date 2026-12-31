# 接口文档

Base URL：`http://127.0.0.1:8088`

## 0. 通用约定

### 响应结构

所有接口统一返回 JSON：

```json
{ "code": 0, "message": "成功", "data": {} }
```

- `code = 0` 表示成功；其余为业务错误码（HTTP 状态码统一为 200，以 `code` 区分）。
- 时间字段：`yyyy-MM-dd HH:mm:ss`（`LocalDateTime`）；倒计时相关字段 `startTime` / `endTime` / `remainSeconds` 为时间戳/秒数。

### 鉴权

- 登录/注册成功返回 `token`，后续请求在请求头携带：`Authorization: Bearer {token}`（兼容 `token: {token}` 请求头）。
- token 存 Redis（30 分钟滑动过期）；未登录返回 `code=401`，前端自动跳转登录页。
- 管理端接口（`/api/admin/**`）需要管理员账号（`role=1`），否则返回 `code=403`。

### 错误码表

| code | 含义 |
|---:|---|
| 0 | 成功 |
| 400 | 请求参数错误 |
| 401 | 未登录或登录已过期 |
| 403 | 无权限访问（非管理员访问管理端） |
| 404 | 资源不存在 |
| 500 | 系统繁忙，请稍后再试 |
| 1001 | 用户名已存在 |
| 1002 | 用户名或密码错误 |
| 1101 | 商品不存在 |
| 1102 | 秒杀活动不存在 |
| 1103 | 秒杀还未开始 |
| 1104 | 秒杀已经结束 |
| 1105 | 商品已售罄 |
| 1106 | 每人限购一件，不能重复秒杀 |
| 1107 | 验证码错误或已过期 |
| 1108 | 秒杀地址无效，请重新获取 |
| 1109 | 请求过于频繁，请稍后再试（限流） |
| 1110 | 该商品已存在秒杀活动 |
| 1201 | 订单不存在 |
| 1202 | 订单已取消，无法支付 |
| 1203 | 订单状态异常 |

### 公开接口与登录要求

- 公开（无需 token）：`/api/auth/login`、`/api/auth/register`、`/api/goods/**`、`/api/miaosha/list`、`/api/miaosha/detail/**`、`/api/miaosha/captcha`
- 需要登录：`/api/auth/me`、`/api/auth/logout`、`/api/miaosha/path`、`/api/miaosha/{path}/do_miaosha`、`/api/miaosha/result`、`/api/order/**`、`/api/admin/**`
- 限流（`@AccessLimit`，默认开启）：登录 30 次/10s/IP、注册 10 次/10s/IP、验证码 20 次/5s、path 10 次/5s/用户、do_miaosha 10 次/5s/用户、result 60 次/5s/用户、pay 10 次/5s/用户

---

## 1. 认证 `/api/auth`

### POST `/api/auth/register` 注册（自动登录）

请求：

```json
{ "username": "buyer01", "password": "buyer123", "nickname": "购物达人", "phone": "13800000000" }
```

- `username`：4-20 位字母/数字/下划线；`password`：6-32 位；`nickname`、`phone` 可选。

响应 `data`（`LoginVO`）：

```json
{
  "token": "22801a83d7204b19bdbda06ce628bf6f",
  "user": { "id": 202, "username": "buyer01", "nickname": "购物达人", "role": 0 }
}
```

### POST `/api/auth/login` 登录

请求：`{ "username": "test01", "password": "123456" }` → 响应同上。

### GET `/api/auth/me` 当前用户（需登录）

响应 `data`：`{ "id": 2, "username": "test01", "nickname": "测试用户1", "role": 0 }`

### POST `/api/auth/logout` 退出登录（需登录）

删除当前 token，响应 `data: null`。

---

## 2. 商品 `/api/goods`

### GET `/api/goods/list`

响应 `data`：商品数组

```json
[{ "id": 1, "goodsName": "iPhone 17 Pro 256G", "goodsTitle": "A19 Pro 芯片 · 钛金属边框 · 限时秒杀",
   "goodsImg": "/img/goods-1.svg", "goodsDetail": "...", "goodsPrice": 8999.00, "goodsStock": 100,
   "createTime": "2026-12-31 16:35:11" }]
```

### GET `/api/goods/detail/{id}`

单个商品；不存在返回 1101。

---

## 3. 秒杀 `/api/miaosha`

### GET `/api/miaosha/list`

秒杀活动列表（进行中优先 → 即将开始 → 已结束）。响应 `data`：

```json
[
  {
    "id": 1, "goodsId": 1,
    "goodsName": "iPhone 17 Pro 256G", "goodsTitle": "A19 Pro 芯片 · 钛金属边框 · 限时秒杀",
    "goodsImg": "/img/goods-1.svg", "goodsDetail": "...",
    "goodsPrice": 8999.00, "miaoshaPrice": 4999.00,
    "stockCount": 20, "totalStock": 20,
    "startDate": "2026-12-31 15:40:28", "endDate": "2027-01-01 16:40:28",
    "startTime": 1798702828000, "endTime": 1798792828000,
    "status": 1, "remainSeconds": 86390
  }
]
```

字段说明：
- `status`：`0` 未开始 / `1` 进行中 / `2` 已结束（每次请求实时计算）
- `remainSeconds`：未开始 = 距开始秒数；进行中 = 距结束秒数；已结束 = 0
- `stockCount`：进行中活动返回 Redis 实时剩余库存

### GET `/api/miaosha/detail/{goodsId}`

单个活动详情（结构同上）；活动不存在返回 1102。

### GET `/api/miaosha/captcha?goodsId={goodsId}`

获取图形验证码（公开，20 次/5s）。响应 `data`：

```json
{ "captchaId": "6ebdbfd01deb487a9b57c9199ce66f6e", "image": "data:image/png;base64,iVBORw0KGgo..." }
```

- 图片为算术题（如 `7 + 8 = ?`），答案存 Redis，120s 有效，**一次性**（校验一次即失效）。

### POST `/api/miaosha/path` 获取隐藏秒杀地址（需登录，10 次/5s）

请求：

```json
{ "goodsId": 1, "captchaId": "6ebdbf...", "captchaCode": "15" }
```

- 压测模式（`CAPTCHA_ENABLED=false`）下 `captchaId`/`captchaCode` 可省略。
- 校验活动必须处于进行中（未开始 1103 / 已结束 1104）；验证码错误/过期/复用返回 1107。

响应 `data`：`"d120e85af36e46999d0bad3d3598ab97"`（随机 path，60s 内有效，仅对当前用户 + 当前商品有效）

### POST `/api/miaosha/{path}/do_miaosha` 秒杀下单（需登录，10 次/5s）

请求：`{ "goodsId": 1 }`

响应 `code = 0` 表示**已进入排队**（异步落库），前端应轮询 `/api/miaosha/result`。

常见错误：`1108` path 无效 / `1103` 未开始 / `1104` 已结束 / `1105` 售罄 / `1106` 重复秒杀 / `1109` 限流。

### GET `/api/miaosha/result?goodsId={goodsId}` 秒杀结果（需登录，60 次/5s）

响应 `data`：

```json
{ "status": 1, "orderId": 1 }
{ "status": 0 }                                  // 排队中
{ "status": 2, "reason": "商品已售罄" }            // 失败
```

- `status`：`0` 排队中 / `1` 秒杀成功 / `2` 秒杀失败
- Redis 结果缓存缺失（过期/被清理）时自动查询 DB 订单兜底。

---

## 4. 订单 `/api/order`（需登录）

### GET `/api/order/list`

响应 `data`：

```json
[
  {
    "orderId": 1, "goodsId": 1, "goodsName": "iPhone 17 Pro 256G", "goodsImg": "/img/goods-1.svg",
    "goodsPrice": 4999.00, "goodsCount": 1,
    "status": 0, "statusDesc": "未支付",
    "createDate": "2026-12-31 16:35:30", "payDate": null
  }
]
```

### GET `/api/order/detail/{orderId}`

单个订单（仅本人可见，否则 1201）。

### POST `/api/order/pay` 模拟支付（10 次/5s）

请求：`{ "orderId": 1 }`

- 未支付 → 已支付并返回订单详情；已支付时幂等返回；已取消返回 `1202`。

---

## 5. 管理端 `/api/admin`（需登录 + 管理员 role=1）

### POST `/api/admin/goods` 新增商品

```json
{ "goodsName": "测试商品", "goodsTitle": "卖点", "goodsImg": "/img/goods-1.svg",
  "goodsDetail": "详情", "goodsPrice": 99.90, "goodsStock": 5 }
```

响应 `data`：商品对象（含新 `id`）。

### GET `/api/admin/miaosha/list` 秒杀活动列表

同 `/api/miaosha/list`。

### POST `/api/admin/miaosha` 新增秒杀活动（自动预热）

```json
{ "goodsId": 7, "miaoshaPrice": 9.90, "stockCount": 3,
  "startDate": "2026-12-31 16:41:35", "endDate": "2026-12-31 17:42:35" }
```

- 商品不存在 1101；该商品已有活动 1110；结束时间不晚于开始时间 400。
- 成功后写入 Redis 库存 `stock:{goodsId}=stockCount` 并失效展示缓存。

### PUT `/api/admin/miaosha/{id}` 修改秒杀活动

```json
{ "miaoshaPrice": 8.80, "startDate": "2026-12-31 16:41:35", "endDate": "2026-12-31 18:00:00" }
```

字段均可选（只传需要修改的）；响应为更新后的活动详情。

### POST `/api/admin/miaosha/{id}/reset` 重置活动（压测/演示用）

请求体可省略；可选字段：

```json
{ "stock": 100, "startDate": "2026-12-31 16:00:00", "endDate": "2027-01-01 16:00:00" }
```

- 清空该商品所有 `order_info`、`miaosha_order` 与 `stock_flow` 记录；
- 双字段库存重置：`total_stock = with_hold_quantity = remain_quantity = stock`（未传 stock 时沿用 `total_stock`）；
- 清空 Redis 已购集合、结果 key、path key，并把 Redis 库存重置为指定值，清理售罄标记与展示缓存。

响应 `data`：重置后的活动详情（`stockCount` 为实时库存，`status` 为实时状态）。

### POST `/api/admin/reconcile` 库存对账（Redis ↔ DB）

手动触发一次对账：校验 `Redis miaosha:stock:{goodsId} == DB with_hold_quantity`，以及双字段 / 订单不变量；发现不一致时**以 DB 为准 repair Redis**（库存 key + 已购集合 + 售罄标记）并写入 `REPAIR` 流水留痕。

请求体可省略；可选字段：

```json
{ "goodsId": 1 }
```

响应 `data`（`ReconcileReportVO` 数组）：

```json
[
  {
    "activityId": 1, "goodsId": 1, "goodsName": "iPhone 17 Pro 256G",
    "totalStock": 100, "dbWithHold": 0, "dbRemain": 100,
    "redisAvailable": 0, "redisKeyExists": true, "diff": 0,
    "consistent": true, "stockInvariant": true, "holdInvariant": true, "payInvariant": true,
    "repaired": false, "repairedTo": null, "repairBizId": null,
    "finalConsistent": true, "message": "一致"
  }
]
```

字段说明：
- `diff = redisAvailable - dbWithHold`（`redisKeyExists=false` 时为 `null`）
- `consistent`：对账前是否一致；`repaired / repairedTo / repairBizId`：本次是否执行 repair、写入 Redis 的目标值、REPAIR 流水幂等键
- `finalConsistent`：对账后最终是否一致（repair 后 Redis 已对齐 DB 且不变量成立）
- 定时任务 `ReconcileTask` 每 `app.miaosha.reconcile-interval-ms`（默认 5 分钟）自动执行同样的对账 + repair

---

## 6. curl 全流程示例

```bash
BASE=http://127.0.0.1:8088
# 登录
TOKEN=$(curl -s -X POST $BASE/api/auth/login -H "Content-Type: application/json" \
  -d '{"username":"test01","password":"123456"}' | python -c "import sys,json;print(json.load(sys.stdin)['data']['token'])")
# 取验证码（答案存于 Redis，此处从略；正常使用前端或压测模式）
curl -s "$BASE/api/miaosha/captcha?goodsId=1"
# 用 path 秒杀
curl -s -X POST "$BASE/api/miaosha/{path}/do_miaosha" -H "Content-Type: application/json" \
  -H "Authorization: Bearer $TOKEN" -d '{"goodsId":1}'
# 轮询结果
curl -s "$BASE/api/miaosha/result?goodsId=1" -H "Authorization: Bearer $TOKEN"
```
