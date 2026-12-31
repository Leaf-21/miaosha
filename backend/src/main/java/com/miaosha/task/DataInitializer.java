package com.miaosha.task;

import com.miaosha.config.AppProperties;
import com.miaosha.entity.Goods;
import com.miaosha.entity.MiaoshaGoods;
import com.miaosha.entity.User;
import com.miaosha.mapper.GoodsMapper;
import com.miaosha.mapper.MiaoshaGoodsMapper;
import com.miaosha.mapper.UserMapper;
import com.miaosha.util.PasswordUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 空库时自动灌入演示数据（在 StockPreheatRunner 之前执行）：
 * - 用户：admin/admin123（管理员）、test01~test100/123456（压测用普通用户）
 * - 商品 6 个 + 秒杀活动 6 个（进行中 / 即将开始 / 已结束，时间相对启动时刻生成）
 */
@Slf4j
@Component
@Order(1)
@RequiredArgsConstructor
public class DataInitializer implements ApplicationRunner {

    private final AppProperties appProperties;
    private final UserMapper userMapper;
    private final GoodsMapper goodsMapper;
    private final MiaoshaGoodsMapper miaoshaGoodsMapper;

    @Override
    public void run(ApplicationArguments args) {
        if (!appProperties.getInit().isEnabled()) {
            return;
        }
        initUsers();
        initGoodsAndActivities();
    }

    private void initUsers() {
        if (userMapper.selectCount(null) > 0) {
            return;
        }
        userMapper.insert(buildUser("admin", "admin123", "管理员", User.ROLE_ADMIN));
        for (int i = 1; i <= 100; i++) {
            userMapper.insert(buildUser(String.format("test%02d", i), "123456", "测试用户" + i, User.ROLE_USER));
        }
        log.info("已初始化演示用户：admin/admin123（管理员），test01~test100/123456（普通用户）");
    }

    private User buildUser(String username, String rawPassword, String nickname, int role) {
        User user = new User();
        user.setUsername(username);
        String salt = PasswordUtil.newSalt();
        user.setSalt(salt);
        user.setPassword(PasswordUtil.hash(rawPassword, salt));
        user.setNickname(nickname);
        user.setRole(role);
        user.setCreateTime(LocalDateTime.now());
        return user;
    }

    private void initGoodsAndActivities() {
        if (goodsMapper.selectCount(null) > 0) {
            return;
        }
        LocalDateTime now = LocalDateTime.now().withNano(0);

        Goods g1 = insertGoods("iPhone 17 Pro 256G", "A19 Pro 芯片 · 钛金属边框 · 限时秒杀", "/img/goods-1.svg",
                "iPhone 17 Pro 256GB，A19 Pro 芯片，钛金属边框，4800 万像素三摄。秒杀限量 100 台，每人限购 1 件。",
                new BigDecimal("8999.00"), 100);
        Goods g2 = insertGoods("小米 15 Ultra", "徕卡光学四摄 · 骁龙 8 Elite", "/img/goods-2.svg",
                "小米 15 Ultra，徕卡光学四摄系统，骁龙 8 Elite 旗舰平台，6100mAh 大电池。即将开始，敬请期待。",
                new BigDecimal("6499.00"), 50);
        Goods g3 = insertGoods("iPad Air 11 英寸", "M3 芯片 · Liquid 视网膜显示屏", "/img/goods-3.svg",
                "iPad Air 11 英寸，M3 芯片，Liquid 视网膜显示屏，支持 Apple Pencil Pro。本场秒杀已结束。",
                new BigDecimal("4799.00"), 30);
        Goods g4 = insertGoods("AirPods Pro 2", "主动降噪 · USB-C 充电盒", "/img/goods-4.svg",
                "AirPods Pro 第二代，主动降噪能力翻倍，自适应通透模式，USB-C 充电盒。",
                new BigDecimal("1899.00"), 50);
        Goods g5 = insertGoods("机械键盘 K8", "三模连接 · 热插拔轴体 · RGB 背光", "/img/goods-5.svg",
                "87 键机械键盘，支持有线 / 蓝牙 / 2.4G 三模连接，热插拔轴体，全键无冲。",
                new BigDecimal("599.00"), 80);
        Goods g6 = insertGoods("智能运动手表", "双频 GPS · 14 天续航 · 100+ 运动模式", "/img/goods-6.svg",
                "智能运动手表，双频五星 GPS，血氧心率监测，14 天超长续航，支持 100+ 运动模式。",
                new BigDecimal("2499.00"), 60);

        // 进行中
        insertActivity(g1.getId(), new BigDecimal("4999.00"), 100, now.minusHours(1), now.plusDays(7));
        // 即将开始（10 分钟后开始）
        insertActivity(g2.getId(), new BigDecimal("3999.00"), 50, now.plusMinutes(10), now.plusDays(7));
        // 已结束
        insertActivity(g3.getId(), new BigDecimal("2999.00"), 30, now.minusDays(2), now.minusDays(1));
        // 进行中
        insertActivity(g4.getId(), new BigDecimal("899.00"), 50, now.minusHours(2), now.plusDays(3));
        insertActivity(g5.getId(), new BigDecimal("199.00"), 80, now.minusMinutes(30), now.plusDays(5));
        insertActivity(g6.getId(), new BigDecimal("1299.00"), 60, now.minusMinutes(10), now.plusDays(3));
        log.info("已初始化演示商品 6 个、秒杀活动 6 个（进行中 / 即将开始 / 已结束）");
    }

    private Goods insertGoods(String name, String title, String img, String detail, BigDecimal price, int stock) {
        Goods goods = new Goods();
        goods.setGoodsName(name);
        goods.setGoodsTitle(title);
        goods.setGoodsImg(img);
        goods.setGoodsDetail(detail);
        goods.setGoodsPrice(price);
        goods.setGoodsStock(stock);
        goods.setCreateTime(LocalDateTime.now());
        goodsMapper.insert(goods);
        return goods;
    }

    private void insertActivity(Long goodsId, BigDecimal miaoshaPrice, int stock,
                                LocalDateTime start, LocalDateTime end) {
        MiaoshaGoods activity = new MiaoshaGoods();
        activity.setGoodsId(goodsId);
        activity.setMiaoshaPrice(miaoshaPrice);
        activity.setTotalStock(stock);
        activity.setWithHoldQuantity(stock);
        activity.setRemainQuantity(stock);
        activity.setStartDate(start);
        activity.setEndDate(end);
        activity.setCreateTime(LocalDateTime.now());
        miaoshaGoodsMapper.insert(activity);
    }
}
