package com.linpj.novel.create.common.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * @author HL
 */
@Data
public class PageRequest implements Serializable {
    /** 页面数量 */
    protected Integer pageNum = 1;
    /** 页面大小 */
    protected Integer pageSize = 10;
    /** 是否排序 */
    protected Boolean sort = false;
}
