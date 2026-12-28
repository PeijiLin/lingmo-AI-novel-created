package com.linpj.novel.create.module.book.pojo;

import lombok.Data;

import java.io.Serializable;

/**
 * 云端阅读进度（C4）：时间均为 epoch 毫秒（finishedAt 未读完时为 null），
 * 前端按 updatedAt 与本地条目取新合并。
 *
 * @author HL
 */
@Data
public class ReadProgressVo implements Serializable {
    /** 书籍ID */
    private Long bookId;
    /** 章节ID */
    private Long chapterId;
    /** 滚动Y */
    private Long scrollY;
    /** 已结束 */
    private Long finishedAt;
    /** 更新于 */
    private Long updatedAt;
}
