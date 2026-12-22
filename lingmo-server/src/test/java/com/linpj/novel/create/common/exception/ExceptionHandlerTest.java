package com.linpj.novel.create.common.exception;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver;

import java.util.Map;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 反序列化失败应作为参数错误返回，且不能回显 Jackson 内部细节。 */
class ExceptionHandlerTest {

    @RestController
    static class Probe {
        @PostMapping("/probe/json")
        public BaseResponse<?> json(@RequestBody Map<String, Object> body) {
            return ResultUtils.success(body);
        }

        @GetMapping("/probe/type/{id}")
        public BaseResponse<?> type(@PathVariable("id") Long id) {
            return ResultUtils.success(id);
        }

        @GetMapping("/probe/runtime")
        public BaseResponse<?> runtime() {
            throw new RuntimeException("ERROR: new row violates check constraint \"chk_age\" PSQLException-caused-by-secret-detail");
        }

        @GetMapping("/probe/integrity")
        public BaseResponse<?> integrity() {
            throw new DataIntegrityViolationException("duplicate key value violates unique constraint \"uk_secret\"");
        }

        @GetMapping("/probe/upload")
        public BaseResponse<?> upload() {
            throw new MaxUploadSizeExceededException(10L * 1024 * 1024);
        }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new Probe())
                .setControllerAdvice(new ExceptionHandler())
                .build();
    }

    @Test
    void malformedJsonReturnsParameterError() throws Exception {
        mvc.perform(post("/probe/json")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("this is not json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()))
                .andExpect(jsonPath("$.msg").value("请求体格式错误"));
    }

    @Test
    void typeMismatchReturnsParameterErrorWithoutInternalDetail() throws Exception {
        mvc.perform(get("/probe/type/abc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()))
                .andExpect(jsonPath("$.msg").value("请求参数类型错误"));
    }

    @Test
    void runtimeExceptionIsSanitized() throws Exception {
        mvc.perform(get("/probe/runtime"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.SYSTEM_ERROR.getCode()))
                .andExpect(jsonPath("$.msg").value("系统异常，请稍后重试"))
                .andExpect(jsonPath("$.msg").value(not(containsString("chk_age"))));
    }

    @Test
    void integrityViolationReturnsParameterErrorWithoutInternalDetail() throws Exception {
        mvc.perform(get("/probe/integrity"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()))
                .andExpect(jsonPath("$.msg").value("请求参数不合法"));
    }

    @Test
    void wrongFieldTypeReturnsParameterError() throws Exception {
        mvc.perform(post("/probe/json")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[\"array-instead-of-object\"]"))
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
    }

    @Test
    void uploadTooLargeReturnsParameterErrorWithFriendlyMessage() throws Exception {
        mvc.perform(get("/probe/upload"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()))
                .andExpect(jsonPath("$.msg").value("上传文件过大，请压缩后重试"));
    }
}
