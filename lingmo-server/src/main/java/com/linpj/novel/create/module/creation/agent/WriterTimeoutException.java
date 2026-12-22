package com.linpj.novel.create.module.creation.agent;

import java.util.concurrent.TimeoutException;

/** Writer 阻塞读取超时：cause 恒为 TimeoutException，供上层归类为可重试 TIMEOUT。 */
public final class WriterTimeoutException extends RuntimeException {

    /** 构造超时异常（cause 必须为 TimeoutException，分类器沿 cause 链识别） */
    public WriterTimeoutException(String message, TimeoutException cause) {
        super(message, cause);
    }
}
