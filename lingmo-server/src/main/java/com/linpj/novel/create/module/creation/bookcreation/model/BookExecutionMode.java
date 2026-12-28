package com.linpj.novel.create.module.creation.bookcreation.model;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;

import java.util.Locale;

/** 书籍执行模式枚举 */
public enum BookExecutionMode {
    WORKFLOW,
    AUTONOMOUS;

    /** 由请求创建 */
    public static BookExecutionMode fromRequest(String value) {
        if (value == null) {
            return WORKFLOW;
        }
        try {
            return valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "整书执行模式必须为 WORKFLOW 或 AUTONOMOUS");
        }
    }
}
