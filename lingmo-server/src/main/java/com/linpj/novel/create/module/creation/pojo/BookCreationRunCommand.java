package com.linpj.novel.create.module.creation.pojo;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.linpj.novel.create.common.utils.JsonbTypeHandler;
import lombok.Data;

import java.io.Serializable;

/** 书籍创建运行命令类 */
@TableName(value = "book_creation_run_command", autoResultMap = true)
@Data
public class BookCreationRunCommand implements Serializable {

    /** 运行ID */
    private Long runId;

    /** expected版本 */
    private Long expectedVersion;

    /** 命令指纹 */
    private String commandFingerprint;

    /** 采纳结果 */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Object adoptionResult;
}
