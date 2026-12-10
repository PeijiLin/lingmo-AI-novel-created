package com.linpj.novel.create.pojo.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.linpj.novel.create.utils.StrictStringDeserializer;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serializable;

/**
 * @author HL
 */
@Data
public class UserRegisterRequest implements Serializable {
    @NotNull
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String account;
    @NotNull
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String password;
    @NotNull
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String checkPassword;
}
