package com.linpj.novel.create.module.kb.wiki.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.kb.mapper.NovelWikiAliasMapper;
import com.linpj.novel.create.module.kb.mapper.NovelWikiAnchorMapper;
import com.linpj.novel.create.module.kb.mapper.NovelWikiPageMapper;
import com.linpj.novel.create.module.kb.pojo.NovelWikiAlias;
import com.linpj.novel.create.module.kb.pojo.NovelWikiAnchor;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Wiki 正典页服务实现（M3）
 *
 * <p>写入口唯一性：作者编辑与 Bootstrap 初始化都走本服务——单一写者约定的 Wiki 侧执行点。
 *
 * @author HL
 */
@Service
public class WikiPageServiceImpl implements WikiPageService {

    /** STATUSDRAFT */
    private static final String STATUS_DRAFT = "DRAFT";
    /** STATUSCANON */
    private static final String STATUS_CANON = "CANON";
    /** STATUSDEPRECATED */
    private static final String STATUS_DEPRECATED = "DEPRECATED";

    /** 页面映射器 */
    private final NovelWikiPageMapper pageMapper;
    /** 别名映射器 */
    private final NovelWikiAliasMapper aliasMapper;
    /** 锚点映射器 */
    private final NovelWikiAnchorMapper anchorMapper;
    /** 边缘映射器 */
    private final com.linpj.novel.create.module.kb.mapper.NovelWikiEdgeMapper edgeMapper;

    public WikiPageServiceImpl(NovelWikiPageMapper pageMapper,
                               NovelWikiAliasMapper aliasMapper,
                               NovelWikiAnchorMapper anchorMapper) {
        this(pageMapper, aliasMapper, anchorMapper, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public WikiPageServiceImpl(NovelWikiPageMapper pageMapper,
                               NovelWikiAliasMapper aliasMapper,
                               NovelWikiAnchorMapper anchorMapper,
                               com.linpj.novel.create.module.kb.mapper.NovelWikiEdgeMapper edgeMapper) {
        this.pageMapper = pageMapper;
        this.aliasMapper = aliasMapper;
        this.anchorMapper = anchorMapper;
        this.edgeMapper = edgeMapper;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public NovelWikiPage upsertPage(NovelWikiPage page, List<String> aliases) {
        validate(page);
        NovelWikiPage existing = findExisting(page);
        if (existing != null) {
            return existing; // 幂等：初始化重复执行不产生重复页
        }
        Date now = new Date();
        page.setId(null);
        page.setStatus(STATUS_CANON);
        page.setVersion(1);
        page.setCreatedAt(now);
        page.setUpdatedAt(now);
        // 并发 bootstrap/建页时先查后插会同时看到不存在，由唯一约束原子去重；
        // 冲突方不再触发 PG 唯一键异常（会污染整个事务），而是回读已提交的赢家页。
        Long insertedId = pageMapper.insertIfAbsent(page);
        if (insertedId == null) {
            existing = findExisting(page);
            if (existing != null) {
                return existing;
            }
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "正典页写入冲突，请重试");
        }
        page.setId(insertedId);
        insertAliases(page.getBookId(), insertedId, aliases);
        return page;
    }

    /** 查找Existing */
    private NovelWikiPage findExisting(NovelWikiPage page) {
        return pageMapper.selectOne(new LambdaQueryWrapper<NovelWikiPage>()
                .eq(NovelWikiPage::getBookId, page.getBookId())
                .eq(NovelWikiPage::getEntityType, page.getEntityType())
                .eq(NovelWikiPage::getEntityKey, page.getEntityKey())
                .last("limit 1"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public NovelWikiPage createPage(Long bookId, String entityType, String entityKey, String title,
                                    String canonical, Object attrs, List<String> aliases) {
        ThrowsUtils.throwIf(bookId == null || bookId <= 0, ErrorCode.PARAMS_ERROR, "书籍ID不能为空");
        ThrowsUtils.throwIf(entityType == null || entityType.isBlank(), ErrorCode.PARAMS_ERROR, "实体类型不能为空");
        ThrowsUtils.throwIf(title == null || title.isBlank(), ErrorCode.PARAMS_ERROR, "标题不能为空");
        String key = (entityKey == null || entityKey.isBlank())
                ? defaultEntityKey(entityType, title) : entityKey.strip();
        NovelWikiPage seed = new NovelWikiPage();
        seed.setBookId(bookId);
        seed.setEntityType(entityType.strip().toUpperCase(java.util.Locale.ROOT));
        seed.setEntityKey(key);
        seed.setTitle(title.strip());
        seed.setCanonical(canonical);
        seed.setAttrs(attrs);
        return upsertPage(seed, aliases);
    }

    /** 默认值实体键 */
    private static String defaultEntityKey(String entityType, String title) {
        String prefix = switch (entityType.toUpperCase(java.util.Locale.ROOT)) {
            case "LOCATION" -> "loc";
            case "FACTION" -> "faction";
            case "ITEM" -> "item";
            case "WORLD_RULE" -> "rule";
            default -> entityType.toLowerCase(java.util.Locale.ROOT);
        };
        String normalized = normalize(title);
        return prefix + ":" + (normalized == null || normalized.isBlank() ? title.strip() : normalized);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public NovelWikiPage editPage(Long pageId, String title, String canonical, Object attrs) {
        NovelWikiPage page = requirePage(pageId);
        boolean changed = false;
        if (title != null && !title.isBlank() && !title.equals(page.getTitle())) {
            page.setTitle(title);
            changed = true;
        }
        if (canonical != null && !canonical.equals(page.getCanonical())) {
            page.setCanonical(canonical);
            changed = true;
        }
        if (attrs != null) {
            page.setAttrs(attrs);
            changed = true;
        }
        if (changed) {
            page.setVersion(page.getVersion() == null ? 1 : page.getVersion() + 1);
            page.setUpdatedAt(new Date());
            pageMapper.updateById(page);
        }
        return page;
    }

    @Override
    public NovelWikiPage changeStatus(Long pageId, String targetStatus) {
        NovelWikiPage page = requirePage(pageId);
        if (STATUS_DEPRECATED.equals(page.getStatus())) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "已废弃页不可变更状态；如需恢复设定请新建页");
        }
        if (STATUS_DRAFT.equals(page.getStatus()) && STATUS_DEPRECATED.equals(targetStatus)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "草稿页请先转正再废弃");
        }
        if (STATUS_CANON.equals(targetStatus) || STATUS_DEPRECATED.equals(targetStatus)) {
            page.setStatus(targetStatus);
            page.setUpdatedAt(new Date());
            pageMapper.updateById(page);
            return page;
        }
        throw new BusinessException(ErrorCode.PARAMS_ERROR, "不支持的状态: " + targetStatus);
    }

    @Override
    public List<String> aliasesOf(Long pageId) {
        return aliasMapper.selectList(new LambdaQueryWrapper<NovelWikiAlias>()
                        .eq(NovelWikiAlias::getPageId, pageId))
                .stream().map(NovelWikiAlias::getAlias).toList();
    }

    @Override
    public Map<Long, List<String>> aliasesByPageIds(java.util.Collection<Long> pageIds) {
        if (pageIds == null || pageIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<String>> byPage = new LinkedHashMap<>();
        aliasMapper.selectList(new LambdaQueryWrapper<NovelWikiAlias>()
                        .in(NovelWikiAlias::getPageId, pageIds))
                .forEach(alias -> byPage
                        .computeIfAbsent(alias.getPageId(), k -> new java.util.ArrayList<>())
                        .add(alias.getAlias()));
        return byPage;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> replaceAliases(Long pageId, List<String> aliases) {
        NovelWikiPage page = requirePage(pageId);
        List<String> distinct = (aliases == null ? List.<String>of() : aliases).stream()
                .filter(a -> a != null && !a.isBlank())
                .map(String::strip)
                .distinct()
                .toList();
        List<Map<String, Object>> skipped = new java.util.ArrayList<>();
        List<String> applied = new java.util.ArrayList<>();
        for (String alias : distinct) {
            NovelWikiAlias occupied = aliasMapper.selectOne(new LambdaQueryWrapper<NovelWikiAlias>()
                    .eq(NovelWikiAlias::getBookId, page.getBookId())
                    .eq(NovelWikiAlias::getNormalized, normalize(alias))
                    .last("limit 1"));
            if (occupied != null && !pageId.equals(occupied.getPageId())) {
                skipped.add(Map.of("alias", alias, "pageId", occupied.getPageId()));
                continue;
            }
            applied.add(alias);
        }
        // 全量覆盖：先删后插在同一事务内，避免"删完未插"的中间态
        aliasMapper.delete(new LambdaQueryWrapper<NovelWikiAlias>().eq(NovelWikiAlias::getPageId, pageId));
        for (String alias : applied) {
            NovelWikiAlias row = new NovelWikiAlias();
            row.setBookId(page.getBookId());
            row.setPageId(pageId);
            row.setAlias(alias);
            row.setNormalized(normalize(alias));
            row.setCreatedAt(new Date());
            aliasMapper.insert(row);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("applied", applied);
        result.put("skipped", skipped);
        return result;
    }

    @Override
    public NovelWikiAnchor appendAnchorIfAbsent(NovelWikiAnchor anchor) {
        ThrowsUtils.throwIf(anchor == null || anchor.getPageId() == null
                || anchor.getSourceType() == null, ErrorCode.PARAMS_ERROR, "依据锚点参数不完整");
        NovelWikiAnchor existing = anchorMapper.selectOne(anchorDedupeWrapper(anchor));
        if (existing != null) {
            return existing;
        }
        if (anchor.getCreatedAt() == null) {
            anchor.setCreatedAt(new Date());
        }
        try {
            anchorMapper.insert(anchor);
        } catch (Exception e) {
            // 并发/旧库唯一索引可能同时插入：回查按已存在处理，不重复追加
            existing = anchorMapper.selectOne(anchorDedupeWrapper(anchor));
            if (existing != null) {
                return existing;
            }
            throw e;
        }
        return anchor;
    }

    @Override
    public List<NovelWikiAnchor> anchorsOf(Long pageId) {
        return anchorMapper.selectList(new LambdaQueryWrapper<NovelWikiAnchor>()
                .eq(NovelWikiAnchor::getPageId, pageId)
                .orderByAsc(NovelWikiAnchor::getId));
    }

    @Override
    public NovelWikiPage getPage(Long pageId) {
        return requirePage(pageId);
    }

    @Override
    public NovelWikiPage locateByAlias(Long bookId, String name) {
        if (bookId == null || name == null || name.isBlank()) {
            return null;
        }
        NovelWikiAlias alias = aliasMapper.selectOne(new LambdaQueryWrapper<NovelWikiAlias>()
                .eq(NovelWikiAlias::getBookId, bookId)
                .eq(NovelWikiAlias::getNormalized, normalize(name))
                .last("limit 1"));
        if (alias != null) {
            NovelWikiPage page = pageMapper.selectById(alias.getPageId());
            if (page == null || STATUS_DEPRECATED.equals(page.getStatus())) {
                return null;
            }
            return page;
        }
        // 回退（QA D9）：别名精确未命中时用标题/正典名归一化精确匹配，
        // 再退到双向包含（短查询被长候选包含，如查询只写人名而标题带前缀）；均要求 ≥2 字防误报
        String normalized = normalize(name);
        if (normalized == null) {
            return null;
        }
        // 只加载一次页表复用两轮匹配（旧实现未命中精确时第二轮再全量查一次，新实体名必然命中该路径）
        List<NovelWikiPage> canonPages = listCanonPages(bookId);
        for (NovelWikiPage page : canonPages) {
            if (normalized.equals(normalize(page.getTitle()))
                    || normalized.equals(normalize(page.getCanonical()))) {
                return page;
            }
        }
        if (normalized.length() >= 2) {
            for (NovelWikiPage page : canonPages) {
                for (String candidate : new String[]{normalize(page.getTitle()), normalize(page.getCanonical())}) {
                    if (candidate != null && candidate.length() >= 2
                            && (candidate.contains(normalized) || normalized.contains(candidate))) {
                        return page;
                    }
                }
            }
        }
        return null;
    }

    @Override
    public List<NovelWikiPage> listCanonPages(Long bookId) {
        return listPages(bookId, null, STATUS_CANON);
    }

    @Override
    public List<NovelWikiPage> listCanonPages(Long bookId, String entityType) {
        return listPages(bookId, entityType, STATUS_CANON);
    }

    @Override
    public List<NovelWikiPage> listPages(Long bookId, String entityType, String status) {
        LambdaQueryWrapper<NovelWikiPage> wrapper = new LambdaQueryWrapper<NovelWikiPage>()
                .eq(NovelWikiPage::getBookId, bookId);
        if (entityType != null && !entityType.isBlank()) {
            wrapper.eq(NovelWikiPage::getEntityType, entityType);
        }
        if (status == null || status.isBlank() || STATUS_CANON.equals(status)) {
            wrapper.eq(NovelWikiPage::getStatus, STATUS_CANON);
        } else if (!"ALL".equalsIgnoreCase(status)) {
            wrapper.eq(NovelWikiPage::getStatus, status);
        }
        return pageMapper.selectList(wrapper.orderByAsc(NovelWikiPage::getId));
    }

    @Override
    public String renderPages(Long bookId, List<Long> pageIds) {
        if (bookId == null || pageIds == null || pageIds.isEmpty()) {
            return null;
        }
        List<NovelWikiPage> pages = pageMapper.selectBatchIds(pageIds);
        if (pages.isEmpty()) {
            return null;
        }
        Map<Long, Set<String>> aliasesByPage = new LinkedHashMap<>();
        aliasMapper.selectList(new LambdaQueryWrapper<NovelWikiAlias>()
                        .in(NovelWikiAlias::getPageId, pageIds))
                .forEach(alias -> aliasesByPage
                        .computeIfAbsent(alias.getPageId(), k -> new LinkedHashSet<>())
                        .add(alias.getAlias()));
        StringBuilder sb = new StringBuilder("【正典设定页（以此为准，未列出的事实不得自行新增）】\n");
        for (NovelWikiPage page : pages) {
            if (STATUS_DEPRECATED.equals(page.getStatus())) {
                continue;
            }
            Set<String> aliases = aliasesByPage.getOrDefault(page.getId(), Set.of());
            sb.append("- [wiki:").append(page.getId()).append("] ")
                    .append(page.getTitle());
            if (!aliases.isEmpty()) {
                sb.append("（又称：").append(String.join("、", aliases)).append("）");
            }
            sb.append('\n');
            if (page.getAttrs() != null) {
                sb.append("  硬事实: ").append(serializeAttrs(page.getAttrs())).append('\n');
            }
            if (page.getCanonical() != null && !page.getCanonical().isBlank()) {
                sb.append("  ").append(truncate(page.getCanonical(), 300)).append('\n');
            }
        }
        return sb.toString();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deletePage(Long pageId) {
        requirePage(pageId);
        aliasMapper.delete(new LambdaQueryWrapper<NovelWikiAlias>()
                .eq(NovelWikiAlias::getPageId, pageId));
        anchorMapper.delete(new LambdaQueryWrapper<NovelWikiAnchor>()
                .eq(NovelWikiAnchor::getPageId, pageId));
        if (edgeMapper != null) {
            edgeMapper.delete(new LambdaQueryWrapper<com.linpj.novel.create.module.kb.pojo.NovelWikiEdge>()
                    .eq(com.linpj.novel.create.module.kb.pojo.NovelWikiEdge::getFromPageId, pageId)
                    .or()
                    .eq(com.linpj.novel.create.module.kb.pojo.NovelWikiEdge::getToPageId, pageId));
        }
        pageMapper.deleteById(pageId);
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    /** 锚点DedupeWrapper */
    private static LambdaQueryWrapper<NovelWikiAnchor> anchorDedupeWrapper(NovelWikiAnchor a) {
        LambdaQueryWrapper<NovelWikiAnchor> wrapper = new LambdaQueryWrapper<NovelWikiAnchor>()
                .eq(NovelWikiAnchor::getPageId, a.getPageId())
                .eq(NovelWikiAnchor::getSourceType, a.getSourceType());
        if (a.getSourceId() == null) wrapper.isNull(NovelWikiAnchor::getSourceId);
        else wrapper.eq(NovelWikiAnchor::getSourceId, a.getSourceId());
        if (a.getField() == null) wrapper.isNull(NovelWikiAnchor::getField);
        else wrapper.eq(NovelWikiAnchor::getField, a.getField());
        return wrapper.last("limit 1");
    }

    /** 确保页面 */
    private NovelWikiPage requirePage(Long pageId) {
        ThrowsUtils.throwIf(pageId == null || pageId <= 0, ErrorCode.PARAMS_ERROR, "无效的页ID");
        NovelWikiPage page = pageMapper.selectById(pageId);
        ThrowsUtils.throwIf(page == null, ErrorCode.NOT_FOUND_ERROR, "正典页不存在");
        return page;
    }

    /** 校验 */
    private static void validate(NovelWikiPage page) {
        ThrowsUtils.throwIf(page == null, ErrorCode.PARAMS_ERROR);
        ThrowsUtils.throwIf(page.getBookId() == null || page.getBookId() <= 0,
                ErrorCode.PARAMS_ERROR, "书籍ID不能为空");
        ThrowsUtils.throwIf(page.getEntityType() == null || page.getEntityType().isBlank(),
                ErrorCode.PARAMS_ERROR, "实体类型不能为空");
        ThrowsUtils.throwIf(page.getEntityKey() == null || page.getEntityKey().isBlank(),
                ErrorCode.PARAMS_ERROR, "实体键不能为空");
        ThrowsUtils.throwIf(page.getTitle() == null || page.getTitle().isBlank(),
                ErrorCode.PARAMS_ERROR, "标题不能为空");
    }

    /** 别名插入（书内唯一约束由 uk_wiki_alias 原子去重：同别名挂他页时跳过，定位以先注册者为准） */
    private void insertAliases(Long bookId, Long pageId, List<String> aliases) {
        if (aliases == null || aliases.isEmpty()) {
            return;
        }
        Set<String> seen = new LinkedHashSet<>();
        for (String alias : aliases) {
            if (alias == null || alias.isBlank()) {
                continue;
            }
            String normalized = normalize(alias);
            if (normalized == null || normalized.isBlank() || !seen.add(normalized)) {
                continue;
            }
            NovelWikiAlias row = new NovelWikiAlias();
            row.setBookId(bookId);
            row.setPageId(pageId);
            row.setAlias(alias.strip());
            row.setNormalized(normalized);
            row.setCreatedAt(new Date());
            aliasMapper.insertIfAbsent(row);
        }
    }

    /** 归一化：去空白、全角转半角、转小写 */
    static String normalize(String name) {
        if (name == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder(name.length());
        for (char c : name.strip().toCharArray()) {
            if (Character.isWhitespace(c)) {
                continue;
            }
            if (c >= '！' && c <= '～') {
                c -= 0xFEE0; // 全角转半角
            }
            sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    /** 序列化Attrs */
    private static String serializeAttrs(Object attrs) {
        String json = attrs instanceof String s ? s : JsonUtil.toJson(attrs);
        return truncate(json, 200);
    }

    /** 截断 */
    private static String truncate(String text, int max) {
        if (text == null || text.length() <= max) {
            return text;
        }
        return text.substring(0, max) + "…";
    }
}
