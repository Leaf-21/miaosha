package com.miaosha.util;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 算术图形验证码：生成 "3 + 5 = ?" 形式的 PNG 图片（Base64 Data URL），答案存 Redis 一次性校验
 */
public final class CaptchaUtil {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int WIDTH = 140;
    private static final int HEIGHT = 44;

    private CaptchaUtil() {
    }

    public record Captcha(String text, String answer) {
    }

    public static Captcha generate() {
        boolean addition = RANDOM.nextBoolean();
        int a = 1 + RANDOM.nextInt(9);
        int b = 1 + RANDOM.nextInt(9);
        if (addition) {
            return new Captcha(a + " + " + b + " = ?", String.valueOf(a + b));
        }
        if (a < b) {
            int t = a;
            a = b;
            b = t;
        }
        return new Captcha(a + " - " + b + " = ?", String.valueOf(a - b));
    }

    /**
     * 把算式渲染为 PNG 并返回 data:image/png;base64,... 字符串
     */
    public static String toPngDataUrl(String text) {
        try {
            BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            // 渐变背景
            g.setPaint(new java.awt.GradientPaint(0, 0, new Color(238, 244, 255),
                    WIDTH, HEIGHT, new Color(214, 228, 255)));
            g.fillRect(0, 0, WIDTH, HEIGHT);

            // 干扰线
            for (int i = 0; i < 5; i++) {
                g.setColor(randomColor(150, 220));
                g.setStroke(new BasicStroke(1.2f + RANDOM.nextFloat()));
                g.drawLine(RANDOM.nextInt(WIDTH), RANDOM.nextInt(HEIGHT),
                        RANDOM.nextInt(WIDTH), RANDOM.nextInt(HEIGHT));
            }
            // 噪点
            for (int i = 0; i < 40; i++) {
                g.setColor(randomColor(150, 220));
                g.fillOval(RANDOM.nextInt(WIDTH), RANDOM.nextInt(HEIGHT), 2, 2);
            }

            // 逐个字符绘制，带轻微旋转与上下偏移
            Font font = new Font(Font.SANS_SERIF, Font.BOLD, 27);
            g.setFont(font);
            int charWidth = WIDTH / Math.max(1, text.length());
            for (int i = 0; i < text.length(); i++) {
                String ch = String.valueOf(text.charAt(i));
                AffineTransform saved = g.getTransform();
                int x = 8 + i * charWidth + RANDOM.nextInt(3);
                int y = 31 + RANDOM.nextInt(5) - 2;
                double angle = (RANDOM.nextDouble() - 0.5) * 0.5;
                g.rotate(angle, x + charWidth / 2.0, y);
                g.setColor(new Color(20 + RANDOM.nextInt(80), 40 + RANDOM.nextInt(90), 120 + RANDOM.nextInt(100)));
                g.drawString(ch, x, y);
                g.setTransform(saved);
            }
            g.dispose();

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException("生成验证码图片失败", e);
        }
    }

    private static Color randomColor(int min, int max) {
        int range = max - min;
        return new Color(min + RANDOM.nextInt(range), min + RANDOM.nextInt(range), min + RANDOM.nextInt(range));
    }
}
