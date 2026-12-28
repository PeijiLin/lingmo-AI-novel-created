package com.linpj.novel.create.module.creation.agent.context;

import com.linpj.novel.create.common.config.properties.ContextBudgetProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Prompt 装配器（纯函数）：保序拼接各段（SYSTEM 段成 system、USER 段成 user）并生成 manifest。
 * 本期不重排——顺序由各 Profile 的声明序决定；trimEnabled 时按层配额裁剪：
 * OPTIONAL 按 priority 升序整段丢弃，COMPRESSIBLE 截尾保尾，REQUIRED 永不裁（超配额也保留）。
 */
@Component
public final class PromptAssembler {

    /** 默认预算（无参构造不限量；Spring 构造按配置配额启用裁剪） */
    private final PromptBudget defaultBudget;

    /** 段落压缩实现（null = 未注入实现，超限 COMPRESSIBLE 段回退截尾） */
    private final SectionSummarizer summarizer;

    /** 无参构造：不限量（逐字 parity 与单测路径） */
    public PromptAssembler() {
        this.defaultBudget = PromptBudget.UNLIMITED;
        this.summarizer = null;
    }

    /** Spring 构造：按配置配额启用分层裁剪（压缩实现本期不注入，开关开启亦回退截尾） */
    @Autowired
    public PromptAssembler(ContextBudgetProperties properties) {
        this(properties, null);
    }

    /** 带压缩实现的构造（测试与未来 LLM 压缩实现注入点） */
    public PromptAssembler(ContextBudgetProperties properties, SectionSummarizer summarizer) {
        this.defaultBudget = properties == null ? PromptBudget.UNLIMITED : properties.toPromptBudget();
        this.summarizer = summarizer;
    }

    /** 装配中单个段的可变工作态（裁剪只改副本，不动调用方传入的不可变段） */
    private static final class Work {
        /** 章节 */
        private final PromptSection section;
        /** 文本 */
        private String text;
        /** 是否trimmed */
        private boolean trimmed;
        /** 截断类别 */
        private String trimKind;

        /** 以原段文本初始化工作态 */
        private Work(PromptSection section) {
            this.section = section;
            this.text = section.text() == null ? "" : section.text();
        }
    }

    /** 按默认预算装配（无参构造不限量；Spring 构造按配置配额裁剪） */
    public AssembledPrompt assemble(String agent, List<PromptSection> sections) {
        return assemble(agent, sections, defaultBudget);
    }

    /** 按预算装配：保序分流 system/user，启用裁剪时按层配额处理超量段 */
    public AssembledPrompt assemble(String agent, List<PromptSection> sections, PromptBudget budget) {
        List<Work> works = new ArrayList<>();
        for (PromptSection section : sections) {
            works.add(new Work(section));
        }
        if (budget.trimEnabled()) {
            for (ContextLayer layer : List.of(ContextLayer.L0_CONTRACT, ContextLayer.L1_BOOK, ContextLayer.L2_CHAPTER)) {
                trimLayer(works, layer, budget);
            }
        }
        StringBuilder system = new StringBuilder();
        StringBuilder user = new StringBuilder();
        List<PromptManifest.SectionStat> stats = new ArrayList<>();
        int inputTokens = 0;
        int cachePrefixTokens = 0;
        for (Work work : works) {
            if (work.section.target() == PromptSection.Target.SYSTEM) {
                system.append(work.text);
            } else {
                user.append(work.text);
            }
            int tokens = TokenEstimator.estimateTokens(work.text);
            inputTokens += tokens;
            if (work.section.layer() == ContextLayer.L0_CONTRACT || work.section.layer() == ContextLayer.L1_BOOK) {
                cachePrefixTokens += tokens;
            }
            stats.add(new PromptManifest.SectionStat(work.section.id(), work.section.layer().name(),
                    PromptManifest.hashOf(work.text), work.text.length(), tokens, work.trimmed, work.trimKind));
        }
        PromptManifest manifest = new PromptManifest(agent, PromptManifest.VERSION,
                PromptManifest.hashOf(system.toString()), inputTokens, cachePrefixTokens, List.copyOf(stats));
        return new AssembledPrompt(system.toString(), user.toString(), manifest);
    }

    /** 单层裁剪：先按 priority 升序 drop OPTIONAL，仍超则对最低优先级 COMPRESSIBLE 截尾保尾 */
    private void trimLayer(List<Work> works, ContextLayer layer, PromptBudget budget) {
        int cap = budget.capFor(layer);
        while (layerTokens(works, layer) > cap) {
            Work optional = lowestPriority(works, layer, PromptSection.Role.OPTIONAL);
            if (optional != null) {
                optional.text = "";
                optional.trimmed = true;
                optional.trimKind = "drop";
                continue;
            }
            Work compressible = lowestPriority(works, layer, PromptSection.Role.COMPRESSIBLE);
            if (compressible == null) {
                return; // 只剩 REQUIRED：超配额也保留（永不压缩）
            }
            int others = layerTokens(works, layer) - TokenEstimator.estimateTokens(compressible.text);
            int allowed = Math.max(0, cap - others);
            boolean useSummarize = budget.summarizeEnabled() && summarizer != null;
            String kept;
            if (useSummarize) {
                String summarized = summarizer.summarize(compressible.section.id(), compressible.text, allowed);
                kept = summarized == null ? "" : tailToFit(summarized, allowed);
            } else {
                kept = tailToFit(compressible.text, allowed);
            }
            if (kept.isEmpty()) {
                compressible.text = "";
                compressible.trimKind = "drop";
            } else {
                compressible.text = kept;
                compressible.trimKind = useSummarize ? "summarize" : "tail";
            }
            compressible.trimmed = true;
            if (TokenEstimator.estimateTokens(compressible.text) > 0) {
                return; // 截尾后仍大于配额时 REQUIRED 部分占比已决定，停止避免空转
            }
        }
    }

    /** 某层当前有效 token 估算合计 */
    private int layerTokens(List<Work> works, ContextLayer layer) {
        int sum = 0;
        for (Work work : works) {
            if (work.section.layer() == layer) {
                sum += TokenEstimator.estimateTokens(work.text);
            }
        }
        return sum;
    }

    /** 取某层某角色中 priority 最低的段（同优先级保持声明序在前者） */
    private Work lowestPriority(List<Work> works, ContextLayer layer, PromptSection.Role role) {
        Work best = null;
        for (Work work : works) {
            if (work.section.layer() == layer && work.section.role() == role && !work.text.isEmpty()
                    && (best == null || work.section.priority() < best.section.priority())) {
                best = work;
            }
        }
        return best;
    }

    /** 截尾保尾：只保留尾部且估算 token 不超 allowed 的最长后缀 */
    private String tailToFit(String text, int allowed) {
        if (allowed <= 0 || text.isEmpty()) {
            return "";
        }
        int keep = Math.min(text.length(), (allowed * 10) / 9);
        while (keep > 0 && TokenEstimator.estimateTokens(text.substring(text.length() - keep)) > allowed) {
            keep--;
        }
        while (keep < text.length()
                && TokenEstimator.estimateTokens(text.substring(text.length() - keep - 1)) <= allowed) {
            keep++;
        }
        return text.substring(text.length() - keep);
    }
}
