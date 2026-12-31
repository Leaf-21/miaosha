<div align="center">

# ⚡ 秒杀系统 · miaosha

**一个可运行、可压测、可验证的 Java 高并发秒杀系统**

四段式库存闸门 · Redis Lua 原子预扣 · Kafka 异步削峰 · 双字段库存 · stock_flow 幂等流水 · 对账 repair

![Java](https://img.shields.io/badge/Java-21-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.13-6DB33F)
![MyBatis-Plus](https://img.shields.io/badge/MyBatis--Plus-3.5.9-2F6FEB)
![MySQL](https://img.shields.io/badge/MySQL-8.2-4479A1)
![Redis](https://img.shields.io/badge/Redis-5.0.14-DC382D)
![Kafka](https://img.shields.io/badge/Kafka-3.8.1%20KRaft-231F20)
![Vue](https://img.shields.io/badge/Vue-3.5%20%2B%20Vite%20%2B%20TS-42B883)
![Tests](https://img.shields.io/badge/tests-7%2F7%20passed-brightgreen)
![Stress](https://img.shields.io/badge/stress-500%20users%20PASS-brightgreen)

</div>

---

## 界面预览

> 视觉方向「LOT · 限时拍卖」白底版：白底墨字 + 竞价红 + 落槌金。商品是带 `LOT` 编号的拍品卡，倒计时做成计时牌，订单是成交凭单，秒杀成功盖一枚「成交」印章。

| 秒杀场次 | 拍品详情 |
| :---: | :---: |
| [![秒杀场次](docs/screenshots/home.png)](docs/screenshots/home.png) | [![拍品详情](docs/screenshots/detail.png)](docs/screenshots/detail.png) |
| **秒杀成功 · 成交印章** | **我的订单 · 成交凭单** |
| [![成交印章](docs/screenshots/seal.png)](docs/screenshots/seal.png) | [![订单凭单](docs/screenshots/order.png)](docs/screenshots/order.png) |
| **管理后台** | **登录 / 注册** |
| [![管理后台](docs/screenshots/admin.png)](docs/screenshots/admin.png) | [![登录页](docs/screenshots/login.png)](docs/screenshots/login.png) |

---

## 目录

- [功能特性](#功能特性)
- [系统架构](#系统架构)
- [快速开始](#快速开始)
- [测试与压测](#测试与压测)
- [项目结构](#项目结构)
- [核心设计](#核心设计)
- [配置说明](#配置说明)
- [已知边界](#已知边界)
- [设计参考](#设计参考)

---

## 功能特性

| 模块 | 能做什么 |
| --- | --- |
| **四段式库存闸门** | ① 本地内存售罄标记（不访问 Redis）→ ② Redis Lua 原子预扣（防重 + 扣减 + 记录用户）→ ③ Kafka 异步削峰（预扣成功即返回「已受理」）→ ④ 消费者 DB 条件扣减（`with_hold_quantity > 0`） |
| **双字段库存** | `with_hold_quantity`（预扣余量，下单 -1 / 超时取消 +1）与 `remain_quantity`（实际剩余，支付成交 -1）分离；恒有 `0 <= with_hold <= remain <= total` |
| **幂等与流水** | `stock_flow` 库存流水记录每次变动的业务单号、动作、变动数量与前后库存；`UNIQUE(biz_type, biz_id)` 业务幂等键，重复消息只生效一次 |
| **对账与 repair** | 定时（默认 5 分钟）+ 手动 `POST /api/admin/reconcile`：校验 `Redis == DB with_hold_quantity` 与双字段 / 订单不变量，不一致时以 DB 为准修复 Redis 并写 `REPAIR` 流水 |
| **可靠消息** | Kafka 生产者 `acks=all` + 幂等；消费者按分区顺序处理，失败重试 3 次后转死信 `miaosha-order-dlt-topic` 并写失败结果 |
| **防刷** | 图形验证码（一次性）、隐藏秒杀地址（仅进行中发放、60s 有效）、`@AccessLimit` 限流（用户 / IP 维度）、结果轮询（不阻塞等 DB） |
| **订单** | 状态机条件更新（待支付 → 已支付 / 已取消）；未支付 30 分钟超时自动取消、释放预扣库存与购买资格 |
| **管理后台** | 新增商品、创建 / 修改秒杀活动（自动预热）、重置活动库存与流水、立即对账（页面按钮） |
| **开箱即用** | 空库自动灌演示数据：6 个商品、6 个秒杀活动（进行中 / 即将开始 / 已结束）、管理员 + 100 个测试用户 |

**技术栈**

- **后端**：JDK 21 · Spring Boot 3.5.13 · MyBatis-Plus 3.5.9 · MySQL 8.2 · Redis 5.0.14（Lettuce）· **Kafka 3.8.1（KRaft 单节点）** · Maven Wrapper 3.9.14
- **前端**：**Vue 3.5 + Vite 6 + TypeScript + Pinia + Vue Router（history 模式）**，源码在 `frontend/`，构建产物输出到 Spring Boot 静态资源目录；组件化：`LotCard`、`CountdownClock`、`StatusStamp`、`StockTicks`、`BaseModal`、`EmptyState` 等；数字字体 Bebas Neue（SIL OFL，自托管）
- **压测**：Node.js 零依赖脚本（原生 `fetch`）；测试：JUnit 5 + Spring Boot Test

---

## 系统架构

```mermaid
flowchart LR
    U["浏览器 / 压测脚本"] -->|"HTTP JSON + Bearer token"| A

    subgraph G["Spring Boot :8088"]
        A["AuthInterceptor + AccessLimitInterceptor<br/>登录校验 · Lua 限流"] --> L1["第一层<br/>本地售罄标记 ConcurrentHashMap"]
        L1 --> L2["第二层<br/>Redis Lua 原子预扣<br/>SISMEMBER → 判库存 → DECR → SADD"]
        L2 -->|"预扣成功，写 result=排队中"| L3["第三层<br/>Kafka Producer（acks=all）"]
        L3 -->|"消费组 3 并发"| L4["第四层<br/>DB 事务：条件扣减 with_hold_quantity-1<br/>+ stock_flow 幂等流水 + 订单"]
        T["OrderTimeoutTask<br/>超时取消：with_hold+1 + RELEASE 流水"] --> DB
        R["ReconcileTask / POST /api/admin/reconcile<br/>对账 → repair → REPAIR 流水"] --> DB
    end

    L2 --> E[("Redis :6379<br/>stock / bought / path / captcha / result / 缓存")]
    L3 -.->|"miaosha-order-topic（3 分区）"| L4
    L4 --> DB[("MySQL :3307<br/>miaosha_goods（双字段）/ order_info / miaosha_order / stock_flow")]
    L4 --> E
    T --> E
    R --> E
```

**秒杀成功路径（简化时序）**

```mermaid
sequenceDiagram
    autonumber
    participant 前端
    participant 后端
    participant Redis
    participant Kafka
    participant 消费者
    participant MySQL

    前端->>后端: GET /api/miaosha/captcha
    后端->>Redis: SET 验证码答案（120s）
    前端->>后端: POST /api/miaosha/path（验证码答案）
    后端->>Redis: 一次性校验 → SET 隐藏 path（60s）
    前端->>后端: POST /api/miaosha/{path}/do_miaosha
    后端->>后端: 本地售罄标记（命中直接 1105，不访问 Redis）
    后端->>Redis: EVAL stock_deduct.lua（已购校验 + 库存判断 + DECR + SADD）
    Redis-->>后端: 1 扣减成功
    后端->>Redis: SET result=0 排队中
    后端->>Kafka: send(miaosha-order-topic, key=goodsId:userId, acks=all)
    Kafka-->>后端: 写入确认（offset）
    后端-->>前端: 200 已受理（排队中）
    Kafka->>消费者: 投递消息（at-least-once）
    消费者->>MySQL: 事务：with_hold_quantity-1（>0）+ stock_flow(HOLD) + order_info + miaosha_order
    消费者->>Redis: SET result=1 + orderId
    loop 每 500ms 轮询
        前端->>后端: GET /api/miaosha/result
        后端->>Redis: GET result
        后端-->>前端: status=1 秒杀成功 + orderId
    end
    前端->>后端: POST /api/order/pay
    后端->>MySQL: 条件更新 status 0→1 + remain_quantity-1 + stock_flow(PAY)
```

---

## 快速开始

### 环境要求

| 依赖 | 要求 |
| --- | --- |
| 操作系统 | Windows + Git Bash（脚本为 bash） |
| JDK | 21（已配置 `JAVA_HOME`） |
| MySQL | 8.2（默认读取 `D:/mysql-8.2.0-winx64`，可用环境变量 `MYSQL_BASEDIR` 覆盖） |
| Kafka | 3.8.1：由 `setup-infra.sh` 自动下载到 `.local/kafka`（约 121MB，华为云镜像优先），无需手工安装 |
| Node.js | 18+（压测脚本与前端构建需要；仅运行已构建版本不需要） |

> 首次构建会自动从 Maven 中央仓库下载依赖。8080 端口常被其它程序占用，本项目后端默认使用 **8088**。

### 三步启动

```bash
# 1. 启动本地基础设施（只监听 127.0.0.1，数据全部放在 .local/ 下）
bash scripts/setup-infra.sh

# 2. 启动后端（首次会编译并下载依赖；启动时自动创建 Kafka topic）
bash scripts/start-backend.sh

# 3. 打开浏览器
#    http://127.0.0.1:8088
```

`setup-infra.sh` 做了四件事，不会改动你本机已有的 MySQL 数据：

1. 下载 Redis 5.0.14 便携版到 `.local/redis`（端口 6379）
2. 在 `.local/mysql-data` 初始化**项目专用** MySQL 实例（端口 3307，root 空密码）
3. 下载并启动 Kafka 3.8.1 KRaft 单节点（端口 9092，数据目录 `.local/kafka-data`）
4. 创建数据库 `miaosha` / `miaosha_test` 并导入 `sql/schema.sql`（6 张表）

### 演示账号

| 账号 | 密码 | 说明 |
| --- | --- | --- |
| `test01` ~ `test100` | `123456` | 普通用户（压测也用它们） |
| `admin` | `admin123` | 管理员，登录后顶部出现「管理后台」 |

也可以直接在登录页注册新账号。

### 体验路径

登录 → 点 iPhone 17 Pro 的「立即抢购」→「立即秒杀」→ 输入图片中的算术题答案（如 `7 + 8 = ?` 填 `15`）→ 秒杀成功弹窗 → 去支付 → 订单页「去支付」→ 状态变为「已支付」。
管理员登录后，在「管理后台」底部可点「立即对账（Redis ↔ DB）」查看差异报告。

### 前端开发（Vue 3 + Vite + TypeScript）

前端源码位于 `frontend/`，构建产物已输出并提交在 `backend/src/main/resources/static/`（`index.html` + `assets/` + `img/` + `fonts/`），因此**直接启动后端即可运行，无需 Node**。修改前端时：

```bash
cd frontend
npm install
npm run dev          # 开发模式：http://127.0.0.1:5173（/api 代理到 127.0.0.1:8088，需后端已启动）
npm run type-check   # vue-tsc 类型检查
npm run build        # 构建并输出到 backend/src/main/resources/static/（清空并重写该目录）
```

前端路由（history 模式）：`/` 秒杀场次、`/login`、`/detail/:goodsId`、`/order`、`/admin`；后端 `SpaForwardController` 将这些路径刷新回退到 `index.html`。目录结构：

```text
frontend/
├── package.json  vite.config.ts  tsconfig.json  index.html
├── public/                    # img/（商品图版）、fonts/（Bebas Neue + OFL）、favicon.svg
└── src/
    ├── main.ts  App.vue  router/  stores/（auth、toast）
    ├── lib/                   # api.ts（fetch 封装 + 401 跳转）、types.ts、format.ts、useNow.ts
    ├── styles/main.css        # 「LOT · 限时拍卖」白底视觉系统
    ├── components/            # AppHeader、LotCard、CountdownClock、StatusStamp、StockTicks、BaseModal、EmptyState、ToastHost
    └── views/                 # HomeView、DetailView、LoginView、OrderView、AdminView
```

### 停止服务

```bash
bash scripts/stop-backend.sh   # 停止监听 8088 的后端（按端口定位，不影响其他 Java 程序）
bash scripts/stop-infra.sh     # 停止项目专用 Kafka(9092)、MySQL(3307)、Redis(6379)
```

> 也可以打包后直接运行：`cd backend && cmd //c mvnw.cmd -DskipTests package`，再 `java -jar target/miaosha-backend-1.0.0.jar`。

---

## 测试与压测

### 集成测试（JUnit 5）

前置：基础设施已启动（含 Kafka）。测试使用独立库 `miaosha_test`、Redis db 1 与独立 Kafka topic / group，不污染开发数据。

```bash
cd backend
./mvnw test          # Git Bash 缺少 /bin/sh 时：cmd //c mvnw.cmd test
```

共 7 个测试，目前 **7/7 通过**：

| 测试 | 验证内容 |
| --- | --- |
| `fullHttpFlow` | 注册 → 登录 → 未登录 401 → 普通用户访问管理端 403 → 错误验证码 1107 且一次性失效 → 正确验证码换 path → 伪造 path 1108 → 秒杀进入 Kafka 排队 → 轮询成功 → HOLD 流水校验 → 重复秒杀 1106 → 订单列表 → 支付成功（`remain_quantity` 5→4 + PAY 流水）→ 幂等支付 → 管理端对账接口一致 |
| `concurrentMiaosha_noOversell_noDuplicateOrders` | **库存 50、200 用户同时抢**：恰好 50 人进入排队、150 人售罄；DB 订单 50、去重用户 50、去重订单号 50；**HOLD 流水 50 条且 `biz_id` 去重 50（无重复幂等记录）**；`with_hold_quantity=0`、`remain_quantity=50`；Redis 与 DB 对账一致 |
| `sameUserConcurrent_onlyOneOrder` | **同一用户 30 线程并发**：只成功 1 单，29 次重复秒杀（1106），HOLD 流水只 1 条，库存只减 1 |
| `timeoutOrder_cancelledAndStockRestored` | 超时取消：状态 0→2、`with_hold_quantity` 回补、RELEASE 流水（幂等键=订单ID）、`remain_quantity` 不变、已购标记移除、取消订单不可支付、释放资格后可重新抢购（新预扣单号 / 第二条 HOLD 流水） |
| `redisStockKeyLost_autoRecovery` | 模拟 Redis 重启（删库存 / 已购 key）：自动从 DB `with_hold_quantity` 回填库存并重建已购集合，重复下单仍被拦截 |
| `reconcile_detectsDrift_andRepairsWithFlow` | 对账：一致时无需修复；把 Redis 库存篡改为 99 后检出 diff=95、以 DB 为准 repair 为 4 并写 REPAIR 流水（before 99 → after 4）；删 key 后按 DB 重建并恢复已购集合；再次对账一致且不再产生流水 |
| `captchaEndpoint_rateLimited` | 开启限流后，同一 IP 5 秒内第 21 次验证码请求返回 1109 |

### 并发压测

```bash
# 终端 A：后端以压测模式启动（关闭验证码与限流）
bash scripts/start-backend.sh --bench

# 终端 B：运行压测（自动重置活动库存与流水、准备用户、并发下单、校验结果、触发一次对账）
node scripts/stress-test.js --users 500 --stock 100 --goods 1
```

脚本校验的不变量：**成功订单数 == 初始库存**、**订单号唯一**、**活动剩余库存 == 0**、**所有排队请求均落库**、**对账最终一致（Redis == DB with_hold_quantity）**。

**实测结果**（Windows 11 单机，客户端与服务端同机，JVM 热身后的稳定轮次，数据仅供本机参考）：

| 并发用户 | 库存 | 成功订单 | 售罄响应 | `do_miaosha` 吞吐 | 延迟 avg / p95 / p99 | 异步落库 | 对账 | 结果 |
| ---: | ---: | ---: | ---: | ---: | --- | ---: | :---: | :---: |
| 300 | 100 | 100 | 200 | 1318.3 req/s | 85.2 / 110.4 / 125.9 ms | 354 ms | 一致 | ✅ PASS |
| 500 | 100 | 100 | 400 | 1483.8 req/s | 94.0 / 152.4 / 157.3 ms | 248 ms | 一致 | ✅ PASS |

> 说明：每次 `do_miaosha` 会同步等待 Kafka `acks=all` 写入确认（约百毫秒内），换取「消息已持久化才算受理」；比纯内存队列略慢但不会丢单。冷启动后第一轮压测受 JIT / Kafka 生产者初始化影响延迟偏高，第二轮起稳定。

压测后 MySQL / Redis / Kafka 交叉核对（500 用户那轮）：

```text
miaosha_goods : total_stock=100  with_hold_quantity=0  remain_quantity=100
stock_flow    : HOLD/DEDUCT = 100 行，COUNT(DISTINCT biz_id)=100（无重复幂等记录），after_hold - before_hold = -1
order_info    : 100 行（待支付）       miaosha_order : 100 行，DISTINCT user_id = 100
Redis         : stock:1 = 0           bought:1 集合大小 = 100
对账          : Redis=0，DB with_hold=0，DB remain=100，diff=0，无需修复
```

---

## 项目结构

```text
miaosha/
├── README.md
├── docs/
│   ├── design.md              # 核心设计：四段闸门、双字段库存、Kafka 选型、幂等流水、对账 repair、参考对照
│   ├── api.md                 # 接口文档：统一响应、错误码、全部接口示例（含 /api/admin/reconcile）
│   └── screenshots/           # 界面截图
├── sql/schema.sql             # 6 张表：user / goods / miaosha_goods（双字段）/ order_info / miaosha_order / stock_flow
├── scripts/
│   ├── setup-infra.sh         # 下载 Redis + 初始化/启动专用 MySQL(3307) + Kafka(9092) + 建库导表
│   ├── stop-infra.sh          # 停止专用 Kafka / MySQL / Redis
│   ├── start-backend.sh       # 启动后端（--bench 为压测模式）
│   ├── stop-backend.sh        # 按端口停止后端（8088）
│   └── stress-test.js         # 零依赖并发压测脚本（含对账校验）
└── backend/
    ├── pom.xml  mvnw  mvnw.cmd  .mvn/
    └── src/
        ├── main/java/com/miaosha/
        │   ├── annotation/    # @AccessLimit
        │   ├── common/        # Result、ResultCode、异常处理、UserContext、RedisHelper
        │   ├── config/        # AppProperties、LuaScripts、KafkaConfig（topic / 重试 / DLT）、WebMvcConfig
        │   ├── controller/    # Auth / Goods / Miaosha / Order / Admin（含 /api/admin/reconcile）
        │   ├── dto/ entity/ mapper/ vo/
        │   ├── interceptor/   # AuthInterceptor、AccessLimitInterceptor
        │   ├── mq/            # MiaoshaOrderProducer、MiaoshaOrderConsumer、MiaoshaMessage、OrderProcessResult
        │   ├── service/       # MiaoshaService、ReconcileService、OrderService、AdminService、AuthService…
        │   ├── task/          # DataInitializer、StockPreheatRunner、OrderTimeoutTask、ReconcileTask
        │   └── util/          # RedisKeys、PasswordUtil、CaptchaUtil
        ├── main/resources/
        │   ├── application.yml  application-test.yml
        │   ├── lua/           # stock_deduct.lua、stock_restore.lua、rate_limit.lua
        │   └── static/        # 前端构建产物：index.html + assets/（Vue 打包）+ img/ + fonts/ + favicon.svg
        └── test/java/com/miaosha/   # MiaoshaIntegrationTest（6 个）、AccessLimitTest（1 个）
frontend/                      # Vue 3 + Vite + TypeScript 前端工程（源码 + 构建到 backend static）
```

---

## 核心设计

**四句话版本**

1. **拦截**：验证码 → 隐藏秒杀地址 → 限流 → 本地售罄标记（命中不访问 Redis）；
2. **预扣**：Redis Lua 原子完成「已购校验 + 库存判断 + 扣减 + 记录用户」；
3. **削峰**：预扣成功即同步投递一条 Kafka 消息并返回「已受理」，消费端按分区顺序落库；
4. **一致**：DB 条件扣减 `with_hold_quantity > 0` + `stock_flow` 幂等流水 + 双字段库存 + 超时释放 + 对账 repair。

**双字段库存模型**

| 字段 | 含义 | 何时变动 |
| --- | --- | --- |
| `with_hold_quantity` | 预扣库存余量（预扣口径） | 秒杀落库 `-1`；超时取消 `+1`；DB 条件更新即 `WHERE with_hold_quantity > 0` |
| `remain_quantity` | 实际剩余库存（成交口径） | 支付成交 `-1`；已支付订单退款回写 `+1`（预留） |
| `total_stock` | 活动总库存 | 与订单数共同构成对账不变量 |

**幂等键（`stock_flow.uk_biz`）**

| biz_type | biz_id | 动作 |
| --- | --- | --- |
| `HOLD` | 预扣业务单号 `holdBizId`（预扣成功时生成，随消息重投保持不变） | `with_hold -1` |
| `RELEASE` | 订单 ID | `with_hold +1` |
| `PAY` | 订单 ID | `remain -1` |
| `REPAIR` | 唯一编号 | Redis 库存对齐 DB `with_hold_quantity` |

完整设计（架构图与失败分支、Lua 脚本、消费幂等、对账策略、参考项目对照）见 **[docs/design.md](docs/design.md)**；全部接口与错误码见 **[docs/api.md](docs/api.md)**。

---

## 配置说明

配置文件：`backend/src/main/resources/application.yml`

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `server.port` | `8088` | 后端端口 |
| `spring.datasource.url` | `jdbc:mysql://127.0.0.1:3307/miaosha...` | 项目专用 MySQL |
| `spring.data.redis.port` | `6379` | 便携 Redis |
| `spring.kafka.bootstrap-servers` | `127.0.0.1:9092` | 便携 Kafka（KRaft） |
| `spring.kafka.producer.acks` | `all` | 所有同步副本确认才算发送成功（生产者幂等开启） |
| `spring.kafka.listener.ack-mode` | `record` | 消费处理成功后提交位点，失败交给 ErrorHandler 重试 |
| `app.miaosha.order-topic` | `miaosha-order-topic` | 下单队列 topic（3 分区，应用启动自动创建） |
| `app.miaosha.order-dlt-topic` | `miaosha-order-dlt-topic` | 死信 topic（重试耗尽后转入） |
| `app.miaosha.consumer-threads` | `3` | 消费者并发数（不大于分区数） |
| `app.miaosha.captcha-enabled` | `true`（`CAPTCHA_ENABLED`） | 图形验证码开关，压测时关闭 |
| `app.miaosha.rate-limit-enabled` | `true`（`RATE_LIMIT_ENABLED`） | 接口限流开关，压测时关闭 |
| `app.miaosha.path-ttl-seconds` | `60` | 隐藏秒杀地址有效期 |
| `app.miaosha.captcha-ttl-seconds` | `120` | 验证码有效期（一次性消费） |
| `app.miaosha.result-ttl-seconds` | `600` | 秒杀结果缓存有效期 |
| `app.miaosha.reconcile-interval-ms` | `300000` | 定时对账间隔（5 分钟） |
| `app.order.timeout-minutes` | `30`（`ORDER_TIMEOUT_MINUTES`） | 未支付订单超时取消时间 |
| `app.cache.ttl-seconds` | `60` | 商品 / 秒杀展示缓存 TTL |

---

## 已知边界

- **消费语义**：Kafka 为 at-least-once，消费端靠 `miaosha_order` / `stock_flow` 幂等键保证重复消息只生效一次；重试 3 次仍失败转死信 `miaosha-order-dlt-topic` 并写失败结果，Redis 预扣**不回补**（宁可少卖），由定时 / 手动对账以 DB 为准 repair 恢复。
- **预扣白扣**：Redis 预扣成功但 DB 扣减失败（如 DB 短暂不可用），资金口径上「少卖一件」而非超卖；`ReconcileTask` 会检出 `Redis < DB with_hold` 并 repair，使名额重新可售，同时留下 `REPAIR` 流水。
- **对账与在途消息**：对账建议在流量低谷手动触发；即使在途消息导致瞬时差异，DB 条件更新 `with_hold_quantity > 0` 仍保证不超卖，下一轮对账会再次收敛。
- **单机演示架构**：Kafka 单节点（RF=1）、Redis 单机、内存售罄标记为单实例语义；水平扩展时内存标记需改为广播失效，Kafka 多副本 + `min.insync.replicas=2`，Redis Sentinel / Cluster（Lua 多 key 用 hash tag 同槽位）。
- **生产化建议**（告警、延迟队列、网关限流、行为验证码、HTTPS、低权限 DB 账号等）详见 `docs/design.md` 第 12 节。

---

## 设计参考

| 项目 / 指南 | 借鉴的模式 |
| --- | --- |
| [JDliu217/SeckillSystem](https://github.com/JDliu217/SeckillSystem) | 四段式库存闸门（本地售罄标记 → Redis 预扣 → MQ 削峰 → DB 条件扣减）；**双字段库存模型** `with_hold_quantity / remain_quantity`；宁可少卖不可超卖 |
| [Holylaw7/seckill-engine](https://github.com/Holylaw7/seckill-engine) | `stock_flow` 幂等流水（`biz_type + biz_id` 唯一索引）；Redis ↔ DB **对账** 与 **repair 流水留痕**；Redis 丢失按 DB 预热恢复 |
| [zhongpengdev/AuroraMall](https://github.com/zhongpengdev/AuroraMall) | 内存售罄标记短路；Lua Set 防重 + 扣减；MQ 异步入库与消费端防重；条件更新订单状态 + 超时关单回补库存 |
| [anfemglan/seckill](https://github.com/anfemglan/seckill) | 管理员创建活动：清历史数据 → 写 DB → 预热 Redis；Redis + Lua 原子秒杀最小闭环 |
| [qiurunze123/miaosha](https://github.com/qiurunze123/miaosha)、[qqxx6661/miaosha](https://github.com/qqxx6661/miaosha)、[Grootzz/seckill](https://github.com/Grootzz/seckill) | 早期参考：隐藏秒杀地址、图形验证码、`@AccessLimit` 限流、结果轮询、缓存预热 |
| 许令波《秒杀系统架构优化思路》 | 分层过滤、缓存预热、异步化、限流防刷 |

**本项目的组合与取舍**：以 Kafka 替代 RocketMQ / RabbitMQ 作为 MQ（JVM 内运行、KRaft 无需 ZooKeeper，本地零额外依赖）；双字段模型选择「预扣余量 + 实际剩余」组合；HOLD 幂等键使用预扣业务单号以支持「超时取消后重新抢购」；对账以 DB 为准修复 Redis 并以 `REPAIR` 流水留痕。

**前端**：界面采用「LOT · 限时拍卖」白底视觉（参考 [anthropics/skills · frontend-design](https://github.com/anthropics/skills/tree/main/skills/frontend-design)、[no-slop-ui](https://github.com/LeoStehlik/no-slop-ui) 等设计 skill 的原则）；数字字体 Bebas Neue（SIL OFL 1.1，许可证见 `backend/src/main/resources/static/fonts/OFL.txt`）。
