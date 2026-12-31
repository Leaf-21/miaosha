package com.miaosha.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * SPA（Vue Router history 模式）路由回退：
 * 前端路由直接访问或刷新时转发到 index.html，由前端路由接管渲染。
 * 仅列出前端页面路由，/api/** 与静态资源不受影响。
 */
@Controller
public class SpaForwardController {

    @GetMapping({"/", "/login", "/order", "/admin", "/detail/{goodsId}"})
    public String forward() {
        return "forward:/index.html";
    }
}
