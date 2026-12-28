package com.linpj.novel.create.module.book.pojo;

import lombok.Data;

import java.io.Serializable;

/**
 * 阅读进度保存请求（C4）：chapterId 必须属于该书，scrollY 非负（章内滚动像素），
 * finished=true 时服务端盖读完时间（已盖则保留，不回退）。
 *
 * @author HL
 */
@Data
public class ReadProgressPutRequest implements Serializable {
    /** 章节ID */
    private Long chapterId;
    /** 滚动Y */
    private Long scrollY;
    /** 是否已结束 */
    private Boolean finished;
}
