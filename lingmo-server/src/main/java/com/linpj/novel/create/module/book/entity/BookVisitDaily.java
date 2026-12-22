package com.linpj.novel.create.module.book.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDate;

/**
 * 按日阅读统计（T9 分榜）：每次有效阅读计数同步 upsert 当日一行，
 * 日/周榜按窗口求和；总榜仍读 book_info.visit_count 累计值。
 */
@Data
@TableName(value = "book_visit_daily")
public class BookVisitDaily implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long bookId;

    private LocalDate statDate;

    private Integer visitCount;

    private static final long serialVersionUID = 1L;
}
