package com.linpj.novel.create.mapper.novel;

import com.linpj.novel.create.pojo.entity.CreateBook;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.util.Date;

/**
* @author HL
* @description 针对表【create_book】的数据库操作Mapper
* @createDate 2025-09-14 16:43:21
* @Entity com.linpj.novel.create.pojo.entity.CreateBook
*/
public interface CreateBookMapper extends BaseMapper<CreateBook> {

    @Update("""
            UPDATE create_book SET published_time = #{publishedTime}
            WHERE id = #{draftId} AND content_revision = #{revision}
            """)
    int recordPublication(@Param("draftId") Long draftId, @Param("revision") Long revision,
                          @Param("publishedTime") Date publishedTime);
}




