package com.linpj.novel.create.module.user.pojo;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.linpj.novel.create.common.utils.StrictStringDeserializer;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serializable;

/**
 * 登录态修改密码请求（A6）：旧密码须验证通过，新密码强度对齐注册规则（6-64 位）。
 * 字段一律严格字符串反序列化（数字型 JSON 值直接拒绝，与注册 DTO 同款防绕过）。
 *
 * @author HL
 */
@Data
public class UserChangePasswordRequest implements Serializable {
    /** old密码 */
    @NotNull(message = "旧密码不能为空")
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String oldPassword;
    /** 新建密码 */
    @NotNull(message = "新密码不能为空")
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String newPassword;
    /** 检查密码 */
    @NotNull(message = "确认密码不能为空")
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String checkPassword;
}
