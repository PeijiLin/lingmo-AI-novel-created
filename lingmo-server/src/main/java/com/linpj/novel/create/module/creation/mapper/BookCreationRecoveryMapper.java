package com.linpj.novel.create.module.creation.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface BookCreationRecoveryMapper {
    record Task(long id, Long runId, String kind, long generation) {}
    record Run(long id, long version) {}

    List<Task> claimable();

    List<Task> cancelledExpired();

    int abandonCancelled(@Param("id") long id, @Param("generation") long generation);

    List<Run> stalledRuns();
}
