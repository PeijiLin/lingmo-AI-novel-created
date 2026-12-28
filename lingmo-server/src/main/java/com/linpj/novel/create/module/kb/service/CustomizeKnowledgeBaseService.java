package com.linpj.novel.create.module.kb.service;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/**
 * @author HL
 */
public interface CustomizeKnowledgeBaseService {
    /** 上传文件 */
    void uploadFile(MultipartFile multipartFile, Long knowledgeBaseId) throws IOException;

    /** 上传内容 */
    void uploadContent(String content, Long knowledgeBaseId);




}
