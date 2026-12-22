package com.linpj.novel.create.common.config.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BUG-17 / DEF-12 回归：接口文档默认一律需登录，仅 dev 且显式开启 public-access 才匿名放行。 */
class WebMvcConfigDocExclusionTest {

    @Test
    void prodProfileExcludesNoDocPaths() {
        assertTrue(WebMvcConfig.docExclusions(true, true).isEmpty());
    }

    @Test
    void defaultConfigKeepsDocsProtectedEvenInDev() {
        // DEF-12：默认 novel.docs.public-access=false，dev 也不再匿名暴露文档
        assertTrue(WebMvcConfig.docExclusions(false).isEmpty());
        assertTrue(WebMvcConfig.docExclusions(false, false).isEmpty());
    }

    @Test
    void explicitOptInKeepsDevDocPaths() {
        var paths = WebMvcConfig.docExclusions(false, true);
        assertTrue(paths.contains("/v3/api-docs/**"));
        assertFalse(paths.isEmpty());
    }
}
