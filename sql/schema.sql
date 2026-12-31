-- 秒杀系统表结构（MySQL 8.x，utf8mb4）
-- 说明：重复执行安全（CREATE TABLE IF NOT EXISTS）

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
  `goods_stock`  INT           NOT NULL DEFAULT 0 COMMENT '总库存',
  `create_time`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '商品表';

CREATE TABLE IF NOT EXISTS `miaosha_goods` (
  `id`            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '秒杀活动ID',
  `goods_id`      BIGINT        NOT NULL COMMENT '商品ID',
  `miaosha_price` DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '秒杀价',
  `stock_count`   INT           NOT NULL DEFAULT 0 COMMENT '剩余库存（下单成功后扣减，取消订单回补）',
  `total_stock`   INT           NOT NULL DEFAULT 0 COMMENT '活动总库存（用于前端进度展示）',
  `start_date`    DATETIME      NOT NULL COMMENT '秒杀开始时间',
  `end_date`      DATETIME      NOT NULL COMMENT '秒杀结束时间',
  `create_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_goods_id` (`goods_id`),
  KEY `idx_date` (`start_date`, `end_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '秒杀活动表（一个商品同一时间只有一个活动）';

CREATE TABLE IF NOT EXISTS `order_info` (
  `id`            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '订单ID',
  `user_id`       BIGINT        NOT NULL COMMENT '用户ID',
  `goods_id`      BIGINT        NOT NULL COMMENT '商品ID',
  `goods_name`    VARCHAR(128)  NOT NULL COMMENT '商品名称快照',
  `goods_count`   INT           NOT NULL DEFAULT 1 COMMENT '购买数量',
  `goods_price`   DECIMAL(10,2) NOT NULL COMMENT '成交单价（秒杀价）',
  `order_channel` TINYINT       NOT NULL DEFAULT 1 COMMENT '下单渠道 1-PC',
  `status`        TINYINT       NOT NULL DEFAULT 0 COMMENT '0-未支付 1-已支付 2-已取消(超时)',
  `create_date`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下单时间',
  `pay_date`      DATETIME      DEFAULT NULL COMMENT '支付时间',
  PRIMARY KEY (`id`),
  KEY `idx_user` (`user_id`),
  KEY `idx_status_create` (`status`, `create_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '订单表';

CREATE TABLE IF NOT EXISTS `miaosha_order` (
  `id`          BIGINT   NOT NULL AUTO_INCREMENT COMMENT '秒杀订单ID',
  `user_id`     BIGINT   NOT NULL COMMENT '用户ID',
  `order_id`    BIGINT   NOT NULL COMMENT '订单ID',
  `goods_id`    BIGINT   NOT NULL COMMENT '商品ID',
  `create_date` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下单时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_goods` (`user_id`, `goods_id`) COMMENT '防重复秒杀：同一用户同一商品只能下一单',
  KEY `idx_order` (`order_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '秒杀订单表';
