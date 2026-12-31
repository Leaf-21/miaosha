package com.miaosha.controller;

import com.miaosha.annotation.AccessLimit;
import com.miaosha.common.Result;
import com.miaosha.dto.LoginDTO;
import com.miaosha.dto.RegisterDTO;
import com.miaosha.interceptor.AuthInterceptor;
import com.miaosha.service.AuthService;
import com.miaosha.vo.LoginVO;
import com.miaosha.vo.UserVO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @AccessLimit(seconds = 10, maxCount = 10, needLogin = false)
    @PostMapping("/register")
    public Result<LoginVO> register(@Valid @RequestBody RegisterDTO dto) {
        return Result.ok(authService.register(dto));
    }

    @AccessLimit(seconds = 10, maxCount = 30, needLogin = false)
    @PostMapping("/login")
    public Result<LoginVO> login(@Valid @RequestBody LoginDTO dto) {
        return Result.ok(authService.login(dto));
    }

    @GetMapping("/me")
    public Result<UserVO> me() {
        return Result.ok(authService.currentUser());
    }

    @PostMapping("/logout")
    public Result<Void> logout(HttpServletRequest request) {
        authService.logout(AuthInterceptor.resolveToken(request));
        return Result.ok();
    }
}
