package com.miaosha.vo;

import com.miaosha.entity.User;
import lombok.Data;

@Data
public class UserVO {

    private Long id;
    private String username;
    private String nickname;
    private String phone;
    private Integer role;

    public static UserVO from(User user) {
        UserVO vo = new UserVO();
        vo.id = user.getId();
        vo.username = user.getUsername();
        vo.nickname = user.getNickname();
        vo.phone = user.getPhone();
        vo.role = user.getRole();
        return vo;
    }
}
