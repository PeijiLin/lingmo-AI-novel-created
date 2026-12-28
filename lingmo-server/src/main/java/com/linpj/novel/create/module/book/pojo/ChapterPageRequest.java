package com.linpj.novel.create.module.book.pojo;

import com.linpj.novel.create.common.dto.PageRequest;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serializable;

/**
 * @author HL
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class ChapterPageRequest extends PageRequest implements Serializable {
    /** 书籍信息ID */
    private Long bookInfoId;
}
