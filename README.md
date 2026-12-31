# ⚡ 秒杀系统（miaosha）

一个参照 GitHub 经典秒杀项目与架构指南实现的、**可运行、可压测、可验证**的 Java 秒杀系统：
Spring Boot 3 + MyBatis-Plus + MySQL + Redis（Lua）+ 异步下单队列 + 原生前端页面。

核心目标是把秒杀系统的关键技术点全部落到代码里，并用并发测试与压测脚本证明**不超卖、不重复下单、库存最终一致**。

---

## 1. 参考项目与设计指南

开发前实际检索并阅读了以下开源项目/指南（GitHub API 检索 + 源码阅读）：

| 参考 | Star | 借鉴内容 |
|---|---|---|
| [qiurunze123/miaosha](https://github.com/qiurunze123/miaosha) | 26.5k | 整体骨架：隐藏秒杀地址、图形验证码、`@AccessLimit` + 拦截器限流、本地 `localOverMap` 内存售罄标记、Redis 预减库存、MQ 异步下单、`/result` 轮询（0 排队中 / -1 失败 / orderId 成功） |
| [qqxx6661/miaosha](https://github.com/qqxx6661/miaosha) | 975 | 教程系列思路：防超卖、接口隐藏、单用户限频、订单异步处理、缓存与数据库双写 |
| [Grootzz/seckill](https://github.com/Grootzz/seckill) | 201 | 缓存预热、重置接口（便于压测）、防刷（同账号/同 IP） |
| [daydreamdev/seconds-kill](https://github.com/daydreamdev/seconds-kill) | 491 | 乐观锁 + 缓存 + 限流 + 异步 |
| [MaJesTySA/miaosha_Shop](https://github.com/MaJesTySA/miaosha_Shop) | 517 | 慕课网秒杀课程源码（商品/秒杀/订单模块划分） |
| 许令波《秒杀系统架构优化思路》 | — | 分层过滤、缓存预热、异步化、限流防刷等设计原则 |

**相对参考项目的改进**：
- 用 **Redis Lua 脚本** 把「已购校验 + 库存判断 + 扣减 + 标记已购」合成一个原子操作（参考项目用非原子的 `DECR`，存在一人多单的竞态漏洞）；
- 用 **Redis List（LPUSH + BRPOP）** 替代 RabbitMQ 作为下单队列，零额外中间件即可本地运行；
- 数据库层用 **`stock_count > 0` 条件更新** + **`(user_id, goods_id)` 唯一索引** 作为最后防线，消费失败会**回补 Redis 库存/已购标记**；
- Redis 库存 key 丢失（如 Redis 重启）时自动从 DB 回填库存并按 DB 订单重建已购集合。

---

## 2. 功能与技术栈

- **后端**：JDK 21、Spring Boot 3.5.13、MyBatis-Plus 3.5.9、MySQL 8.2、Redis 5.0.14（Lettuce）、Maven Wrapper（3.9.14）
- **前端**：原生 HTML / CSS / JS（由 Spring Boot 直接托管，无构建步骤）。视觉方向「LOT · 限时拍卖」白底版：白底 + 墨字 + 竞价红 + 落槌金，不使用深色底块；商品为拍品卡（LOT 编号 + 状态章 + 浅色图版）、倒计时牌、刻度库存条，订单为成交凭单，秒杀成功盖「成交」印章；数字使用自托管的 Bebas Neue（SIL OFL，见 `static/fonts/OFL.txt`）
- **压测**：Node.js 零依赖脚本（原生 `fetch`）
- **测试**：JUnit 5 + Spring Boot Test（6 个集成测试，含 200 线程并发防超卖、30 线程同用户防重复）

功能清单：

| 模块 | 能力 |
|---|---|
| 用户 | 注册 / 登录 / 退出 / 当前用户；加盐 SHA-256 密码；Redis token 分布式会话（30 分钟滑动续期）；角色（普通用户 / 管理员） |
| 商品 & 秒杀展示 | 秒杀列表（进行中优先排序）、详情；活动状态（未开始/进行中/已结束）与倒计时实时计算；实时剩余库存与进度条；列表/详情 Redis 缓存（60s TTL） |
| 防刷 | ① 图形验证码（算术题 PNG）② 隐藏秒杀地址（验证码通过才发放随机 path，60s TTL）③ `@AccessLimit` 接口限流（Redis Lua 固定窗口，用户/IP 维度） |
| 秒杀下单 | 内存售罄标记短路 → Redis Lua 原子预减库存（防超卖 + 防一人多单）→ 先写「排队中」结果 → Redis List 投递消息 → 立即返回；消费者线程池异步落库（事务 + DB 乐观扣库存 + 唯一索引兜底）→ 失败自动补偿 |
| 结果查询 | 前端 500ms 轮询 `/result`：0 排队中 / 1 成功（含 orderId）/ 2 失败（原因）；Redis 结果缺失时用 DB 订单兜底 |
| 订单 | 订单列表 / 详情 / 模拟支付（幂等）；超时未支付定时取消（默认 30 分钟，可配置），回补 DB + Redis 库存、释放购买资格 |
| 管理后台 | 新增商品、新增/修改秒杀活动（自动预热）、重置活动库存与订单（压测/演示用） |
| 初始化 | 空库自动灌演示数据：`admin/admin123`、`test01~test100/123456`、6 个商品、6 个秒杀活动（进行中/即将开始/已结束） |

---

## 3. 系统架构

```
                         ┌──────────────────────── 浏览器 ────────────────────────┐
                         │ index.html(列表/倒计时)  detail.html(验证码+秒杀)  order.html  admin.html │
                         └───────────────────────────┬────────────────────────────┘
                                                     │ HTTP JSON（Bearer token）
┌────────────────────────────────────────────────────▼───────────────────────────────────────────────────┐
│                                   Spring Boot 3.5 (端口 8088)                                          │
│                                                                                                        │
│  AuthInterceptor ──► AccessLimitInterceptor(@AccessLimit + Redis Lua 限流) ──► Controller              │
│       │ token→Redis 查用户(30min 滑动续期)              │                                              │
│       ▼                                                ▼                                               │
│  MiaoshaController /path（校验验证码→发隐藏 path）      /{path}/do_miaosha（核心秒杀）    /result（轮询） │
│       │                                                │                                              │
│       │                          ┌─────────────────────┼───────────────────────────┐                  │
│       │                          ▼                     ▼                           ▼                  │
│       │               LocalSoldOutCache        Redis Lua 原子脚本              Redis List 队列         │
│       │               内存售罄标记短路          已购校验+库存判断+DECR+SADD     miaosha:queue           │
│       │                                        stock:{goodsId} / bought:{goodsId}      │                │
│       │                                                                              ▼                │
│       │                                                             MiaoshaConsumer（线程池 BRPOP 消费）  │
│       │                                                                              │                │
│       │                                                              @Transactional 下单事务            │
│       │                                                              ├─ UPDATE miaosha_goods           │
│       │                                                              │    SET stock_count=stock_count-1 │
│       │                                                              │    WHERE goods_id=? AND stock_count>0（乐观防超卖）│
│       │                                                              ├─ INSERT order_info              │
│       │                                                              ├─ INSERT miaosha_order（唯一索引 (user_id,goods_id) 防重）│
│       │                                                              └─ 写 result=成功；异常→回滚+回补 Redis │
│       ▼                                                                                              │
│  OrderTimeoutTask（每分钟）：status=0 且超时的订单 → 取消、回补 DB/Redis 库存、释放购买资格           │
└────────────────────────────────────────────────────┬─────────────────────────────────────────────────┘
                                                     │
                              ┌──────────────────────┴───────────────────────┐
                              ▼                                              ▼
                   MySQL 8.2（127.0.0.1:3307）                     Redis 5.0.14（127.0.0.1:6379）
                   user / goods / miaosha_goods                    库存 / 已购集合 / 验证码 / 隐藏 path
                   order_info / miaosha_order                       秒杀结果 / 限流计数 / token / 展示缓存 / 下单队列
```

**秒杀下单时序（成功路径）**

```
用户                前端                后端                         Redis                      消费者            MySQL
 │  点击「立即秒杀」   │                    │                            │                          │                │
 │──────────────────►│ GET /captcha       │─── SET captcha:{id} ──────►│                          │                │
 │  输入算术题答案     │ POST /path         │─── 校验并消费验证码 ──────►│                          │                │
 │                    │◄── 随机 path ──────│─── SET path:{uid}:{gid} ──►│                          │                │
 │                    │ POST /{path}/do    │─── 内存售罄标记判断         │                          │                │
 │                    │                    │─── EVAL stock_deduct.lua ─►│ 已购? 库存>0? DECR+SADD   │                │
 │                    │◄── 0 排队中 ───────│─── SET result=0 ; LPUSH ──►│ miaosha:queue            │                │
 │                    │ GET /result (轮询)  │                            │◄── BRPOP ────────────────│                │
 │                    │                    │                            │                          │ BEGIN          │
 │                    │                    │                            │                          │ UPDATE stock-1 │
 │                    │                    │                            │◄── SET result=1+orderId ─│ INSERT orders  │
 │                    │◄── status=1 ───────│◄── GET result ─────────────│                          │ COMMIT         │
 │  去支付 → /order   │                    │                            │                          │                │
```

详细设计（Lua 脚本、补偿逻辑、一致性讨论、参考对照）见 [docs/design.md](docs/design.md)。

---

## 4. 快速开始

### 环境要求

- Windows + Git Bash（脚本为 bash；SQL 按 Windows 路径编写，Linux/macOS 可按注释调整）
- JDK 21（`JAVA_HOME` 已配置）
- MySQL 8.2（默认读取 `D:/mysql-8.2.0-winx64`，可用环境变量 `MYSQL_BASEDIR` 覆盖）
- Node.js 18+（仅压测脚本需要）
- 首次构建/运行会自动下载 Maven 依赖（可访问 Maven 中央仓库）

### 三步启动

```bash
# 1. 启动本地基础设施（仅监听 127.0.0.1，数据全部放在项目 .local/ 下）
#    - 下载 Redis 5.0.14 便携版到 .local/redis（端口 6379）
#    - 在 .local/mysql-data 初始化项目专用 MySQL 实例（端口 3307，root 空密码）
#    - 创建数据库 miaosha / miaosha_test 并导入 sql/schema.sql
bash scripts/setup-infra.sh

# 2. 启动后端（首次会编译并下载依赖）
bash scripts/start-backend.sh
#    压测模式（关闭图形验证码与接口限流）：bash scripts/start-backend.sh --bench

# 3. 打开浏览器
#    http://127.0.0.1:8088
```

> 8080 端口常被其它程序占用，本项目默认使用 **8088**，可在 `backend/src/main/resources/application.yml` 修改。

**演示账号**

| 账号 | 密码 | 说明 |
|---|---|---|
| `test01` ~ `test100` | `123456` | 普通用户（压测用） |
| `admin` | `admin123` | 管理员（可访问「管理后台」：新增商品/活动、重置库存） |
| 页面注册 | — | 也可以直接注册新用户 |

**体验路径**：登录 → 秒杀列表（倒计时/进度）→ 点 iPhone 17 Pro「立即抢购」→ 点「立即秒杀」→ 输入图形验证码（如 `7 + 8 = ?` 填 `15`）→ 秒杀成功弹窗 → 去支付 → 订单页「立即支付」→ 状态变「已支付」。管理员账号登录后顶部会出现「管理后台」。

### 停止服务

```bash
bash scripts/stop-backend.sh   # 停止监听 8088 的后端进程（按端口定位，不影响其他 Java 程序）
bash scripts/stop-infra.sh     # 停止项目专用 MySQL(3307) 与 Redis(6379)
```

> 也可以直接打包运行：`cd backend && cmd //c mvnw.cmd -DskipTests package`，然后
> `java -jar target/miaosha-backend-1.0.0.jar`（支持同样的环境变量 `CAPTCHA_ENABLED` / `RATE_LIMIT_ENABLED` / `ORDER_TIMEOUT_MINUTES`）。

---

## 5. 测试与压测

### 5.1 集成测试（JUnit 5）

前置：基础设施已启动（`bash scripts/setup-infra.sh`）。测试使用独立库 `miaosha_test` 与 Redis db 1，不污染开发数据。

```bash
cd backend
./mvnw test          # Git Bash 若缺少 /bin/sh，可用：cmd //c mvnw.cmd test
```

`src/test/java/com/miaosha/` 下共 6 个测试，实测全部通过：

| 测试 | 断言要点 |
|---|---|
| `MiaoshaIntegrationTest.fullHttpFlow` | 注册→登录→未登录 401→普通用户访问管理端 403→错误验证码 1107 且一次性失效→正确验证码换 path→伪造 path 1108→秒杀排队→轮询成功→重复秒杀 1106→订单列表→支付成功→幂等支付→DB/Redis 库存一致 |
| `MiaoshaIntegrationTest.concurrentMiaosha_noOversell_noDuplicateOrders` | **库存 50、200 用户同时抢**：恰好 50 个进入排队、150 个售罄；DB 订单=50、秒杀订单=50、用户唯一=50、订单号唯一=50；DB 与 Redis 库存均为 0 |
| `MiaoshaIntegrationTest.sameUserConcurrent_onlyOneOrder` | **同一用户 30 线程并发**：仅 1 单成功，29 次重复秒杀（1106），库存只减 1 |
| `MiaoshaIntegrationTest.timeoutOrder_cancelledAndStockRestored` | 超时订单取消：状态 0→2、DB/Redis 库存回补、已购标记移除、取消订单不可支付、释放资格后可重新抢购 |
| `MiaoshaIntegrationTest.redisStockKeyLost_autoRecovery` | 模拟 Redis 重启（删库存/已购 key）：自动从 DB 回填库存并重建已购集合，重复下单仍被拦截 |
| `AccessLimitTest.captchaEndpoint_rateLimited` | 开启限流后同一 IP 5 秒内第 21 次验证码请求返回 1109 |

### 5.2 并发压测（Node.js 脚本）

```bash
# 终端 A：后端以压测模式启动（关闭验证码与限流）
bash scripts/start-backend.sh --bench

# 终端 B：运行压测（脚本会自动重置活动库存、准备用户、并发下单并校验结果）
node scripts/stress-test.js --users 500 --stock 100 --goods 1
```

脚本校验的不变量：**成功订单数 == 初始库存**、**订单号唯一（无重复下单）**、**活动剩余库存 == 0（不超卖）**、**所有排队请求均落库**。

**实测结果**（Windows 11 单机，i7 级别 PC，JDK 21 + MySQL 8.2 + Redis 5.0.14 便携版，客户端与服务端同机，数据仅供本机参考）：

| 并发用户数 | 库存 | 成功订单 | 售罄响应 | `do_miaosha` 吞吐 | 延迟 avg / p95 / p99 | 异步落库耗时 | 结果 |
|---:|---:|---:|---:|---:|---|---:|---|
| 300 | 100 | 100 | 200 | 1270.1 req/s | 87.7 / 133.0 / 141.0 ms | 247 ms | ✅ PASS |
| 500 | 100 | 100 | 400 | 1684.8 req/s | 89.5 / 148.8 / 154.7 ms | 139 ms | ✅ PASS |

压测后 MySQL/Redis 交叉核对（500 用户那轮）：

```
miaosha_goods.stock_count = 0            miaosha_order 行数 = 100
DISTINCT user_id = 100                   DISTINCT order_id = 100
order_info 行数 = 100                    Redis stock:1 = 0
Redis bought:1 集合大小 = 100            Redis miaosha:queue 长度 = 0
```

---

## 6. 项目结构

```
miaosha/
├── README.md
├── .gitignore
├── docs/
│   ├── design.md                 # 核心设计：秒杀链路、Lua 脚本、一致性、补偿、参考对照
│   └── api.md                    # 接口文档（统一响应、错误码、全部接口示例）
├── sql/
│   └── schema.sql                # 5 张表：user / goods / miaosha_goods / order_info / miaosha_order
├── scripts/
│   ├── setup-infra.sh            # 下载 Redis 便携版 + 初始化/启动项目专用 MySQL(3307) + 建库导表
│   ├── stop-infra.sh             # 停止项目专用 MySQL / Redis
│   ├── start-backend.sh          # 启动后端（--bench 压测模式）
│   ├── stop-backend.sh           # 按端口停止后端（8088）
│   └── stress-test.js            # 零依赖并发压测脚本（校验不超卖/不重复/库存清零）
├── .local/                       # 运行时数据：mysql-data / redis / logs（gitignore）
└── backend/
    ├── pom.xml  mvnw  mvnw.cmd  .mvn/     # Maven Wrapper 3.9.14
    └── src/
        ├── main/java/com/miaosha/
        │   ├── MiaoshaApplication.java
        │   ├── annotation/       # @AccessLimit
        │   ├── common/           # Result、ResultCode、BusinessException、GlobalExceptionHandler、UserContext、RedisHelper
        │   ├── config/           # AppProperties、LuaScripts、MybatisPlusConfig、WebMvcConfig
        │   ├── controller/       # Auth / Goods / Miaosha / Order / Admin
        │   ├── dto/ entity/ mapper/ vo/
        │   ├── interceptor/      # AuthInterceptor（登录+管理员校验）、AccessLimitInterceptor（限流）
        │   ├── mq/               # MiaoshaMessage、ProcessOutcome、MiaoshaConsumer（BRPOP 消费 + 补偿）
        │   ├── service/          # AuthService、GoodsService、MiaoshaService、OrderService、AdminService、LocalSoldOutCache
        │   ├── task/             # DataInitializer（演示数据）、StockPreheatRunner（预热）、OrderTimeoutTask（超时取消）
        │   └── util/             # RedisKeys、PasswordUtil、CaptchaUtil
        ├── main/resources/
        │   ├── application.yml  application-test.yml
        │   ├── lua/             # stock_deduct.lua、stock_restore.lua、rate_limit.lua
        │   └── static/          # index.html、login.html、detail.html、order.html、admin.html、css/、js/、img/
        └── test/java/com/miaosha/  # MiaoshaIntegrationTest、AccessLimitTest
```

---

## 7. 核心配置（`backend/src/main/resources/application.yml`）

| 配置 | 默认 | 说明 |
|---|---|---|
| `server.port` | `8088` | 后端端口 |
| `spring.datasource.url` | `jdbc:mysql://127.0.0.1:3307/miaosha...` | 项目专用 MySQL |
| `spring.data.redis.port` | `6379` | 便携 Redis |
| `app.miaosha.captcha-enabled` | `true`（环境变量 `CAPTCHA_ENABLED`） | 图形验证码开关；压测时关闭 |
| `app.miaosha.rate-limit-enabled` | `true`（环境变量 `RATE_LIMIT_ENABLED`） | 接口限流开关；压测时关闭 |
| `app.miaosha.consumer-threads` | `4` | 异步下单消费者线程数 |
| `app.miaosha.path-ttl-seconds` | `60` | 隐藏秒杀地址有效期 |
| `app.miaosha.captcha-ttl-seconds` | `120` | 验证码有效期（一次性消费） |
| `app.miaosha.result-ttl-seconds` | `600` | 秒杀结果缓存有效期 |
| `app.order.timeout-minutes` | `30`（环境变量 `ORDER_TIMEOUT_MINUTES`） | 未支付订单超时取消时间 |
| `app.cache.ttl-seconds` | `60` | 商品/秒杀展示缓存 TTL |

---

## 8. 设计说明与已知边界

- **防超卖三层防线**：Redis Lua 原子预减（拦截 99% 无效流量）→ DB `UPDATE ... WHERE stock_count > 0` 乐观扣减（最终裁决）→ `miaosha_order` 唯一索引 `(user_id, goods_id)`（防一人多单）。
- **幂等与补偿**：消费者事务失败会回滚 DB 并回补 Redis 库存/已购标记；重复消息（DB 已有订单）按成功处理并回补多扣的库存；结果是「先写排队中、再入队」，轮询失败时用 DB 订单兜底。
- **缓存**：展示缓存 TTL 60s + 管理端变更主动失效；状态/倒计时/实时库存每次请求实时计算，不会因缓存出现状态延迟。
- **队列语义**：Redis List 的 BRPOP 属于「至多一次」消费，若应用在消费中途崩溃，可能丢失一条待处理消息（库存已扣但无订单）；生产环境建议换成 RabbitMQ / Kafka 手动 ack 或增加本地消息表/对账补偿（见 `docs/design.md` 的「生产化演进」）。
- **本项目为单机演示架构**：验证码、隐藏 path、内存售罄标记都是单实例语义；水平扩展时 `localOverMap` 需替换为广播失效，限流与库存 Lua 天然支持多实例共享。

---

## 9. 参考链接

- [qiurunze123/miaosha — 秒杀系统设计与实现](https://github.com/qiurunze123/miaosha)
- [qqxx6661/miaosha — 从零开始打造简易秒杀系统](https://github.com/qqxx6661/miaosha)
- [Grootzz/seckill — 高性能高并发商品秒杀系统设计与优化](https://github.com/Grootzz/seckill)
- [daydreamdev/seconds-kill — SpringBoot + Redis + Kafka 秒杀系统](https://github.com/daydreamdev/seconds-kill)
- [MaJesTySA/miaosha_Shop — 慕课网秒杀项目源码](https://github.com/MaJesTySA/miaosha_Shop)
