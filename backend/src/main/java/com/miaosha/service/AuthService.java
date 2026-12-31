package com.miaosha.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.miaosha.common.BusinessException;
import com.miaosha.common.ResultCode;
import com.miaosha.common.UserContext;
import com.miaosha.dto.LoginDTO;
import com.miaosha.dto.RegisterDTO;
import com.miaosha.entity.User;
import com.miaosha.mapper.UserMapper;
import com.miaosha.util.PasswordUtil;
import com.miaosha.util.RedisKeys;
import com.miaosha.vo.LoginVO;
import com.miaosha.vo.UserVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    /** 登录 token 有效期（分钟），每次访问滑动续期 */
    public static final long TOKEN_TTL_MINUTES = 30;

    private final UserMapper userMapper;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    @Transactional(rollbackFor = Exception.class)
    public LoginVO register(RegisterDTO dto) {
        Long exists = userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getUsername, dto.getUsername()));
        if (exists != null && exists > 0) {
            throw new BusinessException(ResultCode.USERNAME_EXISTS);
        }
        User user = new User();
        user.setUsername(dto.getUsername());
        String salt = PasswordUtil.newSalt();
        user.setSalt(salt);
        user.setPassword(PasswordUtil.hash(dto.getPassword(), salt));
        user.setPhone(dto.getPhone());
        user.setNickname(StringUtils.hasText(dto.getNickname()) ? dto.getNickname() : dto.getUsername());
        user.setRole(User.ROLE_USER);
        user.setCreateTime(LocalDateTime.now());
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            // 并发注册同名用户：唯一索引兜底
            throw new BusinessException(ResultCode.USERNAME_EXISTS);
        }
        log.info("新用户注册 id={} username={}", user.getId(), user.getUsername());
        return createSession(user);
    }

    public LoginVO login(LoginDTO dto) {
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getUsername, dto.getUsername()));
        if (user == null || !PasswordUtil.matches(dto.getPassword(), user.getSalt(), user.getPassword())) {
            throw new BusinessException(ResultCode.USERNAME_OR_PASSWORD_ERROR);
        }
        return createSession(user);
    }

    public UserVO currentUser() {
        return UserVO.from(UserContext.require());
    }

    public void logout(String token) {
        if (StringUtils.hasText(token)) {
            redisTemplate.delete(RedisKeys.token(token));
        }
    }

    /**
     * 创建登录会话：随机 token -> Redis 保存用户信息（分布式 session 思路，服务端无状态）
     */
    private LoginVO createSession(User user) {
        String token = UUID.randomUUID().toString().replace("-", "");
        try {
            redisTemplate.opsForValue().set(RedisKeys.token(token), objectMapper.writeValueAsString(user),
                    Duration.ofMinutes(TOKEN_TTL_MINUTES));
        } catch (Exception e) {
            log.error("写入登录 token 失败", e);
            throw new BusinessException(ResultCode.SERVER_ERROR);
        }
        return new LoginVO(token, UserVO.from(user));
    }
}
