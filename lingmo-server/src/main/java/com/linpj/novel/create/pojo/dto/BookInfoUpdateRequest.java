package com.linpj.novel.create.pojo.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 作品信息更新请求（A2：书籍编辑）
 * bookName 必填；bookDesc 空串表示清空简介；workDirection 空白表示不变更。
 * @author HL
 */
@Data
public class BookInfoUpdateRequest implements Serializable {

    /**
     * 作品 ID（必填）
     */
    private Long bookId;

    /**
     * 书名（必填，trim 后 1-100 字，对齐创建口径）
     */
    private String bookName;

    /**
     * 简介（≤5000 字；null 视为清空）
     */
    private String bookDesc;

    /**
     * 作品方向（空白表示不变更，非空白时 trim 后 ≤20 字）
     */
    private String workDirection;
}
