package com.wisebase.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 注册请求
 */
@Data
public class RegisterRequest {

    @NotBlank(message = "用户名不能为空")
    @Size(min = 4, max = 32, message = "用户名长度需在 4~32 之间")
    @Pattern(regexp = "^[a-zA-Z0-9_]+$", message = "用户名只能包含字母、数字和下划线")
    private String username;

    /**
     * SEC-10：密码策略——最少 10 位（旧用户 6~9 位口令仍可登录，仅约束新注册）；
     * 72 字节上限由服务端校验（BCrypt 只取前 72 字节，@Size 按字符数无法覆盖中文场景）
     */
    @NotBlank(message = "密码不能为空")
    @Size(min = 10, max = 64, message = "密码长度需在 10~64 之间")
    private String password;

    @Size(max = 64, message = "昵称长度不能超过 64")
    private String nickname;

    /**
     * 租户名称：为空时自动创建默认租户（个人版），
     * 传入时表示加入/创建该租户。
     */
    @Size(max = 64, message = "租户名称长度不能超过 64")
    private String tenantName;
}
