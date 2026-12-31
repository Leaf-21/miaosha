<div align="center">

# ⚡ 秒杀系统 · miaosha

**一个可运行、可压测、可验证的 Java 秒杀系统**

把秒杀系统该有的技术点全部落到代码里，并用并发测试与压测脚本证明：**不超卖、不重复下单、库存最终一致**。

![Java](https://img.shields.io/badge/Java-21-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.13-6DB33F)
![MyBatis-Plus](https://img.shields.io/badge/MyBatis--Plus-3.5.9-2F6FEB)
![MySQL](https://img.shields.io/badge/MySQL-8.2-4479A1)
![Redis](https://img.shields.io/badge/Redis-5.0.14-DC382D)
![Tests](https://img.shields.io/badge/tests-6%2F6%20passed-brightgreen)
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
| **秒杀下单** | 浏览场次（倒计时 / 库存进度）→ 图形验证码 → 隐藏秒杀地址 → 进入排队 → 自动轮询结果 → 去支付 |
| **防刷** | 算术图形验证码（一次性消费）、隐藏 path（仅活动进行中发放、60s 有效）、`@AccessLimit` 限流（用户 / IP 维度） |
| **防超卖** | Redis Lua 原子预减库存、本地内存售罄标记短路、DB `stock_count > 0` 乐观扣减、唯一索引防一人多单 |
| **异步下单** | Redis List 排队 + 4 线程消费者事务落库；失败自动回补 Redis 库存与已购标记 |
| **订单** | 成交凭单列表、模拟支付（幂等）、未支付 30 分钟超时自动取消并回补库存 |
| **管理后台** | 新增商品、创建 / 修改秒杀活动（自动预热）、重置活动库存与订单（压测 / 演示用） |
| **开箱即用** | 空库自动灌演示数据：6 个商品、6 个秒杀活动（进行中 / 即将开始 / 已结束）、管理员 + 100 个测试用户 |

**技术栈**

- **后端**：JDK 21 · Spring Boot 3.5.13 · MyBatis-Plus 3.5.9 · MySQL 8.2 · Redis 5.0.14（Lettuce）· Maven Wrapper 3.9.14
- **前端**：原生 HTML / CSS / JS，由 Spring Boot 直接托管，无构建步骤；数字字体 Bebas Neue（SIL OFL，自托管）
- **压测**：Node.js 零依赖脚本（原生 `fetch`）
- **测试**：JUnit 5 + Spring Boot Test

---

## 系统架构

```mermaid
flowchart LR
    U["浏览器（5 个静态页面）"] -->|"HTTP JSON + Bearer token"| G

    subgraph G["Spring Boot :8088"]
        A["AuthInterceptor<br/>token → Redis 用户 · 管理员校验"] --> B["AccessLimitInterceptor<br/>@AccessLimit + Lua 固定窗口限流"]
        B --> C["Controller<br/>Auth / Goods / Miaosha / Order / Admin"]
        C --> D["MiaoshaService<br/>缓存 · 验证码 · 隐藏 path · 预减库存 · 入队"]
        D --> E[("Redis<br/>库存 / 已购集合 / 结果 / path / 队列 / 缓存")]
        E --> F["MiaoshaConsumer<br/>BRPOP 异步下单（事务）"]
        F --> H[("MySQL<br/>user / goods / miaosha_goods / order_info / miaosha_order")]
        T["OrderTimeoutTask<br/>每分钟扫描超时订单并回补"] --> H
        T --> E
    end
```

**秒杀成功路径（简化时序）**

```mermaid
sequenceDiagram
    autonumber
    participant 前端
    participant 后端
    participant Redis
    participant 消费者
    participant MySQL

    前端->>后端: GET /api/miaosha/captcha
    后端->>Redis: SET 验证码答案（120s）
    前端->>后端: POST /api/miaosha/path（验证码答案）
    后端->>Redis: 一次性校验 → SET 隐藏 path（60s）
    前端->>后端: POST /api/miaosha/{path}/do_miaosha
    后端->>Redis: EVAL stock_deduct.lua（已购校验 + 库存判断 + DECR + SADD）
    Redis-->>后端: 1（扣减成功）
    后端->>Redis: SET result=0；LPUSH miaosha:queue
    后端-->>前端: 200 已进入排队
    消费者->>Redis: BRPOP miaosha:queue
    消费者->>MySQL: 事务：stock_count-1（>0）+ order_info + miaosha_order
    消费者->>Redis: SET result=1 + orderId
    loop 每 500ms 轮询
        前端->>后端: GET /api/miaosha/result
        后端->>Redis: GET result
        后端-->>前端: status=1 秒杀成功 + orderId
    end
    前端->>后端: POST /api/order/pay（模拟支付）
```

---

## 快速开始

### 环境要求

| 依赖 | 要求 |
| --- | --- |
| 操作系统 | Windows + Git Bash（脚本为 bash） |
| JDK | 21（已配置 `JAVA_HOME`） |
| MySQL | 8.2（默认读取 `D:/mysql-8.2.0-winx64`，可用环境变量 `MYSQL_BASEDIR` 覆盖） |
| Node.js | 18+（仅压测脚本需要） |

> 首次构建会自动从 Maven 中央仓库下载依赖。8080 端口常被其它程序占用，本项目后端默认使用 **8088**。

### 三步启动

```bash
# 1. 启动本地基础设施（只监听 127.0.0.1，数据全部放在 .local/ 下）
bash scripts/setup-infra.sh

# 2. 启动后端（首次会编译并下载依赖）
bash scripts/start-backend.sh

# 3. 打开浏览器
#    http://127.0.0.1:8088
```

`setup-infra.sh` 做了三件事，不会改动你本机已有的 MySQL 数据：

1. 下载 Redis 5.0.14 便携版到 `.local/redis`（端口 6379）
2. 在 `.local/mysql-data` 初始化**项目专用** MySQL 实例（端口 3307，root 空密码）
3. 创建数据库 `miaosha` / `miaosha_test` 并导入 `sql/schema.sql`

### 演示账号

| 账号 | 密码 | 说明 |
| --- | --- | --- |
| `test01` ~ `test100` | `123456` | 普通用户（压测也用它们） |
| `admin` | `admin123` | 管理员，登录后顶部出现「管理后台」 |

也可以直接在登录页注册新账号。

### 体验路径

登录 → 点 iPhone 17 Pro 的「立即抢购」→「立即秒杀」→ 输入图片中的算术题答案（如 `7 + 8 = ?` 填 `15`）→ 秒杀成功弹窗 → 去支付 → 订单页「去支付」→ 状态变为「已支付」。

### 停止服务

```bash
bash scripts/stop-backend.sh   # 停止监听 8088 的后端（按端口定位，不影响其他 Java 程序）
bash scripts/stop-infra.sh     # 停止项目专用 MySQL(3307) 与 Redis(6379)
```

> 也可以打包后直接运行：`cd backend && cmd //c mvnw.cmd -DskipTests package`，再 `java -jar target/miaosha-backend-1.0.0.jar`。

---

## 测试与压测

### 集成测试（JUnit 5）

前置：基础设施已启动。测试使用独立库 `miaosha_test` 与 Redis db 1，不污染开发数据。

```bash
cd backend
./mvnw test          # Git Bash 缺少 /bin/sh 时：cmd //c mvnw.cmd test
```

共 6 个测试，目前 **6/6 通过**：

| 测试 | 验证内容 |
| --- | --- |
| `fullHttpFlow` | 注册 → 登录 → 未登录 401 → 普通用户访问管理端 403 → 错误验证码 1107 且一次性失效 → 正确验证码换 path → 伪造 path 1108 → 秒杀排队 → 轮询成功 → 重复秒杀 1106 → 订单列表 → 支付成功 → 幂等支付 → DB / Redis 库存一致 |
| `concurrentMiaosha_noOversell_noDuplicateOrders` | **库存 50、200 用户同时抢**：恰好 50 人进入排队、150 人售罄；DB 订单 50、去重用户 50、去重订单号 50；DB 与 Redis 库存均为 0 |
| `sameUserConcurrent_onlyOneOrder` | **同一用户 30 线程并发**：只成功 1 单，29 次重复秒杀（1106），库存只减 1 |
| `timeoutOrder_cancelledAndStockRestored` | 超时订单取消：状态 0→2、DB / Redis 库存回补、已购标记移除、取消订单不可支付、释放资格后可重新抢购 |
| `redisStockKeyLost_autoRecovery` | 模拟 Redis 重启（删库存 / 已购 key）：自动从 DB 回填库存并重建已购集合，重复下单仍被拦截 |
| `captchaEndpoint_rateLimited` | 开启限流后，同一 IP 5 秒内第 21 次验证码请求返回 1109 |

### 并发压测

```bash
# 终端 A：后端以压测模式启动（关闭验证码与限流）
bash scripts/start-backend.sh --bench

# 终端 B：运行压测（自动重置活动库存、准备用户、并发下单并校验结果）
node scripts/stress-test.js --users 500 --stock 100 --goods 1
```

脚本校验的不变量：**成功订单数 == 初始库存**、**订单号唯一（无重复下单）**、**活动剩余库存 == 0（不超卖）**、**所有排队请求均落库**。

**实测结果**（Windows 11 单机，JDK 21 + MySQL 8.2 + Redis 5.0.14，客户端与服务端同机，数据仅供本机参考）：

| 并发用户 | 库存 | 成功订单 | 售罄响应 | `do_miaosha` 吞吐 | 延迟 avg / p95 / p99 | 异步落库 | 结果 |
| ---: | ---: | ---: | ---: | ---: | --- | ---: | :---: |
| 300 | 100 | 100 | 200 | 1270.1 req/s | 87.7 / 133.0 / 141.0 ms | 247 ms | ✅ PASS |
| 500 | 100 | 100 | 400 | 1684.8 req/s | 89.5 / 148.8 / 154.7 ms | 139 ms | ✅ PASS |

压测后 MySQL / Redis 交叉核对（500 用户那轮）：

```text
miaosha_goods.stock_count = 0        miaosha_order 行数 = 100
DISTINCT user_id = 100               DISTINCT order_id = 100
order_info 行数 = 100                Redis stock:1 = 0
Redis bought:1 集合大小 = 100         Redis miaosha:queue 长度 = 0
```

---

## 项目结构

```text
miaosha/
├── README.md
├── docs/
│   ├── design.md              # 核心设计：秒杀链路、Lua 脚本、一致性、补偿、参考对照
│   ├── api.md                 # 接口文档：统一响应、错误码、全部接口示例
│   └── screenshots/           # 界面截图
├── sql/schema.sql             # 5 张表：user / goods / miaosha_goods / order_info / miaosha_order
├── scripts/
│   ├── setup-infra.sh         # 下载便携 Redis + 初始化 / 启动专用 MySQL(3307) + 建库导表
│   ├── stop-infra.sh          # 停止专用 MySQL / Redis
│   ├── start-backend.sh       # 启动后端（--bench 为压测模式）
│   ├── stop-backend.sh        # 按端口停止后端（8088）
│   └── stress-test.js         # 零依赖并发压测脚本
└── backend/
    ├── pom.xml  mvnw  mvnw.cmd  .mvn/
    └── src/
        ├── main/java/com/miaosha/
        │   ├── annotation/    # @AccessLimit
        │   ├── common/        # Result、ResultCode、异常处理、UserContext、RedisHelper
        │   ├── config/        # AppProperties、LuaScripts、MybatisPlusConfig、WebMvcConfig
        │   ├── controller/    # Auth / Goods / Miaosha / Order / Admin
        │   ├── dto/ entity/ mapper/ vo/
        │   ├── interceptor/   # AuthInterceptor、AccessLimitInterceptor
        │   ├── mq/            # MiaoshaMessage、MiaoshaConsumer（BRPOP 消费 + 补偿）
        │   ├── service/       # Auth / Goods / Miaosha / Order / Admin / LocalSoldOutCache
        │   ├── task/          # DataInitializer、StockPreheatRunner、OrderTimeoutTask
        │   └── util/          # RedisKeys、PasswordUtil、CaptchaUtil
        ├── main/resources/
        │   ├── application.yml  application-test.yml
        │   ├── lua/           # stock_deduct.lua、stock_restore.lua、rate_limit.lua
        │   └── static/        # 5 个 HTML 页面 + css/ js/ img/ fonts/
        └── test/java/com/miaosha/   # MiaoshaIntegrationTest、AccessLimitTest
```

---

## 核心设计

三句话版本：

1. **拦截**：验证码 → 隐藏秒杀地址 → 接口限流，把脚本和无效流量挡在 Redis 之外；
2. **预减**：一段 Lua 脚本在 Redis 里原子完成「已购校验 + 库存判断 + 扣减 + 标记已购」；
3. **异步落库**：Redis List 排队，消费者在事务中做数据库乐观扣库存 + 建订单，唯一索引兜底，失败回补。

### 三层防超卖

| 层级 | 位置 | 作用 |
| --- | --- | --- |
| 第一层 | Redis `stock_deduct.lua` | 原子预减库存并标记已购，拦截超量请求与重复请求 |
| 第二层 | MySQL `UPDATE ... WHERE stock_count > 0` | 数据库乐观扣减，最终裁决，保证不超卖 |
| 第三层 | `miaosha_order` 唯一索引 `(user_id, goods_id)` | 防一人多单；冲突时事务回滚并按重复下单处理 |

完整设计（Lua 脚本、消费者补偿矩阵、状态机、Redis 重启自愈、生产化演进）见 **[docs/design.md](docs/design.md)**；全部接口与错误码见 **[docs/api.md](docs/api.md)**。

---

## 配置说明

配置文件：`backend/src/main/resources/application.yml`

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `server.port` | `8088` | 后端端口 |
| `spring.datasource.url` | `jdbc:mysql://127.0.0.1:3307/miaosha...` | 项目专用 MySQL |
| `spring.data.redis.port` | `6379` | 便携 Redis |
| `app.miaosha.captcha-enabled` | `true`（`CAPTCHA_ENABLED`） | 图形验证码开关，压测时关闭 |
| `app.miaosha.rate-limit-enabled` | `true`（`RATE_LIMIT_ENABLED`） | 接口限流开关，压测时关闭 |
| `app.miaosha.consumer-threads` | `4` | 异步下单消费者线程数 |
| `app.miaosha.path-ttl-seconds` | `60` | 隐藏秒杀地址有效期 |
| `app.miaosha.captcha-ttl-seconds` | `120` | 验证码有效期（一次性消费） |
| `app.miaosha.result-ttl-seconds` | `600` | 秒杀结果缓存有效期 |
| `app.order.timeout-minutes` | `30`（`ORDER_TIMEOUT_MINUTES`） | 未支付订单超时取消时间 |
| `app.cache.ttl-seconds` | `60` | 商品 / 秒杀展示缓存 TTL |

---

## 已知边界

- **队列语义**：Redis List 的 `BRPOP` 是「至多一次」消费，若应用在消费中途崩溃，可能丢失一条待处理消息（库存已扣但未建单）；生产环境建议换成 RabbitMQ / Kafka 手动 ack，或增加本地消息表与对账补偿。
- **单机演示架构**：验证码、隐藏 path、内存售罄标记都是单实例语义；水平扩展时内存标记需改为广播失效，限流与库存 Lua 天然支持多实例共享。
- **展示缓存**：TTL 60 秒 + 管理端变更主动失效；活动状态、倒计时、实时库存每次请求实时计算，不会因缓存延迟。
- **生产化建议**（MQ 可靠性、Redis Sentinel / Cluster、网关层限流、行为验证码、HTTPS、低权限 DB 账号等）详见 `docs/design.md` 第 6 节。

---

## 设计参考

开发前实际检索并阅读了以下开源项目与指南：

| 项目 / 指南 | 借鉴内容 |
| --- | --- |
| [qiurunze123/miaosha](https://github.com/qiurunze123/miaosha) | 整体骨架：隐藏秒杀地址、图形验证码、`@AccessLimit` 限流、本地内存售罄标记、Redis 预减库存、异步下单、`/result` 轮询 |
| [qqxx6661/miaosha](https://github.com/qqxx6661/miaosha) | 教程思路：防超卖、接口隐藏、单用户限频、订单异步处理 |
| [Grootzz/seckill](https://github.com/Grootzz/seckill) | 缓存预热、重置接口（便于压测）、防刷 |
| [daydreamdev/seconds-kill](https://github.com/daydreamdev/seconds-kill) | 乐观锁 + 缓存 + 限流 + 异步 |
| [MaJesTySA/miaosha_Shop](https://github.com/MaJesTySA/miaosha_Shop) | 商品 / 秒杀 / 订单模块划分 |
| 许令波《秒杀系统架构优化思路》 | 分层过滤、缓存预热、异步化、限流防刷 |

**在参考项目基础上的改进**

- Redis Lua 把「已购校验 + 库存判断 + 扣减 + 标记已购」合成原子操作，修复参考实现用非原子 `DECR` 的竞态
- 用 Redis List（`LPUSH` + `BRPOP`）替代 RabbitMQ，零额外中间件、本地可跑
- DB 乐观扣减 + 唯一索引兜底，消费失败自动回补 Redis 库存与已购标记
- Redis 库存 key 丢失时自动从 DB 回填库存并按 DB 订单重建已购集合
- 前端界面采用「LOT · 限时拍卖」白底视觉（参考 [anthropics/skills · frontend-design](https://github.com/anthropics/skills/tree/main/skills/frontend-design)、[no-slop-ui](https://github.com/LeoStehlik/no-slop-ui) 等设计 skill 的原则）

**前端字体**：Bebas Neue，SIL Open Font License 1.1，许可证见 `backend/src/main/resources/static/fonts/OFL.txt`。
