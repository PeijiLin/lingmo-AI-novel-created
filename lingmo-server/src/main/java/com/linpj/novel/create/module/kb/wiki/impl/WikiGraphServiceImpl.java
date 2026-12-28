package com.linpj.novel.create.module.kb.wiki.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.module.book.mapper.CreateBookMapper;
import com.linpj.novel.create.module.kb.mapper.NovelWikiEdgeMapper;
import com.linpj.novel.create.module.kb.mapper.NovelWikiPageMapper;
import com.linpj.novel.create.module.book.pojo.CharacterRelationships;
import com.linpj.novel.create.module.book.pojo.CreateBook;
import com.linpj.novel.create.module.kb.pojo.NovelWikiEdge;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.linpj.novel.create.module.book.service.CharacterRelationshipsService;
import com.linpj.novel.create.module.kb.wiki.WikiGraphService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 图谱读模型：默认只取 CANON 页、当前章号生效的角色关系；同键去重且 Wiki 边优先。
 */
@Service
public class WikiGraphServiceImpl implements WikiGraphService {

    /** 页面映射器 */
    private final NovelWikiPageMapper pageMapper;
    /** 边缘映射器 */
    private final NovelWikiEdgeMapper edgeMapper;
    /** 关系服务 */
    private final CharacterRelationshipsService relationshipsService;
    /** 创建书籍映射器 */
    private final CreateBookMapper createBookMapper;

    public WikiGraphServiceImpl(NovelWikiPageMapper pageMapper,
                                NovelWikiEdgeMapper edgeMapper,
                                CharacterRelationshipsService relationshipsService,
                                CreateBookMapper createBookMapper) {
        this.pageMapper = pageMapper;
        this.edgeMapper = edgeMapper;
        this.relationshipsService = relationshipsService;
        this.createBookMapper = createBookMapper;
    }

    @Override
    public Map<String, Object> graph(Long bookId, Integer chapter, boolean includeDraft) {
        LambdaQueryWrapper<NovelWikiPage> pageQuery = new LambdaQueryWrapper<NovelWikiPage>()
                .eq(NovelWikiPage::getBookId, bookId);
        if (includeDraft) {
            pageQuery.ne(NovelWikiPage::getStatus, "DEPRECATED");
        } else {
            pageQuery.eq(NovelWikiPage::getStatus, "CANON");
        }
        List<NovelWikiPage> pages = pageMapper.selectList(pageQuery.orderByAsc(NovelWikiPage::getId));

        List<Map<String, Object>> nodes = new ArrayList<>();
        Set<Long> pageIds = new HashSet<>();
        Map<Long, Long> characterPage = new HashMap<>();
        for (NovelWikiPage page : pages) {
            pageIds.add(page.getId());
            if ("CHARACTER".equals(page.getEntityType()) && page.getEntityId() != null) {
                characterPage.putIfAbsent(page.getEntityId(), page.getId());
            }
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("id", page.getId());
            node.put("pageId", page.getId());
            node.put("title", page.getTitle());
            node.put("entityType", page.getEntityType());
            node.put("status", page.getStatus());
            nodes.add(node);
        }

        List<Map<String, Object>> edges = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (!pageIds.isEmpty()) {
            for (NovelWikiEdge edge : edgeMapper.selectList(new LambdaQueryWrapper<NovelWikiEdge>()
                    .eq(NovelWikiEdge::getBookId, bookId)
                    .eq(NovelWikiEdge::getStatus, "ACTIVE")
                    .in(NovelWikiEdge::getFromPageId, pageIds)
                    .in(NovelWikiEdge::getToPageId, pageIds))) {
                String key = key(edge.getFromPageId(), edge.getToPageId(), edge.getRelationType());
                if (!seen.add(key)) {
                    continue;
                }
                edges.add(edge(edge.getFromPageId(), edge.getToPageId(), edge.getRelationType(),
                        edge.getDescription(), edge.getChapterNum(), edge.getConfidence(), "WIKI"));
            }
            Integer effective = chapter != null ? chapter : maxChapter(bookId);
            for (CharacterRelationships rel : relationshipsService.listActive(bookId, effective)) {
                Long from = characterPage.get(rel.getFromCharacterId());
                Long to = characterPage.get(rel.getToCharacterId());
                if (from == null || to == null || from.equals(to)) {
                    continue;
                }
                String type = rel.getRelationshipType() == null ? "OTHER"
                        : rel.getRelationshipType().strip().toUpperCase(Locale.ROOT);
                String key = key(from, to, type);
                if (!seen.add(key)) {
                    continue;
                }
                edges.add(edge(from, to, type, rel.getDescription(), effective, null, "RELATIONSHIP"));
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("nodes", nodes);
        result.put("edges", edges);
        return result;
    }

    /** 最大值章节 */
    private Integer maxChapter(Long bookId) {
        CreateBook last = createBookMapper.selectOne(new LambdaQueryWrapper<CreateBook>()
                .eq(CreateBook::getBookId, bookId)
                .orderByDesc(CreateBook::getNumber)
                .last("limit 1"));
        return last == null ? null : last.getNumber();
    }

    /** 键 */
    private static String key(Long from, Long to, String relation) {
        return from + "|" + to + "|" + (relation == null ? "OTHER" : relation.toUpperCase(Locale.ROOT));
    }

    /** 边缘 */
    private static Map<String, Object> edge(Long from, Long to, String relation, String description,
                                            Integer chapterNum, Double confidence, String source) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("from", from);
        item.put("to", to);
        item.put("relationType", relation);
        item.put("description", description);
        item.put("chapterNum", chapterNum);
        item.put("confidence", confidence);
        item.put("source", source);
        return item;
    }
}
