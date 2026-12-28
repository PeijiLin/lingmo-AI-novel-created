package com.linpj.novel.create.module.creation.evaluation;

import com.linpj.novel.create.module.creation.agent.CriticAgent;
import com.linpj.novel.create.module.creation.pipeline.model.CriticContext;
import com.linpj.novel.create.module.creation.pipeline.model.ReviewReport;

import java.util.function.Function;

/**
 * Critic 回放适配器（Task 10）：以最小 CriticContext（仅草稿）调用既有 CriticAgent，
 * 产出报告供黄金评估。空返回 → null（评估器记“缺少评审报告”失败）。
 * 装配点由调用方注入（离线基线任务/手工回放）；不设为 Spring 组件，避免默认启用烧模型额度。
 */
public final class CriticGoldenReviewer implements Function<GoldenCase, ReviewReport> {

    /** 评审智能体 */
    private final CriticAgent criticAgent;

    public CriticGoldenReviewer(CriticAgent criticAgent) {
        this.criticAgent = criticAgent;
    }

    @Override
    public ReviewReport apply(GoldenCase goldenCase) {
        CriticContext context = new CriticContext();
        context.setDraft(goldenCase.draft());
        CriticAgent.ReviewResult result = criticAgent.review(context);
        return result == null ? null : result.report();
    }
}
