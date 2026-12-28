package com.linpj.novel.create.module.worldstate.rule;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationSnapshot.PriorDraft;
import com.linpj.novel.create.common.config.properties.PipelineRulesProperties;
import com.linpj.novel.create.module.book.mapper.BookChapterMapper;
import com.linpj.novel.create.module.book.pojo.BookChapter;
import com.linpj.novel.create.module.book.pojo.CharacterRelationships;
import com.linpj.novel.create.module.worldstate.pojo.NovelPlotThread;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.linpj.novel.create.module.book.pojo.CharacterCardsVo;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import com.linpj.novel.create.module.book.service.CharacterRelationshipsService;
import com.linpj.novel.create.module.worldstate.service.CharacterStateService;
import com.linpj.novel.create.module.worldstate.service.PlotThreadService;
import com.linpj.novel.create.module.worldstate.service.EventTimelineService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import com.linpj.novel.create.module.worldstate.service.RuleExemptionService;

/** 书籍规则事实Reader类 */
@Component
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookRuleFactsReader {
    /** 章节 */
    private final BookChapterMapper chapters;
    /** 卡片 */
    private final CharacterCardsService cards;
    /** 状态 */
    private final CharacterStateService states;
    /** 关系 */
    private final CharacterRelationshipsService relationships;
    /** 线程 */
    private final PlotThreadService threads;
    /** 事件 */
    private final EventTimelineService events;
    /** 豁免 */
    private final RuleExemptionService exemptions;
    /** 配置 */
    private final PipelineRulesProperties configuration;

    public BookRuleFactsReader(BookChapterMapper chapters, CharacterCardsService cards,
                               CharacterStateService states, CharacterRelationshipsService relationships,
                               PlotThreadService threads, EventTimelineService events,
                               RuleExemptionService exemptions, PipelineRulesProperties configuration) {
        this.chapters = chapters;
        this.cards = cards;
        this.states = states;
        this.relationships = relationships;
        this.threads = threads;
        this.events = events;
        this.exemptions = exemptions;
        this.configuration = configuration;
    }

    /** 读取 */
    public FrozenRuleFacts read(long bookId, int ordinal, List<PriorDraft> verifiedPrefix, List<NovelWikiPage> pages) {
        var numbers = publishedDraftNumbers(bookId, verifiedPrefix);
        var characters = cards.getCharacterCardsByProjectId(bookId).stream()
                .sorted(Comparator.comparing(CharacterCardsVo::getId)).map(BookRuleFactsReader::identity).toList();
        var ids = characters.stream().map(CharacterCardsVo::getId).toList();
        var locations = states.findLocations(bookId, ids).entrySet().stream()
                .filter(e -> inPrefix(numbers, e.getValue().chapterId()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        var establishedIds = locations.keySet().stream().sorted().toList();
        var held = new LinkedHashMap<Long, Set<String>>();
        states.findHeldItemNames(bookId, establishedIds).forEach((id, items) -> held.put(id, new TreeSet<>(items)));
        var edges = relationships.list(new LambdaQueryWrapper<CharacterRelationships>()
                .eq(CharacterRelationships::getBookId, bookId).orderByAsc(CharacterRelationships::getId));
        var active = threads.listActiveThreads(bookId).stream().filter(t -> available(t, numbers))
                .sorted(Comparator.comparing(NovelPlotThread::getId)).toList();
        var secrets = threads.listSecretThreads(bookId).stream().filter(t -> available(t, numbers))
                .sorted(Comparator.comparing(NovelPlotThread::getId)).toList();
        var timeline = events.timelineOf(bookId).stream().filter(e -> inPrefix(numbers, e.getChapterId())).toList();
        var statuses = configuration.getStatus().keySet().stream()
                .collect(Collectors.toMap(id -> id, configuration::resolve));
        return new FrozenRuleFacts(pages.stream().filter(p -> "CHARACTER".equals(p.getEntityType())).toList(),
                characters, states.findAliveStatuses(bookId, establishedIds), held, locations, edges, active, secrets,
                timeline, numbers, new TreeSet<>(exemptions.listExemptedRules(bookId)),
                new TreeSet<>(exemptions.listProtectedRules(bookId, (long) ordinal)), statuses);
    }

    /** 已发布草稿数量 */
    private Map<Long, Integer> publishedDraftNumbers(long bookId, List<PriorDraft> verifiedPrefix) {
        if (verifiedPrefix.isEmpty()) {
            return Map.of();
        }
        var drafts = verifiedPrefix.stream().collect(Collectors.toMap(PriorDraft::id, Function.identity()));
        var publications = chapters.selectList(new LambdaQueryWrapper<BookChapter>()
                .eq(BookChapter::getBookId, bookId).between(BookChapter::getChapterNum, 1, verifiedPrefix.size()));
        Map<Long, Integer> result = new LinkedHashMap<>();
        for (var published : publications) {
            var draft = drafts.get(published.getSourceDraftId());
            if (draft != null && Objects.equals(published.getBookId(), bookId)
                    && Objects.equals(published.getChapterNum(), draft.ordinal())
                    && Objects.equals(published.getSourceContentRevision(), draft.revision())) {
                // ChapterFinalizedConsumer uses the draft ID even when publication has its own ID.
                result.put(draft.id(), draft.ordinal());
            }
        }
        return result;
    }

    /** 身份 */
    private static CharacterCardsVo identity(CharacterCardsVo card) {
        var result = new CharacterCardsVo();
        result.setId(card.getId());
        result.setName(card.getName());
        return result;
    }

    /** available */
    private static boolean available(NovelPlotThread thread, Map<Long, Integer> numbers) {
        return inPrefix(numbers, thread.getPlantedChapterId())
                && (thread.getResolvedChapterId() == null || inPrefix(numbers, thread.getResolvedChapterId()));
    }

    /** 前缀 */
    private static boolean inPrefix(Map<Long, Integer> numbers, Long chapterId) {
        return chapterId != null && numbers.containsKey(chapterId);
    }
}
