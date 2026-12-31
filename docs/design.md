# 秒杀系统核心设计

> 对应代码：`backend/src/main/java/com/miaosha/`、`backend/src/main/resources/lua/`、`sql/schema.sql`

## 1. 设计目标

| 目标 | 手段 | 验证 |
|---|---|---|
| **不超卖** | Redis Lua 原子预减 + DB `stock_count > 0` 乐观扣减 | 200 线程抢 50 库存恰好 50 单；500 用户压测 100 库存恰好 100 单 |
| **不重复下单** | Lua 已购集合 `SISMEMBER/SADD` + DB 唯一索引 `(user_id, goods_id)` | 同一用户 30 线程并发只成功 1 单 |
| **高并发抗压** | 内存售罄标记短路、Redis 承接流量、异步队列削峰、MySQL 只做最终落库 | 500 并发 `do_miaosha` 吞吐 ≈ 1685 req/s（单机） |
| **防刷** | 图形验证码 → 隐藏秒杀地址 → 接口限流（三层） | 错误/复用验证码 1107、伪造 path 1108、超频 1109 |
| **最终一致** | 下单事务 + 失败回补 Redis + 结果轮询 DB 兜底 + 超时取消回补 | 事务失败/超时取消/重复消息场景均有回补逻辑与测试 |
| **可恢复** | 启动预热（SETNX 不覆盖运行态）、Redis key 丢失后从 DB 回填 | `redisStockKeyLost_autoRecovery` 测试 |

## 2. 分层与组件

```
┌──────────────────────────── 接入层 ────────────────────────────┐
│ AuthInterceptor        AccessLimitInterceptor                   │
│  - token → Redis 用户    - 读取方法上 @AccessLimit               │
│  - 30min 滑动续期        - Lua 固定窗口计数（用户/IP + URI）       │
│  - /api/admin/** 校验 role=1                                    │
└───────────────────────────────┬─────────────────────────────────┘
                                ▼
┌──────────────────────────── 业务层 ────────────────────────────┐
│ MiaoshaService（核心）                                           │
│  - 展示：列表/详情缓存 + 实时状态/倒计时/实时库存                     │
│  - getCaptcha / getMiaoshaPath（验证码一次性消费 + 隐藏地址）        │
│  - doMiaosha：内存标记 → Lua 预减 → 写结果=排队中 → LPUSH 队列       │
│  - getMiaoshaResult：Redis 结果 → DB 兜底                        │
│  - processOrder（@Transactional）：DB 扣库存 + 建订单 + 写结果       │
│  - warmUp / resetActivityRuntime / preheatStockFromDb            │
├────────────────────────────────────────────────────────────────┤
│ LocalSoldOutCache（ConcurrentHashMap<Long,Boolean>）             │
│ MiaoshaConsumer（SmartLifecycle，N 线程 BRPOP + 补偿）             │
│ OrderTimeoutTask（@Scheduled 每分钟，超时取消 + 回补）               │
└───────────────────────────────┬─────────────────────────────────┘
                                ▼
┌──────────────────────────── 存储层 ────────────────────────────┐
│ MySQL：user / goods / miaosha_goods / order_info / miaosha_order │
│ Redis：库存 / 已购集合 / 验证码 / path / 结果 / 限流 / token / 缓存 / 队列 │
└────────────────────────────────────────────────────────────────┘
```

## 3. 秒杀链路详解

### 3.1 展示：缓存 + 预热 + 实时字段

- 列表 `miaosha:cache:miaosha-list`、详情 `miaosha:cache:miaosha-detail:{goodsId}` 存 JSON，TTL 60s。
- 缓存里只放**静态信息**（名称、价格、起止时间、总库存）；**状态（未开始/进行中/已结束）、倒计时、实时剩余库存** 在每次请求时由 `refreshLiveFields` 实时计算（进行中活动的库存优先读 Redis `miaosha:stock:{goodsId}`），避免缓存导致状态延迟。
- `StockPreheatRunner`（@Order(2)）在启动时调用 `warmUp()`：
  1. 对每个活动 `SETNX miaosha:stock:{goodsId} = DB stock_count`（**不覆盖**运行中的库存——应用重启安全）；
  2. 写入列表与详情缓存；
  3. 按 DB 与 Redis 库存重建本地售罄标记。
- 管理端新增/更新/重置活动时主动失效展示缓存。

### 3.2 登录会话

- 密码：每用户随机 16 字节盐 + SHA-256（`PasswordUtil`）。
- 登录成功生成随机 token，`SET miaosha:token:{token} = user JSON EX 1800`；`AuthInterceptor` 每次请求读取并 `EXPIRE` 续期（滑动过期）。
- 公开接口（登录/注册/商品/秒杀列表详情/验证码）不拦截；其余 `/api/**` 必须登录；`/api/admin/**` 额外校验 `role=1`。

### 3.3 防刷第一、二层：图形验证码 + 隐藏秒杀地址

流程（`MiaoshaService.getCaptcha` / `getMiaoshaPath`）：

1. `GET /api/miaosha/captcha?goodsId=` → 生成算术题（如 `7 + 8 = ?`）Java2D 渲染 PNG（Base64），答案存 `miaosha:captcha:{captchaId}`，TTL 120s。
2. `POST /api/miaosha/path` {goodsId, captchaId, captchaCode}：
   - 活动未开始/已结束直接拒绝（**未开始不发放地址**）；
   - 读取并**立即删除**验证码 key（无论对错，一次性，防枚举）；
   - 校验通过生成随机 `path`，存 `miaosha:path:{userId}:{goodsId}`，TTL 60s。
3. `POST /api/miaosha/{path}/do_miaosha`：路径必须与 Redis 中该用户该商品的 path 一致，否则 1108。
4. 验证码可通过 `app.miaosha.captcha-enabled=false`（压测模式）关闭。

### 3.4 防刷第三层：接口限流 `@AccessLimit`

- 注解参数：`seconds`、`maxCount`、`needLogin`；拦截器读取后以「用户 ID（未登录按 IP）+ URI」为 key，执行 `lua/rate_limit.lua` 固定窗口计数：

```lua
local current = redis.call('INCR', KEYS[1])
if current == 1 then redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1])) end
if current > tonumber(ARGV[2]) then return 0 end
return 1
```

当前限流配置：

| 接口 | 维度 | 限额 |
|---|---|---|
| `POST /api/auth/register` | IP | 10 次 / 10s |
| `POST /api/auth/login` | IP | 30 次 / 10s |
| `GET /api/miaosha/captcha` | 公开 | 20 次 / 5s |
| `POST /api/miaosha/path` | 用户 | 10 次 / 5s |
| `POST /api/miaosha/{path}/do_miaosha` | 用户 | 10 次 / 5s |
| `GET /api/miaosha/result` | 用户 | 60 次 / 5s（前端 500ms 轮询 = 10 次/5s） |
| `POST /api/order/pay` | 用户 | 10 次 / 5s |

### 3.5 核心：Redis Lua 原子预减库存（`lua/stock_deduct.lua`）

```lua
-- KEYS[1] = miaosha:stock:{goodsId}   KEYS[2] = miaosha:bought:{goodsId}   ARGV[1] = userId
-- 返回：1 成功；0 售罄；2 已购买；-1 库存未预热
if redis.call('EXISTS', KEYS[1]) == 0 then return -1 end
if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then return 2 end
local stock = tonumber(redis.call('GET', KEYS[1]))
if stock == nil or stock <= 0 then return 0 end
redis.call('DECR', KEYS[1])
redis.call('SADD', KEYS[2], ARGV[1])
return 1
```

- 参考项目用 `DECR` 后再查订单判断重复，存在「扣减与标记非原子」的竞态；本脚本把**已购校验 + 库存判断 + 扣减 + 标记已购**放进一个 Lua 原子执行，杜绝一人多单与超卖。
- 返回 `-1` 表示库存 key 不存在（例如 Redis 重启），`doMiaosha` 会调用 `preheatStockFromDb(goodsId)` 从 DB 回填库存并**按 DB 订单重建已购集合**，再重试一次脚本。

### 3.6 内存售罄标记（`LocalSoldOutCache`）

- 参考 `qiurunze123/miaosha` 的 `localOverMap` 思路，用 `ConcurrentHashMap<Long, Boolean>` 记录已售罄商品。
- 售罄（缓存命中且 Redis 库存 key 存在）直接抛 1105，**不访问 Lua**，大幅减少无效 Redis 访问。
- 任何售罄标记的置位都伴随 Redis 库存已为 0；在重置活动、库存回补、启动重建时清理。
- 细节：若标记为售罄但 Redis 库存 key 不存在（Redis 重启场景），不短路而是继续走 Lua `-1` 自愈路径。

### 3.7 异步下单：Redis List 队列 + 消费者 + 事务 + 补偿

**入队（`doMiaosha` 第 5 步）**：

1. 先写结果 `SET miaosha:result:{userId}:{goodsId} = {"status":0}`（TTL 600s）；
2. `LPUSH miaosha:queue` 消息 JSON `{userId, goodsId, miaoshaGoodsId}`；
3. 若写结果/入队抛异常：执行 `stock_restore.lua` 回补 Redis 库存、移除已购标记、删除结果 key，返回 500。

> 先写结果再入队：避免消费者抢先写入「成功」后，被入队方的「排队中」覆盖。

**消费（`MiaoshaConsumer`，`SmartLifecycle`，默认 4 线程）**：

- `BRPOP miaosha:queue 2s`（最长阻塞 2s）→ 反序列化 → `miaoshaService.processOrder(msg)`（独立 Bean，`@Transactional` 生效）。
- `processOrder` 事务内：

```java
MiaoshaOrder exist = 查 (user_id, goods_id);         // 幂等：已有订单 → 写成功结果，返回 DUPLICATE
int updated = UPDATE miaosha_goods SET stock_count = stock_count - 1
              WHERE goods_id = ? AND stock_count > 0; // DB 乐观扣减：防超卖最后防线
if (updated == 0) { // DB 售罄：Redis 库存归零、标记售罄、结果=失败，返回 SOLD_OUT
}
INSERT order_info (status=0 未支付, 成交价=秒杀价);
INSERT miaosha_order (user_id, order_id, goods_id); // 唯一索引兜底，冲突抛 DuplicateKeyException → 事务回滚
SET result = {"status":1,"orderId":...};
```

**消费者补偿矩阵**：

| 场景 | 结果 | 补偿动作 |
|---|---|---|
| `ProcessOutcome.SUCCESS` | 成功结果已写 | 无 |
| `ProcessOutcome.DUPLICATE`（消息重复，DB 已有订单） | 写成功结果（已有 orderId） | 回补 Redis 库存 +1，**保留**已购标记 |
| `ProcessOutcome.SOLD_OUT`（DB 库存不足） | 写失败结果「商品已售罄」 | service 已把 Redis 库存置 0、移除该用户已购标记、标记售罄；不再回补 |
| `DataIntegrityViolationException`（唯一索引冲突，事务回滚） | `markDuplicateSuccess` 修正结果 | 回补 Redis 库存 +1，保留已购标记 |
| 其他异常（事务已回滚） | 写失败结果「系统繁忙，请稍后重试」 | 回补 Redis 库存 +1 + 移除已购标记 + 清理售罄标记 |

回补脚本 `lua/stock_restore.lua`：

```lua
-- KEYS[1] = stock key, KEYS[2] = bought key, ARGV[1] = userId, ARGV[2] = '1' 移除已购 / '0' 保留
if redis.call('EXISTS', KEYS[1]) == 1 then redis.call('INCR', KEYS[1]) end
if ARGV[2] == '1' then redis.call('SREM', KEYS[2], ARGV[1]) end
return 1
```

### 3.8 结果轮询（`GET /api/miaosha/result`）

1. 读 Redis `miaosha:result:{userId}:{goodsId}`：状态 0/1/2 直接返回；
2. key 不存在（过期或被清理）时用 DB 兜底：
   - 查 `miaosha_order` → 有订单则查 `order_info.status`：已取消（2）→ 失败「订单已超时取消」，否则成功（返回 orderId）；
   - 无订单但 `SISMEMBER bought:{goodsId} userId` → 仍在排队中（0）；
   - 否则失败「未参与秒杀或记录已过期」。

前端在 `do_miaosha` 成功后每 500ms 轮询，最长约 12.5s；超时提示用户稍后在订单页查看。

### 3.9 订单超时取消（`OrderTimeoutTask`）

- `@Scheduled(fixedDelay=60s)` 扫描 `order_info` 中 `status=0 AND create_date < now - timeout-minutes`（默认 30 分钟，`ORDER_TIMEOUT_MINUTES` 可配），每次最多 200 条。
- 每条订单：
  1. `UPDATE order_info SET status=2 WHERE id=? AND status=0`（条件更新，并发下仅一次成功）；
  2. `UPDATE miaosha_goods SET stock_count=stock_count+1`（DB 回补）；
  3. 删除 `miaosha_order` 记录（释放唯一索引，允许用户重新抢购）；
  4. `stock_restore.lua` 回补 Redis 库存并移除已购标记；清理售罄标记与结果缓存。
- 已取消订单不可支付（`OrderService.payOrder` 抛 1202）。

### 3.10 Redis 重启自愈

| 丢失的 key | 影响 | 自愈方式 |
|---|---|---|
| `miaosha:stock:{goodsId}` | Lua 返回 -1 | `doMiaosha` 调用 `preheatStockFromDb`：按 DB `stock_count` 回填，并按 `miaosha_order` 重建 `bought` 集合，再重试 Lua |
| `miaosha:bought:{goodsId}` | 防重复标记丢失 | 同上，重建已购集合；DB 唯一索引兜底 |
| `miaosha:cache:*` | 展示缓存失效 | 读时回源 DB 并回写缓存 |
| `miaosha:result:*` | 轮询结果丢失 | `/result` 用 DB 订单兜底 |
| `miaosha:queue` | 队列中未消费消息丢失 | 至多一次语义（见 §6 局限）；`stock_count` 尚未扣减，库存不会泄漏，但对应用户结果可能超时（可重新秒杀） |

## 4. 数据模型

```sql
user(id, username UNIQUE, password, salt, phone, nickname, role[0/1], create_time)
goods(id, goods_name, goods_title, goods_img, goods_detail, goods_price, goods_stock, create_time)
miaosha_goods(id, goods_id UNIQUE, miaosha_price, stock_count /*剩余*/, total_stock, start_date, end_date, create_time)
order_info(id, user_id, goods_id, goods_name, goods_count, goods_price, order_channel, status[0未支付/1已支付/2已取消], create_date, pay_date)
miaosha_order(id, user_id, order_id, goods_id, create_date, UNIQUE(user_id, goods_id))
```

说明：
- `miaosha_goods.one goods_id UNIQUE`：一个商品同一时间只有一个秒杀活动（简化模型，重置接口复用同一活动）。
- `stock_count` 是**剩余库存**：订单创建成功时 -1，超时取消时 +1；`total_stock` 为活动初始库存（用于进度展示）。
- `miaosha_order` 唯一索引 `(user_id, goods_id)` 是防一人多单的数据库兜底。

## 5. 状态机

**秒杀结果（Redis `miaosha:result:{userId}:{goodsId}`，TTL 600s）**

```
（do_miaosha 预减成功）──► 0 排队中 ──► 消费成功 ──► 1 成功(orderId)
                                   └─► 消费失败 ──► 2 失败(reason)
```

**订单状态（`order_info.status`）**

```
0 未支付 ──支付──► 1 已支付（幂等）
   │
   └─超时取消──► 2 已取消（回补 DB/Redis 库存，删除 miaosha_order，释放购买资格）
```

## 6. 已知边界与生产化演进

| 当前实现（单机演示） | 生产化建议 |
|---|---|
| Redis List（BRPOP，至多一次） | RabbitMQ / Kafka + 手动 ack + 重试队列；或本地消息表 + 定时对账（扫描 Redis 已购但 DB 无单的记录补单/退款） |
| 内存售罄标记 `LocalSoldOutCache`（单实例） | 多实例时通过 Redis Pub/Sub 或 MQ 广播售罄事件，仅作为加速手段而非正确性依赖 |
| Redis 单机 + Lua | Redis Sentinel/Cluster（Lua 操作的多个 key 需用 hash tag 保证同槽位，或合并为单 key Hash） |
| 固定窗口限流 | 令牌桶/滑动窗口（Redis + Lua），结合网关层 Nginx 限流、IP 黑名单、风控 |
| 算术图形验证码 | 行为验证码 / 滑块、防 OCR 字体与扭曲 |
| 明文 HTTP + 本地 MySQL 空密码 | HTTPS、独立低权限 DB 账号、密码哈希升级为 bcrypt/argon2、token 刷新与吊销 |
| 单机压测客户端同机运行 | 多台压测机 + JMeter/wrk；延迟数据包含本机客户端竞争，仅作功能与量级参考 |

## 7. 参考项目对照

| 能力 | qiurunze123/miaosha（参考） | 本项目 |
|---|---|---|
| 预减库存 | `redisService.decr(stock)`，先 DECR 再查订单 | Lua 原子：已购校验 + 库存判断 + DECR + SADD |
| 防重复 | `miaosha_order` 唯一索引 + 查订单 | Lua 已购集合（前置快速拒绝）+ DB 唯一索引（兜底） |
| 内存标记 | `HashMap localOverMap`（非线程安全） | `ConcurrentHashMap` + 重置/回补时清理 |
| 异步下单 | RabbitMQ（需安装 Erlang + RabbitMQ） | Redis List LPUSH/BRPOP（零额外中间件），失败回补补偿 |
| 隐藏地址 | 验证码 + MD5 path 存 Redis | 验证码一次性消费 + UUID path，仅活动进行中发放 |
| 限流 | `@AccessLimit` + 拦截器 + Redis 计数 | 同思路，Lua 原子计数 + 支持开关 |
| 结果轮询 | `/result` 返回 0 / -1 / orderId | `{status:0/1/2, orderId, reason}` + DB 兜底 |
| 订单超时 | 定时任务关闭订单 | 定时任务取消 + DB/Redis 库存回补 + 释放购买资格 + 可重新抢购 |
| 管理后台 | 单独 admin 工程 | 内置 `/api/admin/**` + `admin.html`，含活动重置与预热 |
| 前端 | Thymeleaf / 模板 | 原生静态页面（无构建），倒计时/进度/验证码弹窗/轮询 |
