package com.miaosha.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

@Data
@TableName("`user`")
public class User implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 角色：普通用户 */
    public static final int ROLE_USER = 0;
    /** 角色：管理员 */
    public static final int ROLE_ADMIN = 1;

    @TableId(type = IdType.AUTO)
    private Long id;

    private String username;

    @JsonIgnore
    private String password;

    @JsonIgnore
    private String salt;

    private String phone;

    private String nickname;

    /** 0-普通用户 1-管理员 */
    private Integer role;

    private LocalDateTime createTime;
}
