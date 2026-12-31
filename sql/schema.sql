-- 秒杀系统表结构（MySQL 8.x，utf8mb4）
-- 说明：重复执行安全（CREATE TABLE IF NOT EXISTS）
-- 库存模型：双字段（with_hold_quantity 预扣余量 + remain_quantity 实际剩余），另以 stock_flow 记录每次库存变动

CREATE TABLE IF NOT EXISTS `user` (
  `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '用户ID',
  `username`    VARCHAR(64)  NOT NULL COMMENT '登录名',
  `password`    VARCHAR(128) NOT NULL COMMENT '加盐 SHA-256 密码',
  `salt`        VARCHAR(32)  NOT NULL COMMENT '密码盐',
  `phone`       VARCHAR(20)  DEFAULT NULL COMMENT '手机号',
  `nickname`    VARCHAR(64)  DEFAULT NULL COMMENT '昵称',
  `role`        TINYINT      NOT NULL DEFAULT 0 COMMENT '0-普通用户 1-管理员',
  `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '注册时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_username` (`username`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '用户表';

CREATE TABLE IF NOT EXISTS `goods` (
  `id`           BIGINT        NOT NULL AUTO_INCREMENT COMMENT '商品ID',
  `goods_name`   VARCHAR(128)  NOT NULL COMMENT '商品名称',
  `goods_title`  VARCHAR(255)  DEFAULT NULL COMMENT '商品标题',
  `goods_img`    VARCHAR(255)  DEFAULT NULL COMMENT '商品图片',
  `goods_detail` TEXT          COMMENT '商品详情',
  `goods_price`  DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '原价',
  `goods_stock`  INT           NOT NULL DEFAULT 0 COMMENT '总库存（展示用）',
  `create_time`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '商品表';

CREATE TABLE IF NOT EXISTS `miaosha_goods` (
  `id`                 BIGINT        NOT NULL AUTO_INCREMENT COMMENT '秒杀活动ID',
  `goods_id`           BIGINT        NOT NULL COMMENT '商品ID',
  `miaosha_price`      DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '秒杀价',
  `total_stock`        INT           NOT NULL DEFAULT 0 COMMENT '活动总库存',
  `with_hold_quantity` INT           NOT NULL DEFAULT 0 COMMENT '预扣库存余量：由 Redis 预扣 + DB 条件更新维护（下单预扣 -1、超时取消 +1），DB 侧防超卖条件即 with_hold_quantity > 0',
  `remain_quantity`    INT           NOT NULL DEFAULT 0 COMMENT '实际剩余库存：支付成交时 -1、已支付订单取消/退款时回写 +1（成交口径，恒有 with_hold_quantity <= remain_quantity）',
  `start_date`         DATETIME      NOT NULL COMMENT '秒杀开始时间',
  `end_date`           DATETIME      NOT NULL COMMENT '秒杀结束时间',
  `create_time`        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_goods_id` (`goods_id`),
  KEY `idx_date` (`start_date`, `end_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '秒杀活动表（一个商品同一时间只有一个活动；双字段库存模型）';

CREATE TABLE IF NOT EXISTS `order_info` (
  `id`            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '订单ID',
  `user_id`       BIGINT        NOT NULL COMMENT '用户ID',
  `goods_id`      BIGINT        NOT NULL COMMENT '商品ID',
  `goods_name`    VARCHAR(128)  NOT NULL COMMENT '商品名称快照',
  `goods_count`   INT           NOT NULL DEFAULT 1 COMMENT '购买数量',
  `goods_price`   DECIMAL(10,2) NOT NULL COMMENT '成交单价（秒杀价）',
  `order_channel` TINYINT       NOT NULL DEFAULT 1 COMMENT '下单渠道 1-PC',
  `status`        TINYINT       NOT NULL DEFAULT 0 COMMENT '0-待支付 1-已支付 2-已取消(超时)',
  `create_date`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下单时间',
  `pay_date`      DATETIME      DEFAULT NULL COMMENT '支付时间',
  PRIMARY KEY (`id`),
  KEY `idx_user` (`user_id`),
  KEY `idx_goods_status` (`goods_id`, `status`),
  KEY `idx_status_create` (`status`, `create_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '订单表（状态机：待支付 -> 已支付 / 已取消，均用条件更新推进）';

CREATE TABLE IF NOT EXISTS `miaosha_order` (
  `id`          BIGINT   NOT NULL AUTO_INCREMENT COMMENT '秒杀订单ID',
  `user_id`     BIGINT   NOT NULL COMMENT '用户ID',
  `order_id`    BIGINT   NOT NULL COMMENT '订单ID',
  `goods_id`    BIGINT   NOT NULL COMMENT '商品ID',
  `create_date` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下单时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_goods` (`user_id`, `goods_id`) COMMENT '防重复秒杀：同一用户同一商品只能下一单',
  KEY `idx_order` (`order_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '秒杀订单表（一笔预扣对应一条记录，超时取消时删除以释放资格）';

CREATE TABLE IF NOT EXISTS `stock_flow` (
  `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '流水ID',
  `biz_type`      VARCHAR(16)  NOT NULL COMMENT '业务类型：HOLD 秒杀预扣 / RELEASE 超时释放 / PAY 支付成交 / REPAIR 对账修复',
  `biz_id`        VARCHAR(96)  NOT NULL COMMENT '业务幂等键：HOLD=活动ID:商品ID:用户ID，RELEASE/PAY=订单ID，REPAIR=唯一编号',
  `activity_id`   BIGINT       NOT NULL COMMENT '秒杀活动ID',
  `goods_id`      BIGINT       NOT NULL COMMENT '商品ID',
  `user_id`       BIGINT       DEFAULT NULL COMMENT '用户ID（REPAIR 可为空）',
  `order_id`      BIGINT       DEFAULT NULL COMMENT '订单ID（PAY / RELEASE 时记录）',
  `action`        VARCHAR(16)  NOT NULL COMMENT '动作：DEDUCT 预扣 / RELEASE 释放 / PAY 成交 / REPAIR 修复',
  `quantity`      INT          NOT NULL DEFAULT 1 COMMENT '变动数量',
  `before_hold`   INT          NOT NULL COMMENT '变动前 with_hold_quantity（REPAIR 时为修复前 Redis 库存，-1 表示 Redis key 缺失）',
  `after_hold`    INT          NOT NULL COMMENT '变动后 with_hold_quantity（REPAIR 时为修复后写入 Redis 的库存）',
  `before_remain` INT          NOT NULL COMMENT '变动前 remain_quantity',
  `after_remain`  INT          NOT NULL COMMENT '变动后 remain_quantity',
  `remark`        VARCHAR(255) DEFAULT NULL COMMENT '备注',
  `create_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_biz` (`biz_type`, `biz_id`) COMMENT '业务幂等键唯一索引：重复消息只生效一次',
  KEY `idx_goods_time` (`goods_id`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '库存流水表：记录每次库存变动的业务单号、动作、变动数量与前后库存，幂等留痕';
