package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.creation.mapper.BookStoryBibleMapper;
import com.linpj.novel.create.module.book.entity.BookInfo;
import com.linpj.novel.create.module.book.entity.CharacterCards;
import com.linpj.novel.create.module.kb.entity.NovelWikiPage;
import com.linpj.novel.create.module.creation.bookcreation.model.BookBibleContent;
import com.linpj.novel.create.module.creation.bookcreation.model.BookBibleContent.BibleCharacter;
import com.linpj.novel.create.module.creation.bookcreation.model.BookBibleContent.BibleRelationship;
import com.linpj.novel.create.module.creation.bookcreation.model.BookBibleContent.BibleSetting;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.vo.BookBibleVo;
import com.linpj.novel.create.module.creation.security.InputGuard;
import com.linpj.novel.create.module.creation.security.SafetyAuditService;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import com.linpj.novel.create.module.book.service.CharacterRelationshipsService;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;

class BookBibleServiceTest {
    private static final long BOOK_ID = 8;
    private static final long BIBLE_ID = 55;

    private final BookStoryBibleMapper bibles = mock(BookStoryBibleMapper.class);
    private final BookInfoMapper books = mock(BookInfoMapper.class);
    private final BookCreationExecution executions = mock(BookCreationExecution.class);
    private final InputGuard guard = new InputGuard();
    private final SafetyAuditService audit = mock(SafetyAuditService.class);
    private final CharacterCardsService characters = mock(CharacterCardsService.class);
    private final CharacterRelationshipsService relationships = mock(CharacterRelationshipsService.class);
    private final WikiPageService wiki = mock(WikiPageService.class);

    private final BookBibleService service = new BookBibleService(bibles, books, executions, guard, audit,
            characters, relationships, wiki);

    private static final BibleCharacter HERO = new BibleCharacter("c1", "沈砚", "主角", "男", 34, "旧邮差",
            "沉默", null, null, null, null, "送出最后一封信", "从逃避到完成",
            List.of(new BibleRelationship("c2", "FAMILY", "父女", 5)));
    private static final BibleCharacter DAUGHTER = new BibleCharacter("c2", "沈小满", "配角", "女", 12, null,
            null, null, null, null, null, null, null, null);
    private static final BibleSetting TOWN = new BibleSetting("s1", "LOCATION", "雾港", "终年被雾笼罩的港口小城",
            List.of("雾港镇"));

    private static BookBibleContent content() {
        return new BookBibleContent("简介", "世界观", "主线", "留白结局",
                List.of("沈砚：从逃避到完成"), List.of(HERO, DAUGHTER), List.of(TOWN));
    }

    @Test
    void 生成登记任务并返回新修订() {
        var book = new BookInfo();
        book.setBookName("雾港信笺");
        book.setBookDesc("旧邮差的故事");
        when(books.selectById(BOOK_ID)).thenReturn(book);
        when(bibles.insert(eq(BOOK_ID), eq("AI"), anyString())).thenReturn(BIBLE_ID);
        when(bibles.find(BOOK_ID, BIBLE_ID)).thenReturn(row("GENERATING", 1, null));

        var vo = service.generate(BOOK_ID, "补充：悬疑基调");

        assertEquals("GENERATING", vo.status());
        verify(executions).enqueueBible(eq(BOOK_ID), eq(BIBLE_ID), any(), eq("book-bible:" + BIBLE_ID), any());
    }

    @Test
    void 草稿编辑携带乐观锁且校验人物姓名() {
        when(bibles.find(BOOK_ID, BIBLE_ID)).thenReturn(row("DRAFT", 3, content()));
        when(bibles.editDraft(BIBLE_ID, BOOK_ID, 3, JsonUtil.toJson(content()))).thenReturn(1);
        when(bibles.find(BOOK_ID, BIBLE_ID)).thenReturn(row("DRAFT", 3, content()));
        var edited = service.edit(BOOK_ID, BIBLE_ID, 3, content());
        assertEquals("DRAFT", edited.status());

        // 缺姓名 → 参数错误
        var invalid = new BookBibleContent(null, null, null, null, null,
                List.of(new BibleCharacter("c1", " ", null, null, null, null, null, null, null, null, null, null, null, null)),
                null);
        assertThrows(BusinessException.class, () -> service.edit(BOOK_ID, BIBLE_ID, 3, invalid));

        // 非草稿 → 冲突
        when(bibles.find(BOOK_ID, BIBLE_ID)).thenReturn(row("CONFIRMED", 3, content()));
        assertThrows(BusinessException.class, () -> service.edit(BOOK_ID, BIBLE_ID, 3, content()));
    }

    @Test
    void 应用落地人物关系设定与世界观() {
        when(bibles.find(BOOK_ID, BIBLE_ID)).thenReturn(row("CONFIRMED", 4, content()));
        when(characters.getCharacterCardsByProjectId(BOOK_ID)).thenReturn(List.of());
        when(characters.save(any(CharacterCards.class))).thenAnswer(invocation -> {
            var card = invocation.getArgument(0, CharacterCards.class);
            card.setId(101L);
            return true;
        });
        var page = new NovelWikiPage();
        page.setId(201L);
        page.setVersion(1);
        when(wiki.upsertPage(any(), any())).thenReturn(page);
        var book = new BookInfo();
        book.setId(BOOK_ID);
        when(books.selectById(BOOK_ID)).thenReturn(book);
        when(books.updateById(any(BookInfo.class))).thenReturn(1);

        var vo = service.apply(BOOK_ID, BIBLE_ID);

        verify(characters, org.mockito.Mockito.times(2)).save(any(CharacterCards.class));
        verify(relationships).replaceOutgoing(anyLong(), anyLong(), any());
        verify(wiki).upsertPage(any(), any());
        verify(books).updateById(any(BookInfo.class));

        assertEquals(2, vo.appliedReport().createdCharacters());
        assertEquals(1, vo.appliedReport().createdPages());
        assertEquals(true, vo.appliedReport().worldSettingApplied());
    }

    @Test
    void 同名人物只补空字段不覆盖用户内容() {
        var existingVo = new com.linpj.novel.create.module.book.vo.CharacterCardsVo();
        existingVo.setId(90L);
        existingVo.setName("沈砚");
        existingVo.setPersonality("用户手改的性格");
        when(characters.getCharacterCardsByProjectId(BOOK_ID)).thenReturn(List.of(existingVo));
        when(bibles.find(BOOK_ID, BIBLE_ID)).thenReturn(row("CONFIRMED", 4, content()));
        var page = new NovelWikiPage();
        page.setId(201L);
        page.setVersion(1);
        when(wiki.upsertPage(any(), any())).thenReturn(page);
        when(books.selectById(BOOK_ID)).thenReturn(new BookInfo());

        var vo = service.apply(BOOK_ID, BIBLE_ID);

        // 同名沈砚 → 更新补空字段；沈小满不存在 → 新建
        verify(characters, org.mockito.Mockito.times(1)).save(any(CharacterCards.class));
        var updated = ArgumentCaptor.forClass(CharacterCards.class);
        verify(characters).updateById(updated.capture());
        assertEquals("用户手改的性格", updated.getValue().getPersonality());
        assertEquals(34, updated.getValue().getAge());
        assertEquals("沈砚", updated.getValue().getName());
        assertEquals(1, vo.appliedReport().createdCharacters());
        assertEquals(1, vo.appliedReport().updatedCharacters());
    }

    @Test
    void 未确认设定集不可应用() {
        when(bibles.find(BOOK_ID, BIBLE_ID)).thenReturn(row("DRAFT", 4, content()));

        assertThrows(BusinessException.class, () -> service.apply(BOOK_ID, BIBLE_ID));
        verify(characters, never()).save(any());
    }

    @Test
    void 任务完成写草稿转DRAFT() {
        when(bibles.find(BOOK_ID, BIBLE_ID)).thenReturn(row("GENERATING", 1, null));
        when(bibles.saveDraft(BIBLE_ID, BOOK_ID, 1, JsonUtil.toJson(content()))).thenReturn(1);
        var task = new BookExecutionClaim(71L, BOOK_ID, 0, 1,
                JsonUtil.toJson(java.util.Map.of("bibleId", BIBLE_ID)));

        service.finishGeneration(task, content());

        verify(executions).complete(71L, com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind.BOOK_BIBLE, 1L,
                content());
    }

    @Test
    void 最新确认设定集供上下文消费() {
        when(bibles.list(BOOK_ID, 20)).thenReturn(List.of(
                row("DRAFT", 2, content()),
                row("CONFIRMED", 1, content())));

        BookBibleContent confirmed = service.confirmedContent(BOOK_ID);

        assertEquals("主线", confirmed.mainPlot());
    }

    @Test
    void 无确认设定集时返回空() {
        when(bibles.list(BOOK_ID, 20)).thenReturn(List.of(row("DRAFT", 1, content())));

        assertNull(service.confirmedContent(BOOK_ID));
    }

    private static BookStoryBibleMapper.Row row(String status, long version, BookBibleContent content) {
        return new BookStoryBibleMapper.Row(BIBLE_ID, BOOK_ID, 1, version, status, "AI",
                content == null ? "{}" : JsonUtil.toJson(content), null, Instant.now(), Instant.now());
    }
}
