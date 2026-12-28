package com.linpj.novel.create.module.book.pojo;

import com.linpj.novel.create.common.dto.PageRequest;
import lombok.Data;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.domain.Sort;

import java.io.Serializable;

/** 书籍页面请求类 */
@Getter
public class BookPageRequest extends PageRequest implements Serializable {
    /**
     * 作品方向（男频 / 女频 / 自定义）
     */
    private String workDirection;

    /**
     * 分类ID
     */
    private Long categoryId;

    /**
     * 标签筛选（B5）：按标签文本精确匹配（含转义），空白表示不筛选
     */
    @Setter
    private String tag;

    /**
     * 排序模式（T8）：LATEST 最新 / HOTTEST 最热（阅读量）/ WORD_COUNT 字数最多；
     * 空或非法值由服务层归一为 LATEST（白名单，禁止直拼 SQL）。
     * 命名避开父类 PageRequest.sort(Boolean)。
     */
    @Setter
    private String sortMode;

}
