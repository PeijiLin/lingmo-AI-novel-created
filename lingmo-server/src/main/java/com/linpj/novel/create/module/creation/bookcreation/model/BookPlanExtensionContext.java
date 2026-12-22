package com.linpj.novel.create.module.creation.bookcreation.model;

/**
 * 规划扩展任务参数：来源规划、保留章段与新增章段（章序闭区间）。
 * targetNewWords 是新增章卡的目标字数合计，服务端据此校验模型输出。
 */
public record BookPlanExtensionContext(long sourcePlanId, int retainFrom, int retainTo,
                                       int appendFrom, int appendTo, int targetChapterWords,
                                       int targetNewWords) {
}
