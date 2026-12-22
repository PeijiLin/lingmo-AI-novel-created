package com.linpj.novel.create.module.creation.mapper;

import org.apache.ibatis.annotations.AutomapConstructor;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface BookDependencyMapper {

    record NewDependency(long runId, String dependentKind, int dependentOrdinal, String sourceKind,
                         String sourceId, Integer sourceOrdinal, String detail) {}

    record Dependency(long id, long runId, String dependentKind, int dependentOrdinal, String sourceKind,
                      String sourceId, Integer sourceOrdinal, String detail) {
        @AutomapConstructor
        public Dependency {}
    }

    Long insert(@Param("dependency") NewDependency dependency);

    List<Dependency> byRun(@Param("runId") long runId);

    int deleteForDependent(@Param("runId") long runId, @Param("dependentKind") String dependentKind,
                           @Param("dependentOrdinal") int dependentOrdinal);
}
