package com.linpj.novel.create.module.book.pojo;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.linpj.novel.create.common.utils.StrictStringDeserializer;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serializable;

/**
 * 发表评论请求（C2）：内容严格字符串反序列化；score 仅整书评论可填（1-5），
 * chapterId 非空时为章节评论且禁止评分（服务端校验）。
 *
 * @author HL
 */
@Data
public class BookCommentAddRequest implements Serializable {
    /** 内容 */
    @NotNull(message = "评论内容不能为空")
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String content;

    /** 目标发布章节 id（可选，校验须属于该书） */
    private Long chapterId;

    /** 评分 1-5（可选，仅整书评论） */
    private Integer score;
}
