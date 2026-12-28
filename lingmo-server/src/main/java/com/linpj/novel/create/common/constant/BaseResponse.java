package com.linpj.novel.create.common.constant;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.linpj.novel.create.common.context.TraceContext;
import com.linpj.novel.create.common.exception.ErrorCode;
import lombok.Getter;

import java.io.Serializable;
/**
 * @author HL
 */
@Getter
public class BaseResponse<T> implements Serializable {
    /** 编码 */
    private Integer code;
    /** 数据 */
    private T data;
    /** msg */
    private String msg;
    /** 链路追踪 ID（MDC 当前值）；无上下文（如单测/异步）时为 null 且序列化时省略，不改变既有信封形状。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String traceId;

    public BaseResponse() {
        this.traceId = TraceContext.currentTraceId();
    }

    public BaseResponse(int code, T data, String msg) {
        this.code = code;
        this.data = data;
        this.msg = msg;
        this.traceId = TraceContext.currentTraceId();
    }

    public BaseResponse(int code,T data) {
        this(code,data,"");
    }

    public BaseResponse(ErrorCode errorCode) {
        this(errorCode.getCode(),null,errorCode.getMessage());
    }
}
