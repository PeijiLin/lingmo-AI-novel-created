package com.linpj.novel.create.common.config.properties;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 文档约定价目键为 per-1k.{model}，绑定必须真实生效，否则账本永远显示未计价。 */
class PipelinePricingPropertiesBindingTest {

    @Test
    void bindsDocumentedPer1kPriceKeys() {
        MapConfigurationPropertySource source = new MapConfigurationPropertySource(
                Map.of("novel.pipeline.pricing.per-1k.deepseek-main", "0.002"));

        PipelinePricingProperties properties = new Binder(source)
                .bind("novel.pipeline.pricing", PipelinePricingProperties.class)
                .orElseGet(PipelinePricingProperties::new);

        assertEquals(new BigDecimal("0.002"), properties.priceOf("deepseek-main"));
    }
}
