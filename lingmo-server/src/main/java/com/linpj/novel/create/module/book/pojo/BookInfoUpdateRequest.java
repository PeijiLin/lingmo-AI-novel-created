package com.linpj.novel.create.module.book.pojo;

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

    /**
     * 完结标记（B2，null 表示不变更）：0=连载中 1=已完结，其他取值拒绝。
     */
    private Integer bookStatus;

    /**
     * 分类（B3）：null 不变更；正数设为该分类（须存在，方向以分类为准）；0 清空分类。
     */
    private Long categoryId;

    /**
     * 作品标签（B5）：null 不变更；空列表清空；非空须过长度（≤20 字）与数量（≤10）校验。
     */
    private java.util.List<String> tags;
}
