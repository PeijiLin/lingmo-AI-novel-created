package com.linpj.novel.create.common.exception;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局异常处理器
 * @author HL
 */
@RestControllerAdvice
@Slf4j
public class ExceptionHandler {
    /** 业务异常处理器 */
    @org.springframework.web.bind.annotation.ExceptionHandler(BusinessException.class)
    public BaseResponse<?> BusinessExceptionHandler(BusinessException e) {
        log.error("BusinessException", e);
        return ResultUtils.error(e.getCode(),e.getMessage());
    }

    /** 业务异常处理器 */
    @org.springframework.web.bind.annotation.ExceptionHandler(RuntimeException.class)
    public BaseResponse<?> BusinessExceptionHandler(RuntimeException e) {
        // 未知异常一律脱敏：上游/DB/框架原文（SQL、约束名、堆栈语义）只进日志，绝不回给客户端
        log.error("RuntimeException", e);
        return ResultUtils.error(ErrorCode.SYSTEM_ERROR, "系统异常，请稍后重试");
    }

    /** 参数类型不匹配（如 path/query 传非数字 id）：参数错误，且不回显转换内部细节 */
    @org.springframework.web.bind.annotation.ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public BaseResponse<?> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        log.warn("参数类型不匹配: {}", e.getMessage());
        return ResultUtils.error(ErrorCode.PARAMS_ERROR, "请求参数类型错误");
    }

    /** 数据完整性冲突（唯一/检查约束等）：参数错误，且不回显 SQL 细节 */
    @org.springframework.web.bind.annotation.ExceptionHandler(DataIntegrityViolationException.class)
    public BaseResponse<?> handleDataIntegrity(DataIntegrityViolationException e) {
        log.warn("数据完整性冲突: {}", e.getMessage());
        return ResultUtils.error(ErrorCode.PARAMS_ERROR, "请求参数不合法");
    }

    /** @Valid 校验失败：参数错误信封，msg 取首个字段的约束文案（字段级白话提示，不回显提交值） */
    @org.springframework.web.bind.annotation.ExceptionHandler(MethodArgumentNotValidException.class)
    public BaseResponse<?> handleValidation(MethodArgumentNotValidException e) {
        var first = e.getBindingResult().getFieldError();
        String msg = first == null ? "请求参数校验失败" : first.getDefaultMessage();
        log.warn("参数校验失败: field={}, msg={}", first == null ? "?" : first.getField(), msg);
        return ResultUtils.error(ErrorCode.PARAMS_ERROR, msg == null ? "请求参数校验失败" : msg);
    }

    /** 请求体 JSON 语法/类型错误：参数错误，且不回显反序列化内部细节 */
    @org.springframework.web.bind.annotation.ExceptionHandler(HttpMessageNotReadableException.class)
    public BaseResponse<?> handleNotReadable(HttpMessageNotReadableException e) {
        log.warn("请求体解析失败: {}", e.getMessage());
        return ResultUtils.error(ErrorCode.PARAMS_ERROR, "请求体格式错误");
    }

    /** 缺少必填请求参数：统一参数错误信封（避免裸 400 页面，前端按 code 稳定提示） */
    @org.springframework.web.bind.annotation.ExceptionHandler(MissingServletRequestParameterException.class)
    public BaseResponse<?> handleMissingParam(MissingServletRequestParameterException e) {
        log.warn("缺少必填参数: {}", e.getParameterName());
        return ResultUtils.error(ErrorCode.PARAMS_ERROR, "缺少必填参数: " + e.getParameterName());
    }

    /** 不支持的请求方法：统一参数错误信封（避免裸 405 页面） */
    @org.springframework.web.bind.annotation.ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public BaseResponse<?> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        log.warn("不支持的请求方法: {}", e.getMessage());
        return ResultUtils.error(ErrorCode.PARAMS_ERROR, "不支持的请求方法");
    }

    /** 不支持的媒体类型（如以 text/plain 提交 JSON 接口）：统一参数错误信封 */
    @org.springframework.web.bind.annotation.ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public BaseResponse<?> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException e) {
        log.warn("不支持的媒体类型: {}", e.getMessage());
        return ResultUtils.error(ErrorCode.PARAMS_ERROR, "请求体格式错误");
    }

    /**
     * 无匹配处理器的路径（如整书功能整体未启用时控制器未装配）：统一 40400 信封，
     * 前端据此识别"整书未开启"等业务级不存在，而不是解析裸 404 响应体失败。
     */
    @org.springframework.web.bind.annotation.ExceptionHandler(NoResourceFoundException.class)
    public BaseResponse<?> handleNoResource(NoResourceFoundException e) {
        log.warn("请求路径不存在: {}", e.getResourcePath());
        return ResultUtils.error(ErrorCode.NOT_FOUND_ERROR, "请求数据不存在");
    }

    /**
     * 上传超限：长度已知时由 {@code UploadSizeGuardFilter} 先行拒绝；分块传输无 Content-Length
     * 时由此处兜底，统一返回参数错误（40000）而不是系统异常，前端才能稳定提示。
     */
    @org.springframework.web.bind.annotation.ExceptionHandler(MaxUploadSizeExceededException.class)
    public BaseResponse<?> handleMaxSizeException(MaxUploadSizeExceededException exc) {
        log.warn("上传请求超过 multipart 上限: {}", exc.getMessage());
        return ResultUtils.error(ErrorCode.PARAMS_ERROR, "上传文件过大，请压缩后重试");
    }
}
