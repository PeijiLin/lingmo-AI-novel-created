package com.linpj.novel.create.module.book.vo;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.linpj.novel.create.module.book.entity.CharacterCards;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 雪花 id 超过 JS Number.MAX_SAFE_INTEGER，HTTP JSON 必须以字符串输出，
 * 否则浏览器会把它四舍五入成另一个 id。
 */
class CharacterCardsIdJsonTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private static final long SNOWFLAKE = 1978743650141601796L;

    @Test
    void voIdSerializesAsString() throws Exception {
        CharacterCardsVo vo = new CharacterCardsVo();
        vo.setId(SNOWFLAKE);
        vo.setBookId(8L);
        assertThat(mapper.writeValueAsString(vo)).contains("\"id\":\"" + SNOWFLAKE + "\"");
    }

    @Test
    void entityIdSerializesAsString() throws Exception {
        CharacterCards card = new CharacterCards();
        card.setId(SNOWFLAKE);
        assertThat(mapper.writeValueAsString(card)).contains("\"id\":\"" + SNOWFLAKE + "\"");
    }

    @Test
    void stringIdStillDeserializesIntoLong() throws Exception {
        CharacterCards card = mapper.readValue("{\"id\":\"" + SNOWFLAKE + "\",\"bookId\":8}", CharacterCards.class);
        assertThat(card.getId()).isEqualTo(SNOWFLAKE);
    }
}
