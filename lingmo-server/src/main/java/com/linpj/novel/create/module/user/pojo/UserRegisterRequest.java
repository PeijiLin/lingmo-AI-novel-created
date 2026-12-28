package com.linpj.novel.create.module.user.pojo;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.linpj.novel.create.common.utils.StrictStringDeserializer;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serializable;

/**
 * @author HL
 */
@Data
public class UserRegisterRequest implements Serializable {
    /** 账户 */
    @NotNull(message = "账号不能为空")
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String account;
    /** 密码 */
    @NotNull(message = "密码不能为空")
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String password;
    /** 检查密码 */
    @NotNull(message = "确认密码不能为空")
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String checkPassword;
}
