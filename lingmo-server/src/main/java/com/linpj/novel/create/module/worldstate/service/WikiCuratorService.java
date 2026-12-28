package com.linpj.novel.create.module.worldstate.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.module.creation.agent.WikiCuratorAgent;
import com.linpj.novel.create.module.kb.mapper.NovelWikiEdgeMapper;
import com.linpj.novel.create.module.kb.pojo.NovelWikiAnchor;
import com.linpj.novel.create.module.kb.pojo.NovelWikiEdge;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.linpj.novel.create.module.creation.pipeline.model.WikiDelta;
import com.linpj.novel.create.module.kb.ingest.EmbeddingIndexService;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 定稿策展：只把正文中可验证的叙事事实追加到正典页，并幂等写图谱边。
 * 单条失败不影响其他条目；整体失败只记日志，绝不阻塞定稿/章节保存。
 *
 * @author HL
 */
@Service
public class WikiCuratorService {

    /** CANONLIMIT */
    static final int CANON_LIMIT = 4000;
    /** KEEPRECENTCHAPTERS */
    private static final int KEEP_RECENT_CHAPTERS = 5;
    /** CHAPTERLINE */
    private static final Pattern CHAPTER_LINE = Pattern.compile("^第(\\d+)章[:：]");
    /** ENTITYTYPES集合 */
    private static final Set<String> ENTITY_TYPES =
            Set.of("CHARACTER", "LOCATION", "FACTION", "ITEM", "WORLD_RULE");
    /** RELATIONTYPES集合 */
    private static final Set<String> RELATION_TYPES =
            Set.of("MENTOR", "FAMILY", "ALLY", "ENEMY", "SUBORDINATE", "ROMANCE", "OTHER");

    /** 日志 */
    private static final Logger log = LoggerFactory.getLogger(WikiCuratorService.class);

    /** 整理器智能体 */
    private final WikiCuratorAgent curatorAgent;
    /** Wiki页面服务 */
    private final WikiPageService wikiPageService;
    /** 边缘映射器 */
    private final NovelWikiEdgeMapper edgeMapper;
    /** 嵌入向量索引服务 */
    private final EmbeddingIndexService embeddingIndexService;

    public WikiCuratorService(WikiCuratorAgent curatorAgent, WikiPageService wikiPageService,
                              NovelWikiEdgeMapper edgeMapper, EmbeddingIndexService embeddingIndexService) {
        this.curatorAgent = curatorAgent;
        this.wikiPageService = wikiPageService;
        this.edgeMapper = edgeMapper;
        this.embeddingIndexService = embeddingIndexService;
    }

    /** @return 本次实际更新/新建的页数（0 表示无可策展内容或全部被校验丢弃） */
    public int curate(Long bookId, Long chapterId, Integer chapterNum, String title, String content) {
        if (bookId == null || chapterNum == null || content == null || content.isBlank()) {
            return 0;
        }
        try {
            WikiCuratorAgent.CurateResult result = curatorAgent.curate(bookId, title, chapterNum, content);
            WikiDelta delta = result == null ? null : result.delta();
            if (delta == null) {
                // 无结果不是「本章无事实」：当整体失败向上抛，由结算退避重试（旧链路消费者同样 nack）
                throw new IllegalStateException("Wiki 策展无结果（delta 为空）");
            }
            Map<String, Long> entityPages = new HashMap<>();
            int updated = 0;
            java.util.List<SettingReindexException> reindexFailures = new java.util.ArrayList<>();
            for (WikiDelta.Fact fact : safeFacts(delta)) {
                try {
                    Long pageId = curateFact(bookId, chapterId, chapterNum, content, fact);
                    if (pageId != null) {
                        entityPages.putIfAbsent(fact.getName(), pageId);
                        updated++;
                    }
                } catch (SettingReindexException e) {
                    // 页卡已落库、仅向量片段没建成：不隔离，整章记失败让上层退避重试（重试时重建片段自愈）
                    reindexFailures.add(e);
                } catch (Exception e) {
                    log.warn("Wiki 策展单条事实失败（隔离，继续其他条目）: bookId={}, chapterNum={}, fact={}, error={}",
                            bookId, chapterNum, fact.getName(), e.getMessage());
                }
            }
            for (WikiDelta.Relation relation : safeRelations(delta)) {
                try {
                    upsertEdge(bookId, chapterId, chapterNum, content, relation, entityPages);
                } catch (Exception e) {
                    log.warn("Wiki 策展单条关系失败（隔离）: bookId={}, chapterNum={}, relation={}, error={}",
                            bookId, chapterNum, relation.getRelationType(), e.getMessage());
                }
            }
            if (!reindexFailures.isEmpty()) {
                throw new IllegalStateException("Wiki SETTING 片段重建失败 " + reindexFailures.size()
                        + " 条: " + reindexFailures.get(0).getMessage(), reindexFailures.get(0));
            }
            return updated;
        } catch (IllegalStateException e) {
            log.error("Wiki 定稿策展整体失败（向上抛，由上层退避/重投）: bookId={}, chapterNum={}, error={}",
                    bookId, chapterNum, e.getMessage());
            throw e;
        } catch (Exception e) {
            log.error("Wiki 定稿策展整体失败（向上抛，由上层退避/重投）: bookId={}, chapterNum={}", bookId, chapterNum, e);
            throw new IllegalStateException("Wiki 定稿策展整体失败", e);
        }
    }

    /** 安全事实 */
    private static List<WikiDelta.Fact> safeFacts(WikiDelta delta) {
        return delta.getFacts() == null ? List.of() : delta.getFacts().stream()
                .filter(java.util.Objects::nonNull).toList();
    }

    /** 安全Relations */
    private static List<WikiDelta.Relation> safeRelations(WikiDelta delta) {
        return delta.getRelations() == null ? List.of() : delta.getRelations().stream()
                .filter(java.util.Objects::nonNull).toList();
    }

    /** 整理事实 */
    private Long curateFact(Long bookId, Long chapterId, Integer chapterNum, String content, WikiDelta.Fact fact) {
        String name = fact.getName() == null ? null : fact.getName().strip();
        String quote = fact.getQuote() == null ? null : fact.getQuote().strip();
        String type = fact.getEntityType() == null ? "" : fact.getEntityType().strip().toUpperCase(java.util.Locale.ROOT);
        String append = fact.getCanonicalAppend() == null ? "" : fact.getCanonicalAppend().strip();
        if (name == null || name.isBlank() || quote == null || quote.isBlank()
                || append.isBlank() || !ENTITY_TYPES.contains(type)) {
            return null;
        }
        // 幻觉防线：引文必须逐字命中正文，实体名必须出现在正文或引文中
        if (!content.contains(quote) || (!content.contains(name) && !quote.contains(name))) {
            log.debug("策展事实被引文校验丢弃: name={}, quote={}", name, quote);
            return null;
        }
        NovelWikiPage located = wikiPageService.locateByAlias(bookId, name);
        NovelWikiPage page;
        if (located != null && !"DEPRECATED".equals(located.getStatus())) {
            page = located;
        } else {
            List<String> aliases = new ArrayList<>();
            aliases.add(name);
            if (fact.getAliases() != null) {
                fact.getAliases().stream().filter(a -> a != null && !a.isBlank()).forEach(aliases::add);
            }
            page = wikiPageService.createPage(bookId, type, null, name,
                    "第" + chapterNum + "章：" + append, null, aliases);
        }
        if (page == null || page.getId() == null) {
            return null;
        }
        // 乐观并发：读到与写回之间作者改过该页则跳过本章（作者优先）
        NovelWikiPage latest = wikiPageService.getPage(page.getId());
        if (latest == null || "DEPRECATED".equals(latest.getStatus())) {
            return null;
        }
        Date before = page.getUpdatedAt();
        Date now = latest.getUpdatedAt();
        if (before != null && now != null && !before.equals(now)) {
            log.warn("策展跳过（作者刚编辑过该页）: pageId={}, chapterNum={}", page.getId(), chapterNum);
            return null;
        }
        String newCanonical = appendFact(latest.getCanonical(), chapterNum, append);
        if (!newCanonical.equals(latest.getCanonical())) {
            wikiPageService.editPage(page.getId(), null, newCanonical, null);
        }
        // 重索引不随正文变更短路：上次重建失败被退避重试时正文已落库、旧判断会永远跳过重建，片段再也追不回来
        reindexSetting(bookId, page.getId(), newCanonical);
        NovelWikiAnchor anchor = new NovelWikiAnchor();
        anchor.setBookId(bookId);
        anchor.setPageId(page.getId());
        anchor.setField("CANON");
        anchor.setSourceType("CHAPTER");
        anchor.setSourceId(chapterId);
        anchor.setChapterNum(chapterNum);
        anchor.setQuote(quote.length() > 500 ? quote.substring(0, 500) : quote);
        anchor.setConfidence(fact.getConfidence() == null ? 1.0 : Math.max(0, Math.min(1, fact.getConfidence())));
        wikiPageService.appendAnchorIfAbsent(anchor);
        return page.getId();
    }

    /** SETTING 片段重建失败的专用信号：与普通单条事实失败分开，由 curate() 聚合后整章向上抛 */
    private static final class SettingReindexException extends RuntimeException {
        SettingReindexException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** reindex设置 */
    private void reindexSetting(Long bookId, Long pageId, String canonical) {
        if (embeddingIndexService == null) {
            return;
        }
        try {
            embeddingIndexService.indexSettingContent(bookId, pageId, canonical);
        } catch (Exception e) {
            throw new SettingReindexException("SETTING 片段重建失败: pageId=" + pageId + ", error=" + e.getMessage(), e);
        }
    }

    /** 插入或更新边缘 */
    private void upsertEdge(Long bookId, Long chapterId, Integer chapterNum, String content,
                            WikiDelta.Relation relation, Map<String, Long> entityPages) {
        String from = relation.getFrom() == null ? null : relation.getFrom().strip();
        String to = relation.getTo() == null ? null : relation.getTo().strip();
        if (from == null || to == null || from.equals(to) || !content.contains(from) || !content.contains(to)) {
            return;
        }
        Long fromPage = entityPages.get(from);
        Long toPage = entityPages.get(to);
        if (fromPage == null) fromPage = pageIdOf(bookId, from);
        if (toPage == null) toPage = pageIdOf(bookId, to);
        if (fromPage == null || toPage == null || fromPage.equals(toPage)) {
            return;
        }
        String type = relation.getRelationType() == null ? "OTHER"
                : relation.getRelationType().strip().toUpperCase(java.util.Locale.ROOT);
        if (!RELATION_TYPES.contains(type)) {
            type = "OTHER";
        }
        NovelWikiEdge existing = edgeMapper.selectOne(new LambdaQueryWrapper<NovelWikiEdge>()
                .eq(NovelWikiEdge::getBookId, bookId)
                .eq(NovelWikiEdge::getFromPageId, fromPage)
                .eq(NovelWikiEdge::getToPageId, toPage)
                .eq(NovelWikiEdge::getRelationType, type)
                .last("limit 1"));
        if (existing == null) {
            NovelWikiEdge edge = new NovelWikiEdge();
            edge.setBookId(bookId);
            edge.setFromPageId(fromPage);
            edge.setToPageId(toPage);
            edge.setRelationType(type);
            edge.setDescription(relation.getDescription());
            edge.setSourceChapterId(chapterId);
            edge.setChapterNum(chapterNum);
            edge.setConfidence(relation.getConfidence());
            edge.setStatus("ACTIVE");
            edge.setCreatedAt(new Date());
            edge.setUpdatedAt(new Date());
            edgeMapper.insert(edge);
        } else {
            existing.setDescription(relation.getDescription());
            existing.setSourceChapterId(chapterId);
            existing.setChapterNum(chapterNum);
            if (relation.getConfidence() != null) existing.setConfidence(relation.getConfidence());
            existing.setStatus("ACTIVE");
            existing.setUpdatedAt(new Date());
            edgeMapper.updateById(existing);
        }
    }

    /** 页面ID */
    private Long pageIdOf(Long bookId, String name) {
        NovelWikiPage page = wikiPageService.locateByAlias(bookId, name);
        return page == null || "DEPRECATED".equals(page.getStatus()) ? null : page.getId();
    }

    /**
     * 追加"第N章：事实"并做 4000 字上限压缩：保留基础设定 + 最近 5 章，更早章节压成一行。
     * 同章同事实重复定稿不重复追加（幂等）。
     */
    static String appendFact(String existing, int chapterNum, String fact) {
        String text = fact == null ? "" : fact.strip();
        if (text.isEmpty()) {
            return existing;
        }
        String line = "第" + chapterNum + "章：" + text;
        String base = existing == null ? "" : existing.strip();
        List<String> baseLines = new ArrayList<>();
        Map<Integer, String> chapterLines = new TreeMap<>();
        for (String raw : base.split("\\R")) {
            String l = raw.strip();
            if (l.isEmpty()) continue;
            Matcher matcher = CHAPTER_LINE.matcher(l);
            if (matcher.find()) {
                try {
                    chapterLines.putIfAbsent(Integer.parseInt(matcher.group(1)), l);
                } catch (NumberFormatException ignored) {
                    baseLines.add(l);
                }
            } else {
                baseLines.add(l);
            }
        }
        String same = chapterLines.get(chapterNum);
        if (same != null && same.endsWith(text)) {
            return existing;
        }
        chapterLines.put(chapterNum, line);
        String baseText = String.join("\n", baseLines);
        if (baseText.length() > 800) {
            baseText = baseText.substring(0, 800) + "…";
        }
        List<Integer> nums = new ArrayList<>(chapterLines.keySet());
        Collections.sort(nums);
        StringBuilder sb = new StringBuilder();
        if (nums.size() > KEEP_RECENT_CHAPTERS) {
            sb.append(baseText).append("\n（更早章节事实已压缩）\n");
            nums = new ArrayList<>(nums.subList(nums.size() - KEEP_RECENT_CHAPTERS, nums.size()));
        } else if (!baseText.isEmpty()) {
            sb.append(baseText).append('\n');
        }
        for (int num : nums) {
            sb.append(chapterLines.get(num)).append('\n');
        }
        String result = sb.toString().strip();
        if (result.length() > CANON_LIMIT) {
            result = "（更早章节事实已压缩）\n"
                    + result.substring(result.length() - (CANON_LIMIT - "（更早章节事实已压缩）\n".length()));
        }
        return result;
    }
}
