package com.linpj.novel.create.module.book.pojo;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.linpj.novel.create.common.utils.StrictStringDeserializer;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serializable;

/**
 * 批注同步请求（C4）：clientId 为本地 uuid（幂等键），quote/note 为严格字符串。
 *
 * @author HL
 */
@Data
public class AnnotationUpsertRequest implements Serializable {
    /** 客户端ID */
    @NotNull(message = "标注标识不能为空")
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String clientId;

    /** 章节ID */
    private Long chapterId;

    /** 引用 */
    @NotNull(message = "标注引用不能为空")
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String quote;

    /** 备注 */
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String note;
}
