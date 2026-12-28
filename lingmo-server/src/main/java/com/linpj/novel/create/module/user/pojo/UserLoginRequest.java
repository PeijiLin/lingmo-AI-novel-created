package com.linpj.novel.create.module.user.pojo;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.linpj.novel.create.common.utils.StrictStringDeserializer;
import lombok.Data;
import java.io.Serializable;


/**
 * @author HL
 */
@Data
public class UserLoginRequest implements Serializable {
    /** 账户 */
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String account;
    /** 密码 */
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String password;
}