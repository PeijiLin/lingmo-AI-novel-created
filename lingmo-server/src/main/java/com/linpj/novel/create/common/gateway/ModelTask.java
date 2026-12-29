package com.linpj.novel.create.common.gateway;

/**
 * 模型任务类型：网关按任务而非调用方持有的具体 bean 路由（Handbook 第 02/09 章
 * Model 与 Harness 解耦 + LLM 网关流量治理的最小落地——路由表集中一处可观测、
 * 可演进，调用方不再感知底层是哪个 Bean）。
 */
public enum ModelTask {
    /** 章节创作流水线主通道（写作/规划/润色/L2 取证与旧版对话入口共用现状主模型，默认 90s 读超时） */
    PIPELINE,
    /** 整书创作账本通道（导演/规划/卷审/候选冻结审查：重试策略=1、120s 读超时、保留上游状态与响应头，见 BookChatModel） */
    BOOK_LEDGER,
    /** 常规 Critic 独立通道（审查/润色复核/成对比较：60s 读超时，隔离主创作通道长尾延迟） */
    CRITIC
}
