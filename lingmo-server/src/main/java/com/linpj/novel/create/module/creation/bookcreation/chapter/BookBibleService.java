package com.linpj.novel.create.module.creation.bookcreation.chapter;

import com.google.gson.reflect.TypeToken;
import com.linpj.novel.create.common.exception.BusinessException;
import com.linpj.novel.create.common.exception.ErrorCode;
import com.linpj.novel.create.common.exception.ThrowsUtils;
import com.linpj.novel.create.module.book.mapper.BookInfoMapper;
import com.linpj.novel.create.module.creation.mapper.BookStoryBibleMapper;
import com.linpj.novel.create.module.creation.mapper.BookStoryBibleMapper.Row;
import com.linpj.novel.create.module.book.pojo.BookInfo;
import com.linpj.novel.create.module.book.pojo.CharacterCards;
import com.linpj.novel.create.module.book.pojo.CharacterRelationships;
import com.linpj.novel.create.module.kb.pojo.NovelWikiPage;
import com.linpj.novel.create.module.creation.bookcreation.model.BookBibleContent;
import com.linpj.novel.create.module.creation.bookcreation.model.BookBibleContent.BibleCharacter;
import com.linpj.novel.create.module.creation.bookcreation.model.BookBibleContent.BibleRelationship;
import com.linpj.novel.create.module.creation.bookcreation.model.BookBibleContent.BibleSetting;
import com.linpj.novel.create.module.creation.bookcreation.model.BookExecutionClaim;
import com.linpj.novel.create.module.creation.pipeline.model.CreationMode;
import com.linpj.novel.create.module.creation.pipeline.model.CreationTaskKind;
import com.linpj.novel.create.module.creation.pojo.BookBibleVo;
import com.linpj.novel.create.module.creation.pojo.BookBibleVo.BookBibleApplyReport;
import com.linpj.novel.create.module.creation.security.InputGuard;
import com.linpj.novel.create.module.creation.security.SafetyAuditService;
import com.linpj.novel.create.module.creation.pojo.AiChatRequest;
import com.linpj.novel.create.module.book.service.CharacterCardsService;
import com.linpj.novel.create.module.book.service.CharacterRelationshipsService;
import com.linpj.novel.create.module.kb.wiki.WikiPageService;
import com.linpj.novel.create.common.utils.JsonUtil;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import com.linpj.novel.create.module.creation.bookcreation.run.BookCreationExecution;

/**
 * 设定集（P1）：AI 生成草稿 → 作者编辑 → 确认 → 应用落地到
 * 角色卡 / 关系边 / 正典页 / 世界观。应用幂等（按名称/entityKey），
 * 同名冲突默认保留用户已有内容并在回执中列出。
 */
@Service
@ConditionalOnProperty(name = "novel.book-creation.enabled", havingValue = "true")
public class BookBibleService {

    /** 类型令牌类 */
    private static final com.google.gson.reflect.TypeToken<List<BibleRelationship>> RELATIONSHIP_LIST =
            new TypeToken<>() {
            };

    /** 设定集 */
    private final BookStoryBibleMapper bibles;
    /** 书籍 */
    private final BookInfoMapper books;
    /** 执行 */
    private final BookCreationExecution executions;
    /** 输入守卫 */
    private final InputGuard inputGuard;
    /** 审计 */
    private final SafetyAuditService audit;
    /** 角色 */
    private final CharacterCardsService characters;
    /** 关系 */
    private final CharacterRelationshipsService relationships;
    /** Wiki */
    private final WikiPageService wiki;

    public BookBibleService(BookStoryBibleMapper bibles, BookInfoMapper books, BookCreationExecution executions,
                            InputGuard inputGuard, SafetyAuditService audit, CharacterCardsService characters,
                            CharacterRelationshipsService relationships, WikiPageService wiki) {
        this.bibles = bibles;
        this.books = books;
        this.executions = executions;
        this.inputGuard = inputGuard;
        this.audit = audit;
        this.characters = characters;
        this.relationships = relationships;
        this.wiki = wiki;
    }

    /** 生成 */
    @Transactional
    public BookBibleVo generate(long bookId, String hint) {
        var book = books.selectById(bookId);
        ThrowsUtils.throwIf(book == null, ErrorCode.NOT_FOUND_ERROR, "作品不存在");
        precheck(bookId, book, hint);
        var context = new BookBibleGenerationContext(book.getBookName(), book.getBookDesc(),
                book.getWorldSetting(), hint);
        Long id = bibles.insert(bookId, "AI", JsonUtil.toJson(context));
        // 书级任务：planId 0 占位（BOOK_BIBLE 与规划无关，book_plan_id 可空路径）
        executions.enqueueBible(bookId, id, CreationMode.STANDARD, "book-bible:" + id, context);
        return get(bookId, id);
    }

    /** 获取 */
    public BookBibleVo get(long bookId, long bibleId) {
        return toView(require(bookId, bibleId));
    }

    /** 最新 */
    public BookBibleVo latest(long bookId) {
        var row = bibles.latest(bookId);
        return row == null ? null : toView(row);
    }

    /** 列出 */
    public List<BookBibleVo> list(long bookId, int limit) {
        ThrowsUtils.throwIf(limit < 1 || limit > 50, ErrorCode.PARAMS_ERROR, "设定集数量必须在 1 到 50 之间");
        return bibles.list(bookId, limit).stream().map(this::toView).toList();
    }

    /** 作者编辑草稿（乐观锁）。 */
    @Transactional
    public BookBibleVo edit(long bookId, long bibleId, long expectedVersion, BookBibleContent content) {
        var row = require(bookId, bibleId);
        ThrowsUtils.throwIf(!"DRAFT".equals(row.status()), ErrorCode.CONFLICT_ERROR, "只有草稿状态可编辑");
        validate(content);
        if (bibles.editDraft(bibleId, bookId, expectedVersion, JsonUtil.toJson(content)) != 1) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "设定集版本已变化，请刷新后重试");
        }
        return get(bookId, bibleId);
    }

    /** 确认草稿（DRAFT → CONFIRMED，不落实体；应用独立执行）。 */
    @Transactional
    public BookBibleVo confirm(long bookId, long bibleId, long expectedVersion) {
        var row = require(bookId, bibleId);
        ThrowsUtils.throwIf(!"DRAFT".equals(row.status()), ErrorCode.CONFLICT_ERROR, "只有草稿状态可确认");
        if (bibles.confirm(bibleId, bookId, expectedVersion) != 1) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "设定集版本已变化，请刷新后重试");
        }
        return get(bookId, bibleId);
    }

    /** AI 生成完成：写内容、转 DRAFT。 */
    @Transactional
    public void finishGeneration(BookExecutionClaim task, BookBibleContent content) {
        var row = require(task.bookId(), taskIdToBibleId(task));
        validate(content);
        if (bibles.saveDraft(row.id(), task.bookId(), row.version(), JsonUtil.toJson(content)) != 1) {
            throw new BusinessException(ErrorCode.CONFLICT_ERROR, "设定集状态已变更");
        }
        executions.complete(task.taskId(), CreationTaskKind.BOOK_BIBLE, task.generation(), content);
    }

    /** 任务失败：记录原因。 */
    @Transactional
    public void failGeneration(BookExecutionClaim task, String reason) {
        bibles.fail(taskIdToBibleId(task), task.bookId(), reason);
    }

    /**
     * 应用设定集：把人物/设定/世界观同步到运行实体。
     * 幂等（重复应用结果一致）；同名角色/正典页默认保留用户版并计入回执。
     */
    @Transactional
    public BookBibleVo apply(long bookId, long bibleId) {
        var row = require(bookId, bibleId);
        ThrowsUtils.throwIf(!"CONFIRMED".equals(row.status()), ErrorCode.CONFLICT_ERROR, "只有已确认设定集可应用");
        BookBibleContent content = parse(row.content());
        ThrowsUtils.throwIf(content == null, ErrorCode.SYSTEM_ERROR, "设定集内容不可读");

        List<String> conflicts = new ArrayList<>();
        Map<String, Long> keyToCardId = new HashMap<>();
        int created = 0;
        int updated = 0;
        int skipped = 0;

        // 1) 人物 → 角色卡（同名默认补空字段：用户已填内容不覆盖）
        Map<String, CharacterCards> existingByName = new HashMap<>();
        for (var vo : characters.getCharacterCardsByProjectId(bookId)) {
            var entity = new CharacterCards();
            entity.setId(vo.getId());
            entity.setBookId(bookId);
            entity.setName(vo.getName());
            entity.setDescription(vo.getDescription());
            entity.setPersonality(vo.getPersonality());
            entity.setBackground(vo.getBackground());
            entity.setAppearance(vo.getAppearance());
            entity.setAge(vo.getAge());
            entity.setGender(vo.getGender());
            entity.setOccupation(vo.getOccupation());
            entity.setAbilities(vo.getAbilities());
            entity.setWeaknesses(vo.getWeaknesses());
            entity.setGoals(vo.getGoals());
            existingByName.put(vo.getName(), entity);
        }
        for (BibleCharacter character : safeCharacters(content)) {
            if (character == null || character.name() == null || character.name().isBlank()) {
                continue;
            }
            CharacterCards existing = existingByName.get(character.name());
            if (existing == null) {
                var card = new CharacterCards();
                card.setBookId(bookId);
                applyCharacterFields(card, character);
                characters.save(card);
                keyToCardId.put(keyOf(character), card.getId());
                created++;
            } else {
                boolean changed = mergeCharacter(existing, character);
                if (changed) {
                    characters.updateById(existing);
                    updated++;
                } else {
                    skipped++;
                }
                keyToCardId.put(keyOf(character), existing.getId());
            }
        }

        // 2) 关系边（toKey 映射到角色卡 ID；目标缺失跳过并回执）
        for (BibleCharacter character : safeCharacters(content)) {
            Long fromId = keyToCardId.get(keyOf(character));
            if (fromId == null || character.relationships() == null) {
                continue;
            }
            List<CharacterRelationships> edges = new ArrayList<>();
            for (BibleRelationship relation : character.relationships()) {
                Long toId = keyToCardId.get(relation == null ? null : relation.toKey());
                if (toId == null) {
                    conflicts.add("关系跳过：" + character.name() + " → "
                            + (relation == null ? "?" : relation.toKey()) + "（目标人物不在设定集内）");
                    continue;
                }
                var edge = new CharacterRelationships();
                edge.setBookId(bookId);
                edge.setFromCharacterId(fromId);
                edge.setToCharacterId(toId);
                edge.setRelationshipType(relation.type());
                edge.setDescription(relation.description());
                edge.setIntensity(relation.intensity());
                edges.add(edge);
            }
            // 角色卡是关系写入口：全量替换出边（幂等）
            relationships.replaceOutgoing(bookId, fromId, edges);
        }

        // 3) 设定 → 正典页（entityKey 用 bible:s{bibleId}:{bibleKey}，幂等 upsert）
        int createdPages = 0;
        int updatedPages = 0;
        int skippedPages = 0;
        for (BibleSetting setting : content.settings() == null ? List.<BibleSetting>of() : content.settings()) {
            if (setting == null || setting.title() == null || setting.title().isBlank()) {
                continue;
            }
            String entityType = normalizeEntityType(setting.entityType());
            String entityKey = "bible:" + bibleId + ":" + (setting.bibleKey() == null ? setting.title() : setting.bibleKey());
            // upsert 对既有页返回 version=1 的原行，无法区分新建：先查存在性再计数
            NovelWikiPage before = wiki.listPages(bookId, entityType, "ALL").stream()
                    .filter(p -> entityKey.equals(p.getEntityKey()))
                    .findFirst().orElse(null);
            NovelWikiPage page = wiki.upsertPage(pageOf(bookId, entityType, entityKey, setting),
                    setting.aliases() == null ? List.of() : setting.aliases());
            if (before == null) {
                createdPages++;
            } else if (page.getVersion() != null && page.getVersion() > before.getVersion()) {
                updatedPages++;
            } else {
                skippedPages++;
            }
        }

        // 4) 世界观 → book_info.world_setting（为空才写，不覆盖用户已填）
        boolean worldApplied = false;
        var book = books.selectById(bookId);
        if (book != null && (book.getWorldSetting() == null || book.getWorldSetting().isBlank())
                && content.worldSetting() != null && !content.worldSetting().isBlank()) {
            book.setWorldSetting(content.worldSetting());
            books.updateById(book);
            worldApplied = true;
        } else if (content.worldSetting() != null && !content.worldSetting().isBlank()) {
            conflicts.add("世界观未覆盖：作品已有世界观，请在知识库/作品信息手动合并");
        }

        return new BookBibleVo(row.id(), row.bookId(), row.revision(), row.version(), row.status(), row.source(),
                parse(row.content()), row.failure(), row.createdAt(), row.updatedAt(),
                new BookBibleApplyReport(created, updated, skipped, createdPages, updatedPages, skippedPages,
                        worldApplied, conflicts));
    }

    /** 正典/规划消费：取最新 CONFIRMED 设定集（无则 null）。 */
    public BookBibleContent confirmedContent(long bookId) {
        var rows = bibles.list(bookId, 20);
        return rows.stream()
                .filter(row -> "CONFIRMED".equals(row.status()))
                .findFirst()
                .map(row -> parse(row.content()))
                .orElse(null);
    }

    /** precheck */
    private void precheck(long bookId, BookInfo book, String hint) {
        AiChatRequest request = new AiChatRequest();
        request.setBookId(bookId);
        request.setTitle(book.getBookName());
        request.setUserInput((book.getBookDesc() == null ? "" : book.getBookDesc())
                + "\n补充提示：" + (hint == null ? "" : hint));
        var verdict = inputGuard.precheck(request);
        if (verdict.blocked() || verdict.flagged()) {
            audit.record(bookId, "PRE", verdict.category(),
                    verdict.blocked() ? "REJECT" : "FLAG", verdict.reason());
        }
        if (verdict.blocked()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, verdict.reason());
        }
    }

    /** 确保 */
    private Row require(long bookId, long bibleId) {
        var row = bibles.find(bookId, bibleId);
        ThrowsUtils.throwIf(row == null, ErrorCode.NOT_FOUND_ERROR, "设定集不存在");
        return row;
    }

    /** 转换为视图 */
    private BookBibleVo toView(Row row) {
        return new BookBibleVo(row.id(), row.bookId(), row.revision(), row.version(), row.status(), row.source(),
                parse(row.content()), row.failure(), row.createdAt(), row.updatedAt(), null);
    }

    /** 任务ID设定集ID */
    private static long taskIdToBibleId(BookExecutionClaim task) {
        // 执行键 book-bible:{bibleId}；params 里携带 bibleId 字段
        var params = JsonUtil.fromJson(task.params(), java.util.Map.class);
        Object value = params == null ? null : params.get("bibleId");
        if (value instanceof Number number) {
            return number.longValue();
        }
        throw new BusinessException(ErrorCode.SYSTEM_ERROR, "设定集任务缺少 bibleId");
    }

    /** 校验 */
    static void validate(BookBibleContent content) {
        ThrowsUtils.throwIf(content == null, ErrorCode.PARAMS_ERROR, "设定集内容不能为空");
        Set<String> keys = new HashSet<>();
        if (content.characters() != null) {
            for (BibleCharacter character : content.characters()) {
                if (character == null || character.name() == null || character.name().isBlank()) {
                    throw new BusinessException(ErrorCode.PARAMS_ERROR, "设定集人物缺少姓名");
                }
                String key = keyOf(character);
                if (!keys.add(key)) {
                    throw new BusinessException(ErrorCode.PARAMS_ERROR, "设定集人物重复：" + character.name());
                }
            }
        }
        if (content.settings() != null) {
            for (BibleSetting setting : content.settings()) {
                if (setting == null || setting.title() == null || setting.title().isBlank()) {
                    throw new BusinessException(ErrorCode.PARAMS_ERROR, "设定集条目缺少标题");
                }
            }
        }
    }

    /** 键 */
    private static String keyOf(BibleCharacter character) {
        return character.bibleKey() != null && !character.bibleKey().isBlank()
                ? character.bibleKey() : character.name();
    }

    /** 安全角色 */
    private static List<BibleCharacter> safeCharacters(BookBibleContent content) {
        return content.characters() == null ? List.of() : content.characters();
    }

    /** 应用角色字段 */
    private static void applyCharacterFields(CharacterCards card, BibleCharacter character) {
        card.setName(character.name());
        card.setDescription(character.arc());
        card.setPersonality(character.personality());
        card.setBackground(character.background());
        card.setAppearance(character.appearance());
        card.setAge(character.age());
        card.setGender(character.gender());
        card.setOccupation(character.occupation());
        card.setAbilities(character.abilities());
        card.setWeaknesses(character.weaknesses());
        card.setGoals(character.goals());
    }

    /** 更新路径只补空字段：用户已填内容不覆盖。返回是否有变更。 */
    private static boolean mergeCharacter(CharacterCards existing, BibleCharacter character) {
        boolean changed = false;
        changed |= fill(existing::getDescription, existing::setDescription, character.arc());
        changed |= fill(existing::getPersonality, existing::setPersonality, character.personality());
        changed |= fill(existing::getBackground, existing::setBackground, character.background());
        changed |= fill(existing::getAppearance, existing::setAppearance, character.appearance());
        if (existing.getAge() == null && character.age() != null) {
            existing.setAge(character.age());
            changed = true;
        }
        changed |= fill(existing::getGender, existing::setGender, character.gender());
        changed |= fill(existing::getOccupation, existing::setOccupation, character.occupation());
        changed |= fill(existing::getAbilities, existing::setAbilities, character.abilities());
        changed |= fill(existing::getWeaknesses, existing::setWeaknesses, character.weaknesses());
        changed |= fill(existing::getGoals, existing::setGoals, character.goals());
        return changed;
    }

    /** fill */
    private static boolean fill(java.util.function.Supplier<String> getter,
                                java.util.function.Consumer<String> setter, String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        String current = getter.get();
        if (current != null && !current.isBlank()) {
            return false;
        }
        setter.accept(value);
        return true;
    }

    /** 规范化实体类型 */
    private static String normalizeEntityType(String type) {
        if (type == null) {
            return "WORLD_RULE";
        }
        return switch (type.strip()) {
            case "LOCATION", "地点" -> "LOCATION";
            case "FACTION", "势力" -> "FACTION";
            case "ITEM", "物品" -> "ITEM";
            default -> "WORLD_RULE";
        };
    }

    /** 页面 */
    private static NovelWikiPage pageOf(long bookId, String entityType, String entityKey, BibleSetting setting) {
        var page = new NovelWikiPage();
        page.setBookId(bookId);
        page.setEntityType(entityType);
        page.setEntityKey(entityKey);
        page.setTitle(setting.title());
        page.setCanonical(setting.canonical());
        return page;
    }

    /** 解析 */
    static BookBibleContent parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JsonUtil.fromJson(json, BookBibleContent.class);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** 设定集生成任务上下文（进入 Agent 提示词）。 */
    public record BookBibleGenerationContext(String title, String description, String worldSetting, String hint) {
    }
}
