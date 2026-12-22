package com.linpj.novel.create.module.book.pojo;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * @author HL
 */
@Data
public class CreateBookAddRequest implements Serializable {
    /**
     *
     */
    private Long bookId;

    /**
     *
     */
    private String title;

    /**
     *
     */
    private Integer number;

    /**
     *
     */
    private Integer wordCount;

    /**
     * Tiptap JSON 文档或 JSON 字符串
     */
    private Object content;

    /**
     * 章节简介（映射到 create_book.notes，≤200 字）
     */
    private String synopsis;

    /**
     *
     */
    private Long authorId;
}
