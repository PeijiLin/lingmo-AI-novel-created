package com.linpj.novel.create.module.creation.bookcreation.model;

import java.util.List;

/** 规划任务登记时冻结的前文与 Wiki 文本，后续模型调用读取持久化参数。 */
public record BookPlanningContext(int startOrdinal, List<Excerpt> recentText, String canon) {
    /** Excerpt记录类 */
    public record Excerpt(int ordinal, String title, String text) {
    }
}
