# 秒杀系统核心设计

> 对应代码：`backend/src/main/java/com/miaosha/`、`backend/src/main/resources/lua/`、`sql/schema.sql`
>
> 本文档回答五个问题：分层拦截怎么做、库存模型为什么是双字段、MQ 为什么选 Kafka、幂等键怎么设计、对账如何修复不一致；并标注每一处模式参考了哪个 GitHub 项目。

## 1. 设计目标与参考项目

| 目标 | 手段 | 验证 |
| --- | --- | --- |
| **不超卖** | 四段式闸门：本地售罄标记 → Redis Lua 原子预扣 → Kafka 异步削峰 → DB `with_hold_quantity > 0` 条件扣减 | 200 线程抢 50 库存恰好 50 单；500 并发压测 100 库存恰好 100 单 |
| **不重复下单** | Lua 已购集合 `SISMEMBER/SADD` + DB 唯一索引 `(user_id, goods_id)` + `stock_flow` 幂等键 `(biz_type, biz_id)` | 同一用户 30 线程并发只成功 1 单；流水表无重复幂等记录 |
| **高并发抗压** | 本地内存短路、Redis 承接预扣、Kafka 削峰、消费者按速率落库 | 500 并发 `do_miaosha` 吞吐 ≈ 1484 req/s（单机实测） |
| **最终一致** | 双字段库存 + `stock_flow` 流水 + 超时释放预扣 + 对账 repair + REPAIR 流水留痕 | 对账测试：制造 Redis 漂移 / key 缺失后 repair 恢复一致 |
| **数据可追溯** | `stock_flow` 记录每次库存变动的业务单号、动作、变动数量、前后库存 | `concurrent` 测试断言 100 条流水、100 个唯一幂等键 |

### 参考项目对照

| 参考项目 | 本项目借鉴的模式 | 落地位置 |
| --- | --- | --- |
| [JDliu217/SeckillSystem](https://github.com/JDliu217/SeckillSystem) | **四段式库存闸门**（本地售罄标记 → Redis 预扣 → MQ 削峰 → DB 条件扣减）；**双字段库存模型** `with_hold_quantity / remain_quantity`；"宁可少卖、不可超卖" | `MiaoshaService.doMiaosha / processOrder`、`MiaoshaGoodsMapper.reduceHold / reduceRemain`、`sql/schema.sql` |
| [Holylaw7/seckill-engine](https://github.com/Holylaw7/seckill-engine) | **`stock_flow` 幂等流水**（`biz_type + biz_id` 唯一索引）；**对账** `Redis.available == DB.with_hold_quantity` + **repair 留痕**；Redis 丢失可按 MySQL 预热恢复 | `StockFlow`、`ReconcileService`、`ReconcileTask`、`POST /api/admin/reconcile`、`MiaoshaService.preheatStockFromDb` |
| [zhongpengdev/AuroraMall](https://github.com/zhongpengdev/AuroraMall) | 内存售罄标记短路（`ConcurrentHashMap`）；Lua Set 防重 + 扣减；MQ 异步入库 + 消费端防重；条件更新订单状态 + 超时关单回补库存 | `LocalSoldOutCache`、`lua/stock_deduct.lua`、`MiaoshaOrderConsumer`、`OrderTimeoutTask` |
| [anfemglan/seckill](https://github.com/anfemglan/seckill) | 管理员创建活动三步：清历史数据 → 写 DB → 预热 Redis；Redis + Lua 原子秒杀最小闭环 | `AdminService.createMiaosha / resetMiaosha`、`MiaoshaService.warmUp` |
| 早期版本参考：[qiurunze123/miaosha](https://github.com/qiurunze123/miaosha) 等 | 隐藏秒杀地址、图形验证码、`@AccessLimit` 限流、结果轮询 | `MiaoshaService.getCaptcha / getMiaoshaPath`、`AccessLimitInterceptor`、`MiaoshaController.result` |

**相对参考项目的变化**：用 Redis Lua 一次原子完成「已购校验 + 库存判断 + 扣减 + 记录用户」；用 **Kafka**（而非 RocketMQ / RabbitMQ）作为下单队列；双字段模型选择 `with_hold_quantity`（预扣余量）+ `remain_quantity`（实际剩余）的组合；对账以 DB 为准 repair Redis 并以 REPAIR 流水留痕。

## 2. 总体架构与失败分支

```mermaid
flowchart TB
    C["客户端（浏览器 / 压测脚本）"] -->|"HTTP + Bearer token"| A

    subgraph S["Spring Boot :8088"]
        A["AuthInterceptor<br/>token 校验（Redis 会话）"] -->|"未登录 → code 401"| X1["返回失败"]
        A --> B["AccessLimitInterceptor<br/>@AccessLimit + Lua 固定窗口限流"]
        B -->|"超限 → code 1109"| X1
        B --> M0["第一层：LocalSoldOutCache<br/>ConcurrentHashMap 售罄标记（不访问 Redis）"]
        M0 -->|"已售罄 → code 1105"| X1
        M0 --> M1["第二层：Redis Lua 预扣<br/>stock_deduct.lua：SISMEMBER → 判库存 → DECR → SADD"]
        M1 -->|"Lua=0 售罄 / =2 重复 → 1105 / 1106"| X1
        M1 -->|"Lua=-1 key 缺失 → 从 DB with_hold 回填后重试"| M1
        M1 -->|"成功：写 result=排队中"| M2["第三层：Kafka Producer<br/>同步发送 acks=all，key=goodsId:userId"]
        M2 -->|"发送失败 → 回补 Redis 预扣 + 失败结果"| X1
        M2 -->|"200 已受理"| C
        M2 -.->|"miaosha-order-topic（3 分区，key=goodsId:userId）"| M3
        M3["MiaoshaOrderConsumer @KafkaListener<br/>concurrency=3，按分区顺序消费"] --> M4["第四层：DB 事务<br/>① 已有订单? → 幂等返回<br/>② UPDATE ... SET with_hold_quantity=with_hold_quantity-1 WHERE goods_id=? AND with_hold_quantity>0（=0 → 售罄）<br/>③ INSERT stock_flow（uk_biz 幂等）<br/>④ INSERT order_info + miaosha_order"]
        M4 -->|"成功 / 重复 → 写 result=成功+orderId；售罄 → Redis 归零+失败结果"| R1[("Redis 结果缓存")]
        M4 -->|"异常 → ErrorHandler 重试 3 次（500ms）→ 仍失败转 DLT + 写失败结果（Redis 预扣不回补）"| DLT["miaosha-order-dlt-topic"]
        T["OrderTimeoutTask（每分钟）<br/>条件取消 0→2 → with_hold+1 → RELEASE 流水 → 释放资格 → 回补 Redis"] --> DB1
        RC["ReconcileTask（每 5 分钟）/ POST /api/admin/reconcile<br/>Redis == DB with_hold 校验 → repair → REPAIR 流水"] --> DB1
    end

    M4 --> DB1[("MySQL 8.2 :3307<br/>user / goods / miaosha_goods（双字段）<br/>order_info / miaosha_order / stock_flow")]
    M1 --> RD1[("Redis :6379<br/>stock / bought / path / captcha / result / 限流 / 会话 / 缓存")]
    M4 --> RD1
    RC --> RD1
    T --> RD1
```

**每层失败处理一览**

| 层 | 失败场景 | 处理 |
| --- | --- | --- |
| 登录 / 限流 | 未登录、超出窗口 | 返回 401 / 1109，不进入后续链路 |
| 第一层本地标记 | 命中已售罄 | 直接返回 1105，**不访问 Redis** |
| 第二层 Lua 预扣 | 售罄 / 已购买 | 返回 1105 / 1106；售罄同时置本地标记 |
| 第二层 Lua 预扣 | 库存 key 缺失（Redis 重启） | 从 DB `with_hold_quantity` 回填库存并按 DB 订单重建已购集合后重试一次 |
| 第三层 Kafka 生产 | 发送失败（Broker 不可用 / 超时） | **立即回补 Redis 预扣**（消息没进 MQ，可安全回滚）并返回 500 |
| 第四层 DB 事务 | 条件更新 affected=0（DB 侧库存尽） | 视为售罄：Redis 库存归零、标记售罄、写失败结果；**不超卖** |
| 第四层 DB 事务 | 唯一索引冲突（重复投递） | 事务回滚 → 按已有订单纠正成功结果；无订单则写失败结果 |
| 第四层 DB 事务 | 其他异常（DB 短暂不可用） | Kafka ErrorHandler 重试 3 次 → 仍失败转 DLT + 写失败结果；**Redis 预扣不回补（白扣）**，由对账 repair 恢复 |
| 订单支付 | 已取消 / 重复支付 | 条件更新 `WHERE status=0` 保证状态机不被写穿；已取消返回 1202 |
| 超时关单 | 并发重复取消 | `cancelIfUnpaid` 条件更新只成功一次，RELEASE 流水幂等键唯一 |
| 对账 | Redis 与 DB 不一致 / key 缺失 | 以 DB `with_hold_quantity` 为准 repair Redis（库存 + 已购集合 + 售罄标记）并写 REPAIR 流水 |

## 3. 四段式库存闸门（分层拦截）

请求按“成本从低到高”逐级过滤，每一层都比下一层便宜：

### 第一层：本地内存售罄标记（最便宜，不访问 Redis）

- `LocalSoldOutCache`：`ConcurrentHashMap<Long, Boolean>`；命中直接抛 `MIAOSHA_OVER`（1105），**不访问 Redis**（`MiaoshaService.doMiaosha` 第 3 步）。
- 置位时机：Redis Lua 返回售罄、DB 条件扣减返回 0、启动预热时 DB/Redis 库存为 0；清除时机：预热/重置/回补/对账 repair。
- Redis 重启导致 key 缺失时，非售罄商品走 Lua `-1` 自愈路径；售罄商品的本地标记会在下一次对账 repair / 管理员重置 / 应用启动预热时按 DB 校准。

### 第二层：Redis Lua 原子预扣（`lua/stock_deduct.lua`）

```lua
-- KEYS[1] = miaosha:stock:{goodsId}   KEYS[2] = miaosha:bought:{goodsId}   ARGV[1] = userId
-- 返回：1 扣减成功；0 售罄；2 已购买过；-1 库存未预热（key 缺失）
if redis.call('EXISTS', KEYS[1]) == 0 then return -1 end
if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then return 2 end
local stock = tonumber(redis.call('GET', KEYS[1]))
if stock == nil or stock <= 0 then return 0 end
redis.call('DECR', KEYS[1])
redis.call('SADD', KEYS[2], ARGV[1])
return 1
```

- **检查库存、检查用户是否已抢、扣减、记录用户** 四件事在 Redis 服务端单脚本原子执行，脚本外不做任何“先 GET 再判断”。
- 一次预扣成功即生成 `holdBizId`（预扣业务单号），随消息投递，作为 `stock_flow` 的 HOLD 幂等键。

### 第三层：Kafka 异步削峰（`MiaoshaOrderProducer`）

- 预扣成功 → 写 `result = 排队中` → 同步发送一条 Kafka 消息（`KafkaTemplate.send(...).get(5s)`，`acks=all`）→ 收到 Broker 确认后立即返回“已受理”（code 0）；请求线程释放。
- 发送失败 → 立即回补 Redis 预扣（INCR 库存 + SREM 已购）、删除结果 key，返回 500。
- 数据库写入压力从“瞬时并发”变成“消费者消费速率”（3 个分区 × 并发 3）。

### 第四层：DB 条件扣减（`MiaoshaService.processOrder`，`@Transactional`）

```sql
UPDATE miaosha_goods SET with_hold_quantity = with_hold_quantity - 1
WHERE goods_id = #{goodsId} AND with_hold_quantity > 0
```

- 影响行数为 0 视为未抢到（返回 `SOLD_OUT`），**不是异常**；
- 随后写 `stock_flow`（唯一幂等键）、`order_info`、`miaosha_order`（唯一索引兜底），同一事务提交；
- **不使用 `SELECT ... FOR UPDATE` 作为主路径**；消费端不在应用层做“先查库存 → 判断 → 扣减”，只依赖条件 UPDATE 原子语义。

## 4. 库存模型：双字段（对应 JDliu217/SeckillSystem）

`miaosha_goods` 使用两个库存字段，职责分离：

| 字段 | 含义 | 谁维护 | 变动时机 |
| --- | --- | --- | --- |
| `total_stock` | 活动总库存 | 管理员创建/重置 | 与订单数量共同构成不变量 |
| `with_hold_quantity` | **预扣库存余量**（预扣口径） | Redis 预扣 + DB 条件更新 | 下单预扣 `-1`；超时取消 / 释放 `+1`；DB 条件更新 `WHERE with_hold_quantity > 0` 就在这里 |
| `remain_quantity` | **实际剩余库存**（成交口径） | DB 条件更新 | 支付成交 `-1`；已支付订单取消/退款回写 `+1`（预留能力） |

**不变量**（对账逐项校验）：

```text
0 <= with_hold_quantity <= remain_quantity <= total_stock
total_stock - with_hold_quantity == COUNT(miaosha_order)          -- 预扣 = 当前有效秒杀订单数
total_stock - remain_quantity    == COUNT(order_info WHERE status = 1 已支付)   -- 成交 = 已支付订单数
```

**状态流转示例**（总库存 5）：

| 动作 | total | with_hold | remain | 流水 |
| --- | ---: | ---: | ---: | --- |
| 创建/重置 | 5 | 5 | 5 | （清空历史流水） |
| 用户 A 秒杀成功（Kafka 消费落库） | 5 | 4 | 5 | `HOLD`：before 5 → after 4 |
| 用户 A 支付 | 5 | 4 | 4 | `PAY`：remain 5 → 4 |
| 用户 B 秒杀未支付，超时取消 | 5 | 4（-1 后再 +1） | 4 | `HOLD`（B）→ `RELEASE`：with_hold 3 → 4 |
| 白扣：Redis 预扣成功但 DB 扣减失败（重试耗尽） | 5 | 4 | 4 | 无 `HOLD` 流水（事务回滚）；对账发现 Redis=3 < DB=4 → `REPAIR` 修复 Redis 为 4 |

**为什么是双字段而不是单字段**：单字段下“已抢到但未支付”与“已成交”混在一起，支付/取消会反复改动同一个热点行，也无法区分“预扣口径”和“成交口径”的不变量；双字段让预扣只减 `with_hold_quantity`、成交只减 `remain_quantity`，超时取消只回补 `with_hold_quantity`，语义清晰且都能被对账校验。**宁可少卖，不可超卖**：Redis 预扣成功而 DB 扣减失败的名额按白扣处理，由对账修复。

> 备选方案：分桶库存（如 N=8 行，扣减时随机选择非空桶条件更新，把行锁争用分散到多行；对应 Holylaw7/seckill-engine 的 `inventory_bucket`）。本项目选择了双字段方案，改动更小且与本表结构契合。

## 5. MQ 选型：Kafka（KRaft 单节点）

**选型理由**

1. **JVM 内运行，无额外运行时依赖**：Kafka 3.8.1 KRaft 模式单进程即可（broker + controller 合一），不依赖 ZooKeeper、Erlang（RabbitMQ）或额外的 NameServer（RocketMQ）；本机无 Docker，Kafka 只需一个 Java 进程（`-Xmx512m`）。
2. **持久化 + 重放 + 消费组位点**：消息落盘，消费者可按位点重放；at-least-once 语义天然配合“幂等消费 + 流水唯一键”。
3. **分区并行 + 同 key 有序**：`miaosha-order-topic` 3 分区、消费并发 3；消息 key = `goodsId:userId`，同一用户的消息进入同一分区按序处理，降低重复并发概率。
4. **Spring 生态成熟**：`spring-kafka` 的 `@KafkaListener`、手动错误处理（重试 + DLT）开箱即用。

**可靠性配置**

| 环节 | 配置 | 说明 |
| --- | --- | --- |
| 生产 | `acks=all`、`enable.idempotence=true`、`retries=3`、`max.block.ms=5000`、`delivery.timeout.ms=10000` | Broker 全部同步副本确认后才算发送成功；同步 `get(5s)` 失败即回补 Redis 并返回 500 |
| 消费 | `group-id=miaosha-order-consumer`、`auto-offset-reset=earliest`、`enable-auto-commit=false`、`ack-mode=record`、`max-poll-records=50` | 单条消息处理成功（或错误处理器恢复）后提交位点 |
| 错误处理 | `DefaultErrorHandler(FixedBackOff(500ms, 3))` + `DeadLetterPublishingRecoverer` → `miaosha-order-dlt-topic` | 本地重试 3 次；仍失败转死信并用 `setResultFail` 写失败结果；`commitRecovered=true` 避免无限重投 |
| 主题创建 | `KafkaAdmin` + `NewTopic` Bean（`order-topic` 3 分区，`order-dlt-topic` 1 分区），`auto.create.topics.enable=false` | 应用启动自动创建；测试 profile 使用独立 topic / group 隔离 |

**为什么不用 Redis List 了**：旧版用 `LPUSH` + `BRPOP` 当队列，属于“至多一次”语义且无 ack / 重试 / 死信，消费中途宕机会丢消息。现在 Redis 只负责预扣、防重、限流、缓存；消息可靠性交给 Kafka。

## 6. 幂等与流水：`stock_flow`

**表结构**（`sql/schema.sql`）：

```text
stock_flow(id, biz_type, biz_id, activity_id, goods_id, user_id, order_id, action,
           quantity, before_hold, after_hold, before_remain, after_remain, remark, create_time)
UNIQUE KEY uk_biz (biz_type, biz_id)      -- 业务幂等键，重复消息只生效一次
KEY idx_goods_time (goods_id, create_time)
```

**幂等键设计**

| biz_type | biz_id | action | 业务含义 | 变动 |
| --- | --- | --- | --- | --- |
| `HOLD` | 预扣业务单号 `holdBizId`（`doMiaosha` 预扣成功时生成并随消息投递，重投保持不变） | `DEDUCT` | 秒杀预扣 | `with_hold_quantity -1` |
| `RELEASE` | 订单 ID | `RELEASE` | 超时取消释放预扣 | `with_hold_quantity +1` |
| `PAY` | 订单 ID | `PAY` | 支付成交 | `remain_quantity -1` |
| `REPAIR` | `R` + 唯一编号 | `REPAIR` | 对账修复 Redis | Redis 库存对齐 DB `with_hold_quantity`（before/after 字段记录修复前后 Redis 值） |

> 为什么 HOLD 用「预扣单号」而不是「活动ID:商品ID:用户ID」：同一用户可以"超时取消 → 再次抢购"，两次预扣是不同的业务动作，若复用同一幂等键第二次 HOLD 会撞唯一索引；预扣单号在每次预扣成功时生成、随消息重投保持不变，既保证重复消息只生效一次，又允许取消后重新抢购。`activity_id / goods_id / user_id` 仍完整落库可查。
> 注：`miaosha_order` 的 `UNIQUE(user_id, goods_id)` 仍是"一人一单"的最终防线（超时取消时删除记录以释放资格）。

**消费幂等（`MiaoshaOrderConsumer.onOrderMessage`）**

1. 事务内先查 `miaosha_order`：已有订单 → 返回 `DUPLICATE`，写成功结果，不再扣库存、不再写流水；
2. 并发/重投导致 `stock_flow.uk_biz` 或 `miaosha_order.uk_user_goods` 冲突 → 捕获 `DataIntegrityViolationException`（事务已回滚）→ 查已有订单：有则纠正为成功结果，无则写失败结果；
3. 同一 Kafka 分区内消息按 key 有序，同一用户消息串行处理。

**订单状态机**（全部条件更新推进，不“先查后改”）

```text
order_info.status：0 待支付 ── payIfUnpaid（WHERE status = 0）──► 1 已支付
                         └── cancelIfUnpaid（WHERE status = 0）──► 2 已取消（超时）
```

## 7. 对账与 repair（对应 Holylaw7/seckill-engine）

**校验项**（`ReconcileService.reconcileOne`，逐个活动）：

1. `Redis miaosha:stock:{goodsId} == DB with_hold_quantity`（差异 `diff = redis - dbWithHold`，key 缺失记为 `redisKeyExists=false`）；
2. 库存不变量：`0 <= with_hold_quantity <= remain_quantity <= total_stock`；
3. 预扣不变量：`total_stock - with_hold_quantity == COUNT(miaosha_order)`；
4. 成交不变量：`total_stock - remain_quantity == COUNT(已支付订单)`。

**Repair 策略**：发现 Redis 与 DB 不一致（或 key 缺失）时，**以 DB `with_hold_quantity` 为准**：

1. `SET miaosha:stock:{goodsId} = max(0, with_hold_quantity)`；
2. 删除并按 `miaosha_order` 重建 `miaosha:bought:{goodsId}` 已购集合；
3. 按目标值设置 / 清除本地售罄标记；
4. 写入一条 `stock_flow`（`biz_type=REPAIR`，`before_hold`=修复前 Redis 值或 -1，`after_hold`=修复后值，remark 说明）留痕。

**触发方式**

- 定时任务：`ReconcileTask` 每 `app.miaosha.reconcile-interval-ms`（默认 300000ms = 5 分钟）对全部活动对账并 repair；
- 手动入口：`POST /api/admin/reconcile`（管理员鉴权），请求体可传 `{ "goodsId": 1 }` 指定商品，省略则全部；返回每个活动的差异报告（`ReconcileReportVO`）；
- 压测脚本 `scripts/stress-test.js` 第 6 步自动调用一次对账并断言 `finalConsistent=true`。

**边界与取舍**

- 对账修复与在途消息存在竞争：人工/定时对账建议在流量低谷执行；即使发生竞争，DB 条件更新 `with_hold_quantity > 0` 仍是最终防线（不会超卖），下一轮对账会再次收敛。
- 白扣（Redis 预扣成功但 DB 未扣减）：`diff < 0`，repair 会把 Redis 库存调回 DB 值，使白扣名额重新可售并留下 REPAIR 流水。

## 8. 防刷与请求削减

| 措施 | 实现 |
| --- | --- |
| 图形验证码 | 算术题 PNG，答案一次性消费（120s TTL）；压测模式 `CAPTCHA_ENABLED=false` 可关闭 |
| 隐藏秒杀地址 | 验证码通过且活动进行中才发放随机 `path`（60s TTL，绑定 userId+goodsId） |
| 接口限流 | `@AccessLimit` + 拦截器 + `lua/rate_limit.lua` 固定窗口（用户/IP + URI） |
| 重复秒杀拦截 | Lua `SISMEMBER` 已购集合 + `bizId` 与 `miaosha_order` 唯一索引 |
| 结果轮询 | 秒杀接口返回“已受理”，前端每 500ms 轮询 `/result`；结果 key 缺失时以 DB 订单兜底 |

## 9. 数据模型

```text
user(id, username UNIQUE, password, salt, phone, nickname, role[0/1], create_time)
goods(id, goods_name, goods_title, goods_img, goods_detail, goods_price, goods_stock, create_time)
miaosha_goods(id, goods_id UNIQUE, miaosha_price, total_stock, with_hold_quantity, remain_quantity, start_date, end_date, create_time)
order_info(id, user_id, goods_id, goods_name, goods_count, goods_price, order_channel, status[0/1/2], create_date, pay_date)
miaosha_order(id, user_id, order_id, goods_id, create_date, UNIQUE(user_id, goods_id))
stock_flow(id, biz_type, biz_id, activity_id, goods_id, user_id, order_id, action, quantity,
           before_hold, after_hold, before_remain, after_remain, remark, create_time, UNIQUE(biz_type, biz_id))
```

`miaosha_goods.goods_id` 唯一：一个商品同一时间只有一个秒杀活动；库存展示 `MiaoshaGoodsVO.stockCount` 运行时取 Redis 实时库存（`lot`/`detail` 接口），无需暴露双字段细节。

## 10. 验证结果

| 验证 | 结果 |
| --- | --- |
| JUnit 集成测试（7 个） | 7/7 通过：完整 HTTP 流程、200 线程抢 50 库存、同用户 30 线程并发、超时取消回补、Redis key 丢失自愈、对账差异报告与 repair、接口限流 |
| 并发压测 300 用户 / 100 库存 | 100 成功 + 200 售罄；100 唯一订单；对账一致（`Redis=0，DB with_hold=0，DB remain=100，diff=0`） |
| 并发压测 500 用户 / 100 库存 | 100 成功 + 400 售罄；`do_miaosha` 1483.8 req/s，avg 94.0ms / p95 152.4ms / p99 157.3ms；异步落库 248ms；对账一致 |
| 压测后 SQL 核对 | `stock_flow` 中 `HOLD/DEDUCT` 100 条、`COUNT(DISTINCT biz_id)=100`、每条 `after_hold - before_hold = -1`；`with_hold_quantity=0`、`remain_quantity=100`；Redis `stock:1=0`、`bought:1=100` |

## 11. 容易出错的点（自查）

| 提示词要求 | 本项目 |
| --- | --- |
| 不在 Lua 外做“先 GET 再判断” | ✅ 全部判断在 `stock_deduct.lua` 内原子执行 |
| 消费端不做非原子“查→判→扣” | ✅ 仅依赖 `UPDATE ... WHERE with_hold_quantity > 0` 条件语句；重复检查在事务前仅作幂等短路 |
| 预扣成功但 DB 扣减失败不能静默丢失 | ✅ 处理：重试 3 次 → DLT + 失败结果；Redis 名额不回补（白扣），由 `ReconcileTask` / `POST /api/admin/reconcile` 以 DB 为准 repair 并写 REPAIR 流水 |
| 不用 `SELECT ... FOR UPDATE` 作为主路径 | ✅ 全项目无 `FOR UPDATE` |

## 12. 生产化演进

| 当前实现（单机演示） | 生产化建议 |
| --- | --- |
| Kafka 单节点 KRaft（RF=1） | 3+ Broker、`replication.factor=3`、`min.insync.replicas=2`、跨可用区 |
| 对账定时 5 分钟 + 手动接口 | 独立对账服务 + 告警；按活动空闲窗口修复；差异超阈值自动熔断活动 |
| 内存售罄标记（单实例） | 多实例通过广播失效，仅作加速不承载正确性 |
| Redis 单机 + Lua | Redis Sentinel / Cluster（Lua 多 key 用 hash tag 同槽位） |
| 固定窗口限流 | 令牌桶 / 滑动窗口 + 网关层限流 + IP 黑名单 + 行为验证码 |
| 单机压测（客户端同机） | 多台压测机 + JMeter/wrk 分级压测 |
| HTTP + 本地 MySQL 空密码 | HTTPS、低权限 DB 账号、bcrypt/argon2、token 刷新与吊销 |

## 13. 参考链接

- [JDliu217/SeckillSystem](https://github.com/JDliu217/SeckillSystem) — 四段式库存闸门、双字段库存模型
- [Holylaw7/seckill-engine](https://github.com/Holylaw7/seckill-engine) — 分桶库存、RocketMQ 事务消息、stock_flow 幂等流水、对账与 REPAIR 流水
- [zhongpengdev/AuroraMall](https://github.com/zhongpengdev/AuroraMall) — 多级缓存、Lua 防重、RabbitMQ 手动 ACK、延时关单
- [anfemglan/seckill](https://github.com/anfemglan/seckill) — Spring Boot 3.5 + Redis Lua 最小闭环
- [qiurunze123/miaosha](https://github.com/qiurunze123/miaosha)、[qqxx6661/miaosha](https://github.com/qqxx6661/miaosha)、[Grootzz/seckill](https://github.com/Grootzz/seckill) — 隐藏地址、验证码、限流、轮询等早期参考
- 许令波《秒杀系统架构优化思路》 — 分层过滤、缓存预热、异步化、限流防刷
