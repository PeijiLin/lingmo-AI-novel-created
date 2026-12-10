package com.linpj.novel.create.pojo.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.linpj.novel.create.utils.StrictStringDeserializer;
import lombok.Data;
import java.io.Serializable;


/**
 * @author HL
 */
@Data
public class UserLoginRequest implements Serializable {
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String account;
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String password;
}