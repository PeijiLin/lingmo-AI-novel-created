package com.linpj.novel.create.module.book.service;

import com.linpj.novel.create.module.book.pojo.WorkbenchSummaryVo;

import java.util.List;
import java.util.Map;

/**
 * 工作台整书运行摘要 SPI，避免 module.book 直接依赖 module.creation。
 */
public interface WorkbenchRunSummaryProvider {

    /** 批量查询指定作品的进行中整书运行摘要。 */
    Map<Long, WorkbenchSummaryVo.ActiveRun> findActiveRuns(List<Long> bookIds);
}
