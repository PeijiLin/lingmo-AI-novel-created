package com.linpj.novel.create.module.book.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linpj.novel.create.module.book.entity.BookVisitDaily;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;

/**
 * @description 针对表【book_visit_daily】的数据库操作Mapper（T9 日/周分榜统计）
 */
public interface BookVisitDailyMapper extends BaseMapper<BookVisitDaily> {

    /**
     * 当日计数原子自增（终审 Important-2）：并发首读不再先查后写撞唯一键丢数/回滚累计值。
     * SQL 在 mapper/BookVisitDailyMapper.xml（绑定冒烟测试约定）。
     */
    int upsertDaily(@Param("bookId") Long bookId, @Param("statDate") LocalDate statDate);
}
