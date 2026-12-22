package com.linpj.novel.create.module.book.mapper;

import com.linpj.novel.create.module.book.entity.CreateBook;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;

import java.util.Date;

/**
* @author HL
* @description 针对表【create_book】的数据库操作Mapper
* @createDate 2025-09-14 16:43:21
* @Entity com.linpj.novel.create.module.book.entity.CreateBook
*/
public interface CreateBookMapper extends BaseMapper<CreateBook> {

    int recordPublication(@Param("draftId") Long draftId, @Param("revision") Long revision,
                          @Param("publishedTime") Date publishedTime);
}




