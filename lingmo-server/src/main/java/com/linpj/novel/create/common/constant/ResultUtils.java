package com.linpj.novel.create.common.constant;

import com.linpj.novel.create.common.exception.ErrorCode;

/**
 * @author HL
 */
public class ResultUtils {
    /** 成功 */
    public static <T> BaseResponse<T> success(T data, String msg) {
        return new BaseResponse<>(200,data,msg);
    }

    /** 成功 */
    public static <T> BaseResponse<T> success(T data) {
        return new BaseResponse<>(200,data,"OK");
    }
    /** 成功 */
    public static <T> BaseResponse<T> success() {
        return new BaseResponse<>(200,null,"OK");
    }

    /** 错误 */
    public static <T> BaseResponse<T> error(int code, String msg) {
        return new BaseResponse<>(code,null,msg);
    }

    /** 错误 */
    public static <T> BaseResponse<T> error(ErrorCode errorCode) {
        return new BaseResponse<>(errorCode);
    }

    /** 错误 */
    public static <T> BaseResponse<T> error(ErrorCode errorCode, String msg) {
        return new BaseResponse<>(errorCode.getCode(),null,msg);
    }

}
