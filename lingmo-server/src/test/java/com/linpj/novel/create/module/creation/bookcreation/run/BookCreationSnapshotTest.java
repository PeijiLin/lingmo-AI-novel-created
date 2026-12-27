package com.linpj.novel.create.module.creation.bookcreation.run;

import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.module.creation.mapper.BookChapterExecutionMapper;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.kb.mapper.NovelKbSourceMapper;
import com.linpj.novel.create.module.kb.mapper.NovelRagChunkMapper;
import com.linpj.novel.create.module.creation.pojo.BookPlanRequest.Intent;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.kb.pojo.NovelKbSource;
import com.linpj.novel.create.module.kb.pojo.NovelRagChunk;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.linpj.novel.create.module.creation.pipeline.model.ChapterOutline;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline;
import com.linpj.novel.create.module.creation.bookcreation.model.BookContinuationBaseline.DraftRef;
import com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard;
import com.linpj.novel.create.module.worldstate.rule.BookRuleFactsReader;
import com.linpj.novel.create.module.worldstate.rule.FrozenRuleFacts;
import com.linpj.novel.create.module.kb.ingest.ChunkingService;
import com.linpj.novel.create.module.kb.retrieval.RetrievalRouter;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.linpj.novel.create.module.creation.bookcreation.chapter.BookBibleService;

class BookCreationSnapshotTest {
    private final UUID key = UUID.fromString("980f61b9-9578-43b8-811f-84390ea3fb42");
    private final BookChapterExecutionMapper storage = mock(BookChapterExecutionMapper.class);
    private final BookInfoMapper books = mock(BookInfoMapper.class);
    private final CreateBookMapper drafts = mock(CreateBookMapper.class);
    private final WikiPageService wiki = mock(WikiPageService.class);
    private final RetrievalRouter retrieval = mock(RetrievalRouter.class);
    private final NovelRagChunkMapper chunks = mock(NovelRagChunkMapper.class);
    private final NovelKbSourceMapper sources = mock(NovelKbSourceMapper.class);
    private final BookRuleFactsReader rules = mock(BookRuleFactsReader.class);
    private final BookCreationContextService context = new BookCreationContextService(storage, books, drafts, wiki,
            retrieval, chunks, sources, rules, new ChunkingService(),
            mock(com.linpj.novel.create.module.creation.mapper.BookRunRevisionMapper.class),
            mock(com.linpj.novel.create.module.creation.mapper.BookPlanMapper.class),
            mock(BookBibleService.class));

    @BeforeAll
    static void initLambdaCache() {
        // 无 Spring 上下文：verifyDrafts 的投影查询 .select(列引用) 需要 CreateBook 的 Lambda 列缓存
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new org.apache.ibatis.session.Configuration(), ""),
                CreateBook.class);
    }

    @BeforeEach
    void bookExists() {
        var book = new BookInfo();
        book.setWorldSetting("小镇");
        when(books.selectById(8L)).thenReturn(book);
    }

    @Test
    void fingerprintSurvivesJsonbReorderingAndNumberNormalization() {
        String first = BookCreationSnapshot.fingerprint("{\"version\":1,\"source\":{\"id\":2,\"text\":\"draft\"}}");
        assertEquals(first, BookCreationSnapshot.fingerprint(
                "{\"source\":{\"text\":\"draft\",\"id\":2.00},\"version\":1e0}"));
        assertNotEquals(first, BookCreationSnapshot.fingerprint(
                "{\"version\":2,\"source\":{\"id\":2,\"text\":\"draft\"}}"));
    }

    @Test
    void promotedCardQualityDrivesEffectiveModeRequestAndPlannerContext() {
        var refined = snapshotWithQuality(com.linpj.novel.create.module.creation.pipeline.model.CreationMode.REFINED);
        assertEquals(com.linpj.novel.create.module.creation.pipeline.model.CreationMode.REFINED, refined.effectiveMode());
        assertEquals(com.linpj.novel.create.module.creation.pipeline.model.CreationMode.REFINED, refined.request().getMode());
        assertEquals("渡口标题", refined.plannerContext().getTitle());
        assertTrue(refined.plannerContext().getStoryDigest().contains("他走到渡口"));

        var precise = snapshotWithQuality(com.linpj.novel.create.module.creation.pipeline.model.CreationMode.PRECISE);
        assertEquals(com.linpj.novel.create.module.creation.pipeline.model.CreationMode.PRECISE, precise.effectiveMode());

        // FAST 不是提档值：回落 STANDARD 候选拓扑
        var fast = snapshotWithQuality(com.linpj.novel.create.module.creation.pipeline.model.CreationMode.FAST);
        assertEquals(com.linpj.novel.create.module.creation.pipeline.model.CreationMode.STANDARD, fast.effectiveMode());
        assertEquals(com.linpj.novel.create.module.creation.pipeline.model.CreationMode.STANDARD, fast.request().getMode());
    }

    /** 构造带角色事实的快照（供角色简报断言） */
    private BookCreationSnapshot snapshotWithCharacters() {
        var lin = new com.linpj.novel.create.module.book.pojo.CharacterCardsVo();
        lin.setId(1L);
        lin.setName("林岸");
        lin.setPersonality("冷静");
        lin.setBackground("前刑警");
        lin.setGoals("查清真相");
        var gu = new com.linpj.novel.create.module.book.pojo.CharacterCardsVo();
        gu.setId(2L);
        gu.setName("顾昭");
        gu.setPersonality("温和");
        var facts = new com.linpj.novel.create.module.worldstate.rule.FrozenRuleFacts(List.of(), List.of(lin, gu),
                Map.of(1L, com.linpj.novel.create.module.creation.pipeline.model.AliveStatus.ALIVE,
                        2L, com.linpj.novel.create.module.creation.pipeline.model.AliveStatus.ALIVE),
                Map.of(1L, Set.of("钥匙")),
                Map.of(1L, new com.linpj.novel.create.module.worldstate.service.CharacterStateService.LocationFact("钢厂", null)),
                List.of(), List.of(), List.of(), List.of(), Map.of(), java.util.Set.of(),
                java.util.Set.of(), Map.of());
        var card = new com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard(
                key, "渡口标题", "找到渡船", "旧友现身", 1600, "次日", null);
        return new BookCreationSnapshot(1, 10L, 8L, 13L, 3L, key, 2, 1, card, 101L, 3L, "第三人称", "简洁",
                List.of("不可离开小镇"), "小镇", List.of(), List.of(), List.of(), facts, List.of(), false);
    }

    @Test
    void characterPromptIncludesPersonaAndKeepsUnlocatedCharacters() {
        String info = snapshotWithCharacters().writer(new ChapterOutline()).getCharacterInfo();

        // 人设字段补齐（冻结角色卡投影）：性格/背景/目标与硬事实同行
        assertTrue(info.contains("林岸"), info);
        assertTrue(info.contains("性格=冷静"), info);
        assertTrue(info.contains("背景=前刑警"), info);
        assertTrue(info.contains("目标=查清真相"), info);
        assertTrue(info.contains("位置=钢厂"), info);
        assertTrue(info.contains("钥匙"), info);
        // 无位置角色不再被丢弃
        assertTrue(info.contains("顾昭"), info);
        assertTrue(info.contains("位置=未定"), info);
    }

    @Test
    void snapshotContextsApplyFieldBudget() {
        var card = new com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard(
                key, "渡口标题", "找到渡船", "旧友现身", 1600, "次日", null);
        var facts = new com.linpj.novel.create.module.worldstate.rule.FrozenRuleFacts(List.of(), List.of(), Map.of(), Map.of(),
                Map.of(), List.of(), List.of(), List.of(), List.of(), Map.of(), java.util.Set.of(),
                java.util.Set.of(), Map.of());
        var snapshot = new BookCreationSnapshot(1, 10L, 8L, 13L, 3L, key, 2, 1, card, 101L, 3L, "第三人称", "简洁",
                List.of("不可离开小镇"), "设定".repeat(5000),
                List.of(new BookCreationSnapshot.PriorDraft(101, 1, 3, "上章", "前文".repeat(3000))),
                List.of(), List.of(), facts, List.of(), false);

        var writer = snapshot.writer(new ChapterOutline());
        assertTrue(writer.getWorldSetting().length() <= 3300,
                "世界观须压到硬上限附近，实际 " + writer.getWorldSetting().length());
        assertTrue(writer.getStoryDigest().length() <= 700,
                "超长前情须截尾保留，实际 " + writer.getStoryDigest().length());
        assertEquals(null, writer.getStyle(), "超预算时风格先裁");
    }

    private BookCreationSnapshot snapshotWithQuality(com.linpj.novel.create.module.creation.pipeline.model.CreationMode quality) {
        var card = new com.linpj.novel.create.module.creation.bookcreation.model.BookPlanContent.ChapterCard(
                key, "渡口标题", "找到渡船", "旧友现身", 1600, "次日", quality);
        var facts = new com.linpj.novel.create.module.worldstate.rule.FrozenRuleFacts(List.of(), List.of(), Map.of(), Map.of(),
                Map.of(), List.of(), List.of(), List.of(), List.of(), Map.of(), java.util.Set.of(),
                java.util.Set.of(), Map.of());
        return new BookCreationSnapshot(1, 10L, 8L, 13L, 3L, key, 2, 1, card, 101L, 3L, "第三人称", "简洁",
                List.of("不可离开小镇"), "小镇",
                List.of(new BookCreationSnapshot.PriorDraft(101, 1, 3, "上章", "他走到渡口")),
                List.of(), List.of(), facts, List.of(), false);
    }

    @Test
    void newBookFreezesConfirmedCardAndPreservesTheEmptyPlaceholder() {
        var baseline = new BookContinuationBaseline(1, List.of(), List.of(new DraftRef(101, 1, 3)));
        var item = item(1, baseline, 101L, 3L);
        when(drafts.selectList(any())).thenReturn(List.of(draft(101, 1, 3, "")));
        when(wiki.listCanonPages(8L)).thenReturn(List.of());
        when(rules.read(8L, 1, List.of(), List.of())).thenReturn(facts(List.of()));
        when(retrieval.retrieveWithStatus(eq(8L), anyString(), anyInt()))
                .thenReturn(new RetrievalRouter.Retrieval(List.of(), List.of(), true));
        var snapshot = freezeAndReload(item);

        assertEquals("找到渡船", snapshot.outline().getSynopsis());
        assertTrue(!snapshot.instruction().contains("全书故事与结局"));
        assertEquals(1, snapshot.cardRevision());
        assertEquals(101L, snapshot.placeholderId());
        assertEquals(3L, snapshot.placeholderRevision());
        assertTrue(snapshot.priorDrafts().isEmpty());
        assertTrue(snapshot.similarityDegraded());
        verify(storage).insertInitialCard(10L, key.toString(), item.card());
        verify(drafts, never()).updateById(any(CreateBook.class));
    }

    @Test
    void firstAttemptCannotSubstituteAnExecutionCardForTheConfirmedCard() {
        var item = item(1, BookContinuationBaseline.empty(), null, null);
        var changed = new ChapterCard(key, "渡口", "未获确认的目标", "遇到旧友", 1800, "第三日");
        when(storage.latestCard(10L, key.toString())).thenReturn(
                new BookChapterExecutionMapper.Card(1, JsonUtil.toJson(changed)),
                new BookChapterExecutionMapper.Card(2, item.card()));

        assertThrows(BusinessException.class, () -> context.freeze(item));
        assertThrows(BusinessException.class, () -> context.freeze(item));

        verifyNoInteractions(drafts, retrieval);
    }

    @Test
    void aPlaceholderCreatedAfterConfirmationConflictsWithTheFrozenTargetIdentity() {
        when(drafts.selectList(any())).thenReturn(List.of(draft(101, 1, 3, "")));

        assertThrows(BusinessException.class,
                () -> context.freeze(item(1, BookContinuationBaseline.empty(), null, null)));

        verifyNoInteractions(retrieval);
    }

    @Test
    void fallsBackToLocatedCanonicalTextWhenItsIndexIsMissingOrStale() {
        var canon = new NovelWikiPage();
        canon.setId(30L);
        canon.setBookId(8L);
        canon.setVersion(4);
        canon.setStatus("CANON");
        canon.setTitle("渡船");
        canon.setCanonical("冻结的现行正典");
        when(drafts.selectList(any())).thenReturn(List.of());
        when(wiki.listCanonPages(8L)).thenReturn(List.of(canon));
        when(rules.read(8L, 1, List.of(), List.of(canon))).thenReturn(facts(List.of()));
        stubChunk(6L, 8L, "SETTING", "索引中的旧正典", 30L, null, null);
        when(retrieval.retrieveWithStatus(eq(8L), anyString(), anyInt())).thenReturn(new RetrievalRouter.Retrieval(
                List.of(recall(6, "SETTING", "索引中的旧正典")), List.of(30L), true));

        var snapshot = freezeAndReload(item(1, BookContinuationBaseline.empty(), null, null));

        assertEquals(List.of(new BookCreationSnapshot.Evidence("WIKI", 30L, 0, 30L, null, null, "4", "冻结的现行正典")),
                snapshot.evidence());
        assertTrue(snapshot.writer(snapshot.outline()).getFrozenEvidence().contains("冻结的现行正典"));
        assertTrue(snapshot.critic("候选正文", snapshot.outline()).getFrozenEvidence().contains("冻结的现行正典"));
    }

    @Test
    void freezesTheSelectedPredecessorAndItsContinuity() {
        var earlierKey = UUID.fromString("2ef6052e-a330-47bd-9df0-23eb510e4f07");
        var earlierCard = new ChapterCard(earlierKey, "前章", "赶路", "抵达小镇", 1600, "第二日");
        var earlier = new BookCreationSnapshot(1, 10L, 8L, 13L, 3L, earlierKey, 1, 1, earlierCard,
                null, null, "第三人称", "简洁", List.of(), "小镇", List.of(), List.of(), List.of(),
                facts(List.of()), List.of(), false);
        String earlierJson = JsonUtil.toJson(earlier);
        when(storage.findSnapshot(18L)).thenReturn(new BookChapterExecutionMapper.Snapshot(18L, 10L,
                earlierKey.toString(), 1, BookCreationSnapshot.fingerprint(earlierJson), earlierJson));
        when(storage.priorCandidates(10L, 1, 1)).thenReturn(List.of(new BookChapterExecutionMapper.Prior(
                15L, earlierKey.toString(), 1, 1, 18L, "抵达小镇",
                "{\"schemaVersion\":1,\"storyTime\":\"第二日\",\"summary\":\"抵达小镇\",\"facts\":[]}")));
        when(drafts.selectList(any())).thenReturn(List.of());
        when(wiki.listCanonPages(8L)).thenReturn(List.of());
        when(rules.read(8L, 2, List.of(), List.of())).thenReturn(facts(List.of()));
        when(retrieval.retrieveWithStatus(eq(8L), anyString(), anyInt())).thenReturn(
                new RetrievalRouter.Retrieval(List.of(), List.of(), false));

        var snapshot = freezeAndReload(item(2, BookContinuationBaseline.empty(), null, null));

        assertEquals(List.of(15L), snapshot.priorCandidates().stream().map(BookCreationSnapshot.PriorCandidate::id).toList());
        assertEquals("抵达小镇", snapshot.priorCandidates().get(0).continuity().getAsJsonObject().get("summary").getAsString());
        assertTrue(snapshot.writer(snapshot.outline()).getStoryDigest().contains("抵达小镇"));
        verify(storage).priorCandidates(10L, 1, 1);

        var originalRow = storedRow;
        when(drafts.selectList(any())).thenReturn(List.of(draft(41, 1, 3, "抵达小镇")));
        when(storage.adoptedDrafts(10L, 2)).thenReturn(List.of(new DraftRef(41, 1, 3)));
        when(storage.findSnapshotId(10L, key.toString(), originalRow.fingerprint())).thenReturn(originalRow.id());
        var existing = context.freeze(item(2, BookContinuationBaseline.empty(), null, null));
        assertEquals(originalRow.fingerprint(), existing.fingerprint());
        assertEquals(originalRow.id(), existing.id());
    }

    @Test
    void continuationKeepsVerifiedEvidenceAndItsVersionsAcrossSourceChanges() {
        var baseline = new BookContinuationBaseline(2, List.of(new DraftRef(100, 1, 7)), List.of());
        var opening = draft(100, 1, 7, "核实版本的前文");
        var canon = new NovelWikiPage();
        canon.setId(30L);
        canon.setBookId(8L);
        canon.setVersion(3);
        canon.setStatus("CANON");
        canon.setEntityType("CHARACTER");
        canon.setTitle("角色");
        canon.setCanonical("冻结Wiki原文");
        when(drafts.selectList(any())).thenReturn(List.of(opening));
        // 最近章摘录按 id 定点补取全文（投影后元数据行不带 content）
        when(drafts.selectBatchIds(any())).thenReturn(List.of(opening));
        when(wiki.listCanonPages(8L)).thenReturn(List.of(canon));
        when(rules.read(eq(8L), eq(2), any(), eq(List.of(canon)))).thenReturn(facts(List.of(canon)));
        var source = new NovelKbSource();
        source.setId(15L);
        source.setBookId(8L);
        source.setChecksum("source-v1");
        source.setStatus("READY");
        when(sources.selectById(15L)).thenReturn(source);
        stubChunk(1, 8, "CHAPTER", "旧向量前文", null, null, 1);
        stubChunk(2, 8, "CHAPTER", "本章正文", null, null, 2);
        stubChunk(3, 8, "CHAPTER", "未来章正文", null, null, 3);
        stubChunk(4, 99, "REFERENCE", "外书证据", null, 15L, null);
        stubChunk(5, 8, "REFERENCE", "不同的新正文", null, 15L, null);
        stubChunk(6, 8, "SETTING", "冻结Wiki原文", 30L, null, null);
        stubChunk(7, 8, "REFERENCE", "冻结素材", null, 15L, null);
        when(retrieval.retrieveWithStatus(eq(8L), anyString(), anyInt())).thenReturn(new RetrievalRouter.Retrieval(List.of(
                recall(1, "CHAPTER", "旧向量前文"), recall(2, "CHAPTER", "本章正文"), recall(3, "CHAPTER", "未来章正文"),
                recall(4, "REFERENCE", "外书证据"), recall(5, "REFERENCE", "旧素材向量"),
                recall(6, "SETTING", "冻结Wiki原文"), recall(7, "REFERENCE", "冻结素材"),
                recall(8, "REFERENCE", "删除的证据")), List.of(30L), false));

        var snapshot = freezeAndReload(item(2, baseline, null, null));
        var row = storedRow;
        opening.setContent("更新后的前文");
        canon.setCanonical("更新后的Wiki");
        canon.setVersion(4);
        source.setChecksum("source-v2");
        var reloaded = context.load(row.id(), row.fingerprint(), 10L, key, 8L, 13L);
        assertEquals(List.of("核实版本的前文", "冻结Wiki原文", "冻结素材"),
                reloaded.evidence().stream().map(BookCreationSnapshot.Evidence::text).toList());
        assertEquals(snapshot.writer(snapshot.outline()).getFrozenEvidence(),
                reloaded.critic("候选正文", reloaded.outline()).getFrozenEvidence());
        assertEquals("冻结Wiki原文", reloaded.rules("候选正文", reloaded.outline())
                .getFrozenFacts().characterPages().get(0).getCanonical());
        assertEquals(7L, reloaded.priorDrafts().get(0).revision());
        assertEquals(3, reloaded.wiki().get(0).version());
        assertThrows(BusinessException.class, () -> context.load(999L, row.fingerprint(), 10L, key, 8L, 13L));
        assertThrows(BusinessException.class, () -> context.load(row.id(), "1".repeat(64), 10L, key, 8L, 13L));
    }

    /** O(全书) 回归：前文行批量查询只投影元数据列（不 select content 全文），摘录靠按 id 补取。 */
    @Test
    void priorDraftQueryProjectsMetadataOnly() {
        var baseline = new BookContinuationBaseline(2, List.of(new DraftRef(100, 1, 7)), List.of());
        // 前文正文 id 不匹配仍强校验冲突（投影查询不变）
        when(drafts.selectList(any())).thenReturn(List.of(draft(999, 1, 8, "新版本")));

        assertThrows(BusinessException.class, () -> context.freeze(item(2, baseline, null, null)));

        var captor = ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(drafts).selectList(captor.capture());
        String rawSelect = ((com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<CreateBook>) captor.getValue())
                .getSqlSelect();
        String select = rawSelect == null ? "" : rawSelect.toLowerCase();
        assertTrue(select.contains("contentrevision"), "应投影 contentRevision: " + select);
        boolean selectsContent = java.util.Arrays.stream(select.split(","))
                .map(String::trim).anyMatch("content"::equals);
        assertTrue(!selectsContent, "不应投影 content 全文列: " + select);
    }

    @Test
    void priorTextRevisionDriftRebindsToCurrentTextWhenNoChapterAdoptedYet() {
        // 回归：任务创建后作者修订了前文（修订号前进），本任务尚未采用任何章 → 续写按当前正文重绑基线，
        // 不应因绑定修订号过期而卡住（「后续开始创作」）
        var baseline = new BookContinuationBaseline(2, List.of(new DraftRef(100, 1, 7)), List.of());
        var current = draft(100, 1, 8, "更新后的前文");
        when(drafts.selectList(any())).thenReturn(List.of(current));
        when(drafts.selectBatchIds(any())).thenReturn(List.of(current));
        when(storage.adoptedDrafts(10L, 2)).thenReturn(List.of());
        when(wiki.listCanonPages(8L)).thenReturn(List.of());
        when(rules.read(eq(8L), eq(2), any(), any())).thenReturn(facts(List.of()));
        when(retrieval.retrieveWithStatus(eq(8L), anyString(), anyInt())).thenReturn(
                new RetrievalRouter.Retrieval(List.of(), List.of(), false));

        var snapshot = freezeAndReload(item(2, baseline, null, null));

        assertEquals(8, snapshot.priorDrafts().get(0).revision());
        assertEquals("更新后的前文", snapshot.priorDrafts().get(0).excerpt());
    }

    @Test
    void priorTextDriftStillConflictsOnceAnyChapterIsAdopted() {
        // 已有采用章时前文必须保持冻结，避免已生成候选的输入被静默改变
        var baseline = new BookContinuationBaseline(2, List.of(new DraftRef(100, 1, 7)), List.of());
        when(drafts.selectList(any())).thenReturn(List.of(draft(100, 1, 8, "新版本")));
        when(storage.adoptedDrafts(10L, 2)).thenReturn(List.of(new DraftRef(100, 1, 7)));

        assertThrows(BusinessException.class, () -> context.freeze(item(2, baseline, null, null)));
        verifyNoInteractions(retrieval);
    }

    @Test
    void adoptionFreezeRebindsStalePriorBaselineAfterFirstChapterAdopted() {
        // 采用校验允许基线前缀修订号过期，但快照必须保留实际正文修订号，供候选快照指纹比对兜底
        var key3 = UUID.fromString("2ef6052e-a330-47bd-9df0-23eb510e4f07");
        var baseline = new BookContinuationBaseline(3,
                List.of(new DraftRef(100, 1, 7), new DraftRef(101, 2, 6)), List.of());
        var current1 = draft(100, 1, 8, "第一章当前正文");
        var current2 = draft(101, 2, 7, "第二章当前正文");
        var adopted3 = draft(200, 3, 1, "第三章已采用");
        when(drafts.selectList(any())).thenReturn(List.of(current1, current2, adopted3));
        when(drafts.selectBatchIds(any())).thenReturn(List.of(current1, current2, adopted3));
        when(storage.adoptedDrafts(10L, 4)).thenReturn(List.of(new DraftRef(200, 3, 1)));
        var earlierCard = new ChapterCard(key3, "前章", "赶路", "抵达小镇", 1600, "第三日");
        var earlier = new BookCreationSnapshot(1, 10L, 8L, 13L, 3L, key3, 3, 1, earlierCard,
                null, null, "第三人称", "简洁", List.of(), "小镇",
                List.of(new BookCreationSnapshot.PriorDraft(100, 1, 8, "第一章", "尾部一"),
                        new BookCreationSnapshot.PriorDraft(101, 2, 7, "第二章", "尾部二")),
                List.of(), List.of(), facts(List.of()), List.of(), false);
        String earlierJson = JsonUtil.toJson(earlier);
        when(storage.findSnapshot(18L)).thenReturn(new BookChapterExecutionMapper.Snapshot(18L, 10L,
                key3.toString(), 1, BookCreationSnapshot.fingerprint(earlierJson), earlierJson));
        when(storage.priorCandidates(10L, 3, 3)).thenReturn(List.of(new BookChapterExecutionMapper.Prior(
                27L, key3.toString(), 3, 1, 18L, "第三章前稿",
                "{\"schemaVersion\":1,\"storyTime\":\"第三日\",\"summary\":\"抵达小镇\",\"facts\":[]}")));
        when(wiki.listCanonPages(8L)).thenReturn(List.of());
        when(rules.read(eq(8L), eq(4), any(), any())).thenReturn(facts(List.of()));
        when(retrieval.retrieveWithStatus(eq(8L), anyString(), anyInt())).thenReturn(
                new RetrievalRouter.Retrieval(List.of(), List.of(), false));
        var item = item(4, baseline, null, null);

        var snapshot = freezeAndReload(item, true);

        assertEquals(List.of(8L, 7L), snapshot.priorDrafts().stream()
                .map(BookCreationSnapshot.PriorDraft::revision).toList());
    }

    @Test
    void versionConflictStopsBeforeRetrievalAndSnapshotWrite() {
        var baseline = new BookContinuationBaseline(2, List.of(new DraftRef(100, 1, 7)), List.of());
        // 前文正文缺失仍强校验冲突，且在校验阶段即中断，不触达检索与快照写入
        when(drafts.selectList(any())).thenReturn(List.of());

        assertThrows(BusinessException.class, () -> context.freeze(item(2, baseline, null, null)));

        verifyNoInteractions(retrieval);
        verify(storage, never()).insertSnapshot(eq(10L), anyString(), anyInt(), anyString(), anyString());
    }

    private BookChapterExecutionMapper.Snapshot storedRow;

    private BookCreationSnapshot freezeAndReload(BookChapterExecutionMapper.Item item) {
        return freezeAndReload(item, false);
    }

    private BookCreationSnapshot freezeAndReload(BookChapterExecutionMapper.Item item, boolean forAdoption) {
        when(storage.findSnapshotId(eq(10L), eq(key.toString()), anyString())).thenReturn(null);
        when(storage.insertSnapshot(eq(10L), eq(key.toString()), eq(1), anyString(), anyString())).thenReturn(19L);
        var json = ArgumentCaptor.forClass(String.class);
        if (forAdoption) {
            var frozen = context.freezeForAdoption(item);
            verify(storage).insertSnapshot(eq(10L), eq(item.chapterKey()), eq(1), eq(frozen.fingerprint()), json.capture());
            storedRow = new BookChapterExecutionMapper.Snapshot(19L, 10L, item.chapterKey(), 1, frozen.fingerprint(), json.getValue());
            when(storage.findSnapshot(19L)).thenReturn(storedRow);
            return context.load(19L, frozen.fingerprint(), 10L, UUID.fromString(item.chapterKey()), 8L, 13L);
        }
        var frozen = context.freeze(item);
        verify(storage).insertSnapshot(eq(10L), eq(key.toString()), eq(1), eq(frozen.fingerprint()), json.capture());
        storedRow = new BookChapterExecutionMapper.Snapshot(19L, 10L, key.toString(), 1, frozen.fingerprint(), json.getValue());
        when(storage.findSnapshot(19L)).thenReturn(storedRow);
        return context.load(19L, frozen.fingerprint(), 10L, key, 8L, 13L);
    }

    private BookChapterExecutionMapper.Item item(int ordinal, BookContinuationBaseline baseline, Long placeholder,
                                                  Long placeholderRevision) {
        var intent = new Intent("全书故事与结局", 1800, 1, 1800, "第三人称", "简洁", List.of(), List.of("禁止改名"));
        var card = new ChapterCard(key, "渡口", "找到渡船", "遇到旧友", 1800, "第三日");
        String json = JsonUtil.toJson(baseline);
        return new BookChapterExecutionMapper.Item(10L, 8L, 13L, 3L, key.toString(), ordinal, 1800, 0, null,
                placeholder, placeholderRevision, json, json, JsonUtil.toJson(intent), JsonUtil.toJson(card));
    }

    private static CreateBook draft(long id, int number, long revision, String text) {
        var row = new CreateBook();
        row.setBookId(8L);
        row.setId(id);
        row.setNumber(number);
        row.setContentRevision(revision);
        row.setContent(text);
        return row;
    }

    private void stubChunk(long id, long bookId, String type, String text, Long page, Long source, Integer chapter) {
        var row = new NovelRagChunk();
        row.setId(id);
        row.setBookId(bookId);
        row.setStatus("READY");
        row.setChunkType(type);
        row.setContent(text);
        row.setPageId(page);
        row.setSourceId(source);
        row.setChapterNum(chapter);
        row.setSeq(0);
        when(chunks.selectById(id)).thenReturn(row);
    }

    private static RetrievalRouter.Evidence recall(long id, String kind, String text) {
        return new RetrievalRouter.Evidence(id, null, null, null, kind, text, null);
    }

    private static FrozenRuleFacts facts(List<NovelWikiPage> pages) {
        return new FrozenRuleFacts(pages, List.of(), Map.of(), Map.of(), Map.of(), List.of(), List.of(), List.of(),
                List.of(), Map.of(), Set.of(), Set.of(), Map.of());
    }
}
