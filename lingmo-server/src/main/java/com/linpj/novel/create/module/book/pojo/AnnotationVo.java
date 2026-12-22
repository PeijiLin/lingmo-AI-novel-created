package com.linpj.novel.create.module.book.pojo;

import lombok.Data;

import java.io.Serializable;

/**
 * 云端批注（C4）：createdAt 为 epoch 毫秒，与本地 Annotation 的 id（clientId)/createdAt 对齐合并。
 *
 * @author HL
 */
@Data
public class AnnotationVo implements Serializable {
    private String clientId;
    private Long bookId;
    private Long chapterId;
    private String quote;
    private String note;
    private Long createdAt;
}
