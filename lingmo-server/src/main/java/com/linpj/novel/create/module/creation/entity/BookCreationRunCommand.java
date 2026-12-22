package com.linpj.novel.create.module.creation.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.linpj.novel.create.common.utils.JsonbTypeHandler;
import lombok.Data;

import java.io.Serializable;

@TableName(value = "book_creation_run_command", autoResultMap = true)
@Data
public class BookCreationRunCommand implements Serializable {

    private Long runId;

    private Long expectedVersion;

    private String commandFingerprint;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object adoptionResult;
}
