package com.linpj.novel.create.module.book.pojo;

import lombok.Data;

import java.io.Serializable;

/**
 * @author HL
 */
@Data
public class BookShelfAddRequest implements Serializable {
    /** 书籍ID */
    private Long bookId;
    /** 用户ID */
    private Long userId;
}
