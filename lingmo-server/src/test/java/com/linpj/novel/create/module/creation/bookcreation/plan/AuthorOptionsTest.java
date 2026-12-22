package com.linpj.novel.create.module.creation.bookcreation.plan;

import com.google.gson.JsonParser;
import com.linpj.novel.create.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AuthorOptionsTest {

    @Test
    void acceptsTwoToFourWellFormedOptionsWithAtMostOneRecommendation() {
        List<com.linpj.novel.create.module.user.pojo.AuthorOption> options = AuthorOptions.validateAndParse(JsonParser.parseString("""
                [{"id":"window","label":"改细节：从窗翻入","description":"保留悬念","recommended":true},
                 {"id":"unlock","label":"改前章设定：门未上锁"}]"""));
        assertEquals(2, options.size());
        assertEquals("window", options.get(0).id());
        assertEquals(true, options.get(0).recommended());
        assertNull(options.get(1).description());
    }

    @Test
    void rejectsTooFewTooManyDuplicateOrReservedIds() {
        assertRejected("[{\"id\":\"only\",\"label\":\"唯一\"}]");
        assertRejected("""
                [{"id":"a","label":"A"},{"id":"b","label":"B"},{"id":"c","label":"C"},
                 {"id":"d","label":"D"},{"id":"e","label":"E"}]""");
        assertRejected("[{\"id\":\"a\",\"label\":\"A\"},{\"id\":\"a\",\"label\":\"B\"}]");
        assertRejected("[{\"id\":\"other\",\"label\":\"其他\"},{\"id\":\"a\",\"label\":\"A\"}]");
    }

    @Test
    void rejectsBadIdLabelDescriptionAndMultipleRecommendations() {
        assertRejected("[{\"id\":\"A\",\"label\":\"大写\"},{\"id\":\"b\",\"label\":\"B\"}]");
        assertRejected("[{\"id\":\"a\",\"label\":\"  \"},{\"id\":\"b\",\"label\":\"B\"}]");
        assertRejected("[{\"id\":\"a\",\"label\":\"" + "长".repeat(81) + "\"},{\"id\":\"b\",\"label\":\"B\"}]");
        assertRejected("[{\"id\":\"a\",\"label\":\"A\",\"description\":\"" + "长".repeat(201)
                + "\"},{\"id\":\"b\",\"label\":\"B\"}]");
        assertRejected("[{\"id\":\"a\",\"label\":\"A\",\"recommended\":true},"
                + "{\"id\":\"b\",\"label\":\"B\",\"recommended\":true}]");
    }

    @Test
    void blankJsonMeansLegacyFreeText() {
        assertNull(AuthorOptions.parse(null));
        assertNull(AuthorOptions.parse("  "));
    }

    private static void assertRejected(String json) {
        assertThrows(BusinessException.class,
                () -> AuthorOptions.validateAndParse(JsonParser.parseString(json)));
    }
}
