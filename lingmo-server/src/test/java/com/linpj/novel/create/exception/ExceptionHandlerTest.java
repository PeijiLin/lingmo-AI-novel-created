package com.linpj.novel.create.exception;

import com.linpj.novel.create.constant.BaseResponse;
import com.linpj.novel.create.constant.ResultUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver;

import java.util.Map;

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
    void wrongFieldTypeReturnsParameterError() throws Exception {
        mvc.perform(post("/probe/json")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[\"array-instead-of-object\"]"))
                .andExpect(jsonPath("$.code").value(ErrorCode.PARAMS_ERROR.getCode()));
    }
}
