package com.linpj.novel.create.module.book.pojo;

import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * @author HL
 */
@Data
public class BookContentVo implements Serializable {
    /** ID */
    private Long id;

    /**
     *
     */
    private Long chapterId;

    /**
     *
     */
    private String content;
    /** 创建时间 */
    private Date createTime;
}
