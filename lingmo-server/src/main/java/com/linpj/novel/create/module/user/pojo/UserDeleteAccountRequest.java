package com.linpj.novel.create.module.user.pojo;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.linpj.novel.create.common.utils.StrictStringDeserializer;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serializable;

/**
 * 账号注销请求（C5）：须以当前密码确认身份后才执行匿名化注销。
 *
 * @author HL
 */
@Data
public class UserDeleteAccountRequest implements Serializable {
    /** 密码 */
    @NotNull(message = "密码不能为空")
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String password;
}
