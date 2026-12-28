package com.linpj.novel.create.module.creation.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;

/** 书籍故事设定集数据访问接口 */
@Mapper
public interface BookStoryBibleMapper {

    record Row(long id, long bookId, int revision, long version, String status, String source,
               String content, String failure, Instant createdAt, Instant updatedAt) {
    }

    record DraftRow(long id, long bookId, int revision, long version, String status, String source) {
    }

    /** 创建 GENERATING 新修订（revision 取当前最大值+1）。 */
    Long insert(@Param("bookId") long bookId, @Param("source") String source, @Param("content") String content);

    /** 查找 */
    Row find(@Param("bookId") long bookId, @Param("id") long id);

    /** 最新修订（按 revision 倒序第一行）。 */
    Row latest(@Param("bookId") long bookId);

    /** 列出 */
    java.util.List<Row> list(@Param("bookId") long bookId, @Param("limit") int limit);

    /** AI 生成完成：写 content、转 DRAFT（乐观锁 version）。 */
    int saveDraft(@Param("id") long id, @Param("bookId") long bookId, @Param("version") long version,
                  @Param("content") String content);

    /** 作者编辑草稿（乐观锁 version，失败返回 0）。 */
    int editDraft(@Param("id") long id, @Param("bookId") long bookId, @Param("version") long version,
                  @Param("content") String content);

    /** 确认草稿（DRAFT → CONFIRMED）。 */
    int confirm(@Param("id") long id, @Param("bookId") long bookId, @Param("version") long version);

    /** 任务失败：记录原因（保留最后写入的 content）。 */
    int fail(@Param("id") long id, @Param("bookId") long bookId, @Param("failure") String failure);
}
