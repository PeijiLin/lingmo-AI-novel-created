package com.linpj.novel.create.module.book.pojo;

import lombok.Data;

import java.io.Serializable;

/**
 * 新建作品请求
 * @author HL
 */
@Data
public class BookCreateRequest implements Serializable {

    /**
     * 书籍名称
     */
    private String bookName;

    /**
     * 书籍描述
     */
    private String bookDesc;

    /**
     * 作品方向（男频 / 女频 / 自定义，如自由文本）
     */
    private String workDirection;

    /**
     * 作者ID（可选：缺省时由服务端从当前登录用户自动关联/创建作者）
     */
    private Long authorId;

    /**
     * 分类 ID（B3，可选）：非空且为正时从分类库解析并落 categoryId/categoryName，
     * 作品方向以分类所属方向为准；缺省/null/0 表示不分类。
     */
    private Long categoryId;

    /**
     * 作品标签（B5，可选）：每项 trim 后 1-20 字、最多 10 个，重复自动去重；缺省表示无标签。
     */
    private java.util.List<String> tags;
}