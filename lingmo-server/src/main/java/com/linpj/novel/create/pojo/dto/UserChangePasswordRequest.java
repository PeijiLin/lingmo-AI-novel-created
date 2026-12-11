package com.linpj.novel.create.pojo.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.linpj.novel.create.utils.StrictStringDeserializer;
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
    @NotNull
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String oldPassword;
    @NotNull
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String newPassword;
    @NotNull
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String checkPassword;
}
