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
    /** 客户端ID */
    private String clientId;
    /** 书籍ID */
    private Long bookId;
    /** 章节ID */
    private Long chapterId;
    /** 引用 */
    private String quote;
    /** 备注 */
    private String note;
    /** 创建于 */
    private Long createdAt;
}
