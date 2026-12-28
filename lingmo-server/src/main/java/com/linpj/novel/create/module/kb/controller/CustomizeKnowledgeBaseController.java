package com.linpj.novel.create.module.kb.controller;

import com.linpj.novel.create.common.constant.BaseResponse;
import com.linpj.novel.create.common.constant.ResultUtils;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.kb.service.CustomizeKnowledgeBaseService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

/**
 * @author HL
 */
@RestController
@RequestMapping("/customizeKnowledgeBase")
public class CustomizeKnowledgeBaseController {
    /** Customize知识基础服务 */
    private final CustomizeKnowledgeBaseService customizeKnowledgeBaseService;

    public CustomizeKnowledgeBaseController(CustomizeKnowledgeBaseService customizeKnowledgeBaseService) {
        this.customizeKnowledgeBaseService = customizeKnowledgeBaseService;
    }

    /**
     * 上传文件到指定知识库
     * 前端以 FormData 传 knowledgeId，文件字段名为 file；兼容历史 multipartFile 字段名与
     * knowledgeBaseId 命名。文件参数必须显式标注字段名：仅靠编译参数名绑定时，
     * 前后端字段名不一致会让全部上传返回参数错误（BUG-01）。
     * @param file 前端字段 file（主）
     * @param multipartFile 历史字段 multipartFile（兜底）
     * @return
     */
    @PostMapping("/upload/file")
    public BaseResponse<Void> uploadFile(@RequestParam(value = "file", required = false) MultipartFile file,
                                         @RequestParam(value = "multipartFile", required = false) MultipartFile multipartFile,
                                         @RequestParam(value = "knowledgeId", required = false) Long knowledgeId,
                                         @RequestParam(value = "knowledgeBaseId", required = false) Long knowledgeBaseId) throws IOException {
        MultipartFile resolved = file != null ? file : multipartFile;
        ThrowsUtils.throwIf(resolved == null, ErrorCode.PARAMS_ERROR);
        Long kbId = knowledgeId != null ? knowledgeId : knowledgeBaseId;
        ThrowsUtils.throwIf(kbId == null, ErrorCode.PARAMS_ERROR, "知识库 id 不能为空");
        customizeKnowledgeBaseService.uploadFile(resolved, kbId);
        return ResultUtils.success();
    }


    /**
     * 上传内容的到指定知识库
     * 前端以 JSON body 传 {knowledgeId, content}；兼容 knowledgeBaseId 命名。
     * @param body
     * @return
     */
    @PostMapping("/upload/content")
    public BaseResponse<Void> uploadContent(@RequestBody Map<String, Object> body) {
        ThrowsUtils.throwIf(body == null, ErrorCode.PARAMS_ERROR);
        Object content = body.get("content");
        Long kbId = toLong(body.get("knowledgeId"));
        if (kbId == null) {
            kbId = toLong(body.get("knowledgeBaseId"));
        }
        ThrowsUtils.throwIf(content == null, ErrorCode.PARAMS_ERROR, "内容不能为空");
        ThrowsUtils.throwIf(kbId == null, ErrorCode.PARAMS_ERROR, "知识库 id 不能为空");
        customizeKnowledgeBaseService.uploadContent(String.valueOf(content), kbId);
        return ResultUtils.success();
    }

    /** 转换为长整数 */
    private Long toLong(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.longValue();
        }
        return Long.valueOf(String.valueOf(value));
    }

}
