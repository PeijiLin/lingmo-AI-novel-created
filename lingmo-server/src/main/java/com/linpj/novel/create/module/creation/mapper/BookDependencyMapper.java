package com.linpj.novel.create.module.creation.mapper;

import org.apache.ibatis.annotations.AutomapConstructor;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 书籍依赖数据访问接口 */
@Mapper
public interface BookDependencyMapper {

    record NewDependency(long runId, String dependentKind, int dependentOrdinal, String sourceKind,
                         String sourceId, Integer sourceOrdinal, String detail) {}

    record Dependency(long id, long runId, String dependentKind, int dependentOrdinal, String sourceKind,
                      String sourceId, Integer sourceOrdinal, String detail) {
        @AutomapConstructor
        public Dependency {}
    }

    /** 插入 */
    Long insert(@Param("dependency") NewDependency dependency);

    /** 运行 */
    List<Dependency> byRun(@Param("runId") long runId);

    /** 删除Dependent */
    int deleteForDependent(@Param("runId") long runId, @Param("dependentKind") String dependentKind,
                           @Param("dependentOrdinal") int dependentOrdinal);
}
