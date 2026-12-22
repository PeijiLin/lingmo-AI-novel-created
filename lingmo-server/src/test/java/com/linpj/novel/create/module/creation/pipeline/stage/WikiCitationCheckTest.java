package com.linpj.novel.create.module.creation.pipeline.stage;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P4 引文校验：正文 [wiki:id] 必须能在注入上下文中找到同 id 条目。 */
class WikiCitationCheckTest {

    @Test
    void citedIdPresentInContextPasses() {
        var result = WikiCitationCheck.check("他走进青云宗[wiki:12]。", "- [wiki:12] 青云宗");

        assertTrue(result.ok());
        assertEquals(List.of(12L), result.cited());
        assertEquals(List.of(), result.invalid());
    }

    @Test
    void hallucinatedIdIsInvalidButKept() {
        var result = WikiCitationCheck.check("绕到[wiki:99]的后山。", "- [wiki:12] 青云宗");

        assertFalse(result.ok());
        assertEquals(List.of(99L), result.cited());
        assertEquals(List.of(99L), result.invalid());
    }

    @Test
    void duplicateCitationsCollapseInOrder() {
        var result = WikiCitationCheck.check("[wiki:12]又见[wiki:12]与[wiki:7]", "[wiki:7] 青锋剑", "[wiki:12] 青云宗");

        assertTrue(result.ok());
        assertEquals(List.of(12L, 7L), result.cited());
    }

    @Test
    void noCitationsIsEmptyAndOk() {
        var result = WikiCitationCheck.check("普通正文没有标记。", "- [wiki:12] 青云宗");

        assertTrue(result.ok());
        assertEquals(List.of(), result.cited());
        assertEquals(List.of(), result.invalid());
    }

    @Test
    void payloadCarriesCountsAndInvalidIds() {
        var result = WikiCitationCheck.check("[wiki:12][wiki:99]", "[wiki:12] 青云宗");
        var payload = WikiCitationCheck.payload(result);

        assertEquals(2, payload.get("total"));
        assertEquals(List.of(12L, 99L), payload.get("cited"));
        assertEquals(List.of(99L), payload.get("invalid"));
    }
}
