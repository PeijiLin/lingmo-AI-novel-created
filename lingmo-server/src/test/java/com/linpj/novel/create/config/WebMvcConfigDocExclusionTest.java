package com.linpj.novel.create.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BUG-17 回归：生产环境不得免鉴权暴露接口文档（dev 保留便利）。 */
class WebMvcConfigDocExclusionTest {

    @Test
    void prodProfileExcludesNoDocPaths() {
        assertTrue(WebMvcConfig.docExclusions(true).isEmpty());
    }

    @Test
    void nonProdProfileKeepsDocPaths() {
        assertTrue(WebMvcConfig.docExclusions(false).contains("/v3/api-docs/**"));
        assertFalse(WebMvcConfig.docExclusions(false).isEmpty());
    }
}
