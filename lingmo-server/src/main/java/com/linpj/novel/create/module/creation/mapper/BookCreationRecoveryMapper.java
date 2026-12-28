package com.linpj.novel.create.module.creation.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 书籍创建Recovery数据访问接口 */
@Mapper
public interface BookCreationRecoveryMapper {
    record Task(long id, Long runId, String kind, long generation) {}
    record Run(long id, long version) {}

    /** claimable */
    List<Task> claimable();

    /** 已取消Expired */
    List<Task> cancelledExpired();

    /** abandon已取消 */
    int abandonCancelled(@Param("id") long id, @Param("generation") long generation);

    /** stalled运行 */
    List<Run> stalledRuns();
}
