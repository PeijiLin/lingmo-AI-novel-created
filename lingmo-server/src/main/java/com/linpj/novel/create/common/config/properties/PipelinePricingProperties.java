package com.linpj.novel.create.common.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 模型价目表（M5-F4：novel.pipeline.pricing.per-1k.{model} = 每千 token 单价，元）
 *
 * - 键为模型名（与 JSONL.model / 账本 model 列同源）：如 deepseek-v4.1-flash-1017、qwen3.8-max-0902
 * - 未配价目的模型 cost 记 0（token 仍如实入账——报表中"已计价/未计价"分列，不虚增也不漏记）
 * - 价目只影响成本换算，不影响 token 记账：历史账本不随价目变更重算（实验期锁价目，红线 13 同源）
 *
 * dev 配置模板（application-dev.yml）：
 *   novel.pipeline.pricing.per-1k:
 *     deepseek-v4.1-flash-1017: 0.002
 *     qwen3.8-max-0902: 0.012
 *
 * @author HL
 */
@Component
@ConfigurationProperties(prefix = "novel.pipeline.pricing")
public class PipelinePricingProperties {

    /**
     * 模型名 → 每千 token 单价（元）。
     * 字段名必须是 per1k：Spring 松散绑定把配置键 per-1k 映射到这里，
     * 原 perThousand 只接受 per-thousand，导致文档示例价目永远不生效。
     */
    private Map<String, BigDecimal> per1k = new LinkedHashMap<>();

    public Map<String, BigDecimal> getPer1k() {
        return per1k;
    }

    public void setPer1k(Map<String, BigDecimal> per1k) {
        this.per1k = per1k == null ? new LinkedHashMap<>() : per1k;
    }

    /** 兼容旧调用方（测试与既有代码）：价目表本体不变。 */
    public Map<String, BigDecimal> getPerThousand() {
        return per1k;
    }

    public void setPerThousand(Map<String, BigDecimal> perThousand) {
        setPer1k(perThousand);
    }

    /** 查单价（未配置返回 null——调用方按 0 计并标注未计价） */
    public BigDecimal priceOf(String model) {
        return model == null ? null : per1k.get(model);
    }
}
