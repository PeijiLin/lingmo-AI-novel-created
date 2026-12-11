package com.linpj.novel.create.pojo.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.linpj.novel.create.utils.StrictStringDeserializer;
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
    @NotNull
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String clientId;

    private Long chapterId;

    @NotNull
    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String quote;

    @JsonDeserialize(using = StrictStringDeserializer.class)
    private String note;
}
